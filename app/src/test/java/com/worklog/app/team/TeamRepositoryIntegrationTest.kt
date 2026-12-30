package com.worklog.app.team

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.repository.ClientInput
import com.worklog.app.data.repository.WorkLogRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

private class MemoryTeamSessionStore : TeamSessionStore {
    private val _session = MutableStateFlow<TeamSession?>(null)
    override val session: Flow<TeamSession?> = _session
    override suspend fun load(): TeamSession? = _session.value
    override suspend fun save(session: TeamSession) { _session.value = session }
    override suspend fun updateLastSeq(teamId: String, seq: Long) {
        val current = _session.value ?: return
        if (current.teamId == teamId && seq > current.lastSeq) _session.value = current.copy(lastSeq = seq)
    }
    override suspend fun clear() { _session.value = null }
    fun put(session: TeamSession) { _session.value = session }
}

/**
 * Team workflow tests against the in-memory backend (debug source set), which follows the
 * same rules as the Firestore backend. [FirebaseLiveTest] covers the real Firestore path.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeamRepositoryIntegrationTest {

    private lateinit var databaseA: WorkLogDatabase
    private lateinit var databaseB: WorkLogDatabase
    private lateinit var storeA: MemoryTeamSessionStore
    private lateinit var storeB: MemoryTeamSessionStore
    private lateinit var repoA: TeamRepository
    private lateinit var repoB: TeamRepository

    private val day = LocalDate.of(2026, 12, 24).toEpochDay()
    private val projectId = FirebaseTeamApi.DEFAULT_PROJECT_ID
    private val testApiKey = "test-api-key"

    @Before
    fun setUp() = runBlocking {
        InMemoryTeamStore.reset()
        TeamBackends.override = { session -> InMemoryTeamBackend(session) }
        val context: Context = ApplicationProvider.getApplicationContext()
        databaseA = Room.inMemoryDatabaseBuilder(context, WorkLogDatabase::class.java).allowMainThreadQueries().build()
        databaseB = Room.inMemoryDatabaseBuilder(context, WorkLogDatabase::class.java).allowMainThreadQueries().build()
        WorkLogRepository(databaseA).initialize()
        WorkLogRepository(databaseB).initialize()
        storeA = MemoryTeamSessionStore()
        storeB = MemoryTeamSessionStore()
        repoA = TeamRepository(databaseA, storeA, projectId, testApiKey)
        repoB = TeamRepository(databaseB, storeB, projectId, testApiKey)
    }

    @After
    fun tearDown() {
        TeamBackends.override = null
        InMemoryTeamStore.reset()
        databaseA.close()
        databaseB.close()
    }

    /** Joins with a code, then the owner accepts the request and the worker becomes a member. */
    private suspend fun joinApproved(
        ownerRepo: TeamRepository,
        workerRepo: TeamRepository,
        inviteCode: String,
        name: String,
    ): TeamSession {
        val request = workerRepo.joinTeam(inviteCode, name)
        assertTrue("A new member must wait for the owner", request.pending)
        ownerRepo.acceptMember(request.memberId)
        workerRepo.sync()
        val active = workerRepo.session.first()!!
        assertFalse("The member is active after the owner accepts", active.pending)
        return active
    }

    @Test
    fun twoMembersShareJobsAndHours_otherTeamCannotSeeThem_andRemovalRevokesAccess() = runBlocking {
        val owner = repoA.createTeam("Clean Team", "Anna")
        assertTrue(owner.isOwner)
        assertEquals("Clean Team", owner.teamName)
        assertEquals(projectId, owner.serverUrl)

        val member = joinApproved(repoA, repoB, owner.inviteCode.lowercase(), "Ben")
        assertEquals(owner.teamId, member.teamId)
        assertFalse(member.isOwner)

        // Owner shares a job. It is local at once and reaches the colleague after sync.
        val jobId = repoA.saveJob(
            null, "Office clean", "Kitchen and stairs", "1 Main Street", day, "GBP",
            assignedUids = listOf(member.memberId),
        )
        val localJob = databaseA.workLogDao().getTeamJob(jobId, owner.teamId)!!
        assertTrue("A new local job is dirty until sync", localJob.dirty)
        repoA.sync()
        assertFalse(databaseA.workLogDao().getTeamJob(jobId, owner.teamId)!!.dirty)
        repoB.sync()

        val memberJobs = repoB.observeJobs(member.teamId).first()
        assertEquals(listOf("Office clean"), memberJobs.map { it.title })
        assertEquals("Anna", memberJobs.single().createdByName)

        // Both members add their own work. Nothing overwrites the other person's entry.
        val benEntryId = repoB.saveEntry(null, jobId, day, 90, 500, "Kitchen")
        repoB.sync()
        val annaEntryId = repoA.saveEntry(null, jobId, day, 60, 0, "Stairs")
        repoA.sync()
        repoB.sync()
        repoA.sync()

        for (teamId in listOf(owner.teamId, member.teamId)) {
            val db = if (teamId == owner.teamId) databaseA else databaseB
            val entries = db.workLogDao().getAllTeamEntries(teamId)
            assertEquals(2, entries.size)
            assertEquals(150, entries.sumOf { it.minutes })
            assertEquals(500L, entries.sumOf { it.expenseMinor })
            assertEquals(setOf("Anna", "Ben"), entries.map { it.memberName }.toSet())
        }

        // A colleague cannot edit another person's entry; the owner can, and authorship stays.
        try {
            repoB.saveEntry(annaEntryId, jobId, day, 10, 0, "Changed by Ben")
            fail("Expected FORBIDDEN")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }
        repoA.saveEntry(benEntryId, jobId, day, 120, 500, "Edited by owner")
        repoA.sync()
        repoB.sync()
        val edited = databaseA.workLogDao().getTeamEntry(benEntryId, owner.teamId)!!
        assertEquals("Ben", edited.memberName)
        assertEquals(member.memberId, edited.memberId)
        assertEquals(120, edited.minutes)
        assertEquals("Edited by owner", edited.note)

        // A separate team gets its own empty data space.
        val otherStore = MemoryTeamSessionStore()
        val otherDb = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            WorkLogDatabase::class.java,
        ).allowMainThreadQueries().build()
        try {
            val otherRepo = TeamRepository(otherDb, otherStore, projectId, testApiKey)
            val other = otherRepo.createTeam("Other Team", "Chris")
            otherRepo.sync()
            assertTrue(otherDb.workLogDao().getAllTeamJobs(other.teamId).isEmpty())
            assertTrue(otherDb.workLogDao().getAllTeamEntries(other.teamId).isEmpty())
            assertNotNull(repoA.observeJobs(owner.teamId).first().firstOrNull())
        } finally {
            otherDb.close()
        }

        // Owner removes the colleague. The next sync clears that phone's shared copy.
        repoA.removeMember(member.memberId)
        repoA.sync()
        assertEquals(listOf("Anna"), repoA.refreshOverview().map { it.name })
        try {
            repoB.sync()
            fail("Expected UNAUTHORIZED")
        } catch (error: TeamException) {
            assertEquals(TeamError.UNAUTHORIZED, error.error)
        }
        assertNull(storeB.load())
        assertTrue(databaseB.workLogDao().getAllTeamJobs(member.teamId).isEmpty())
        assertTrue(databaseB.workLogDao().getAllTeamEntries(member.teamId).isEmpty())
    }

    @Test
    fun offlineEditStaysOnPhoneAndSyncsWhenTheServerIsReachableAgain() = runBlocking {
        val owner = repoA.createTeam("Offline Team", "Anna")
        val jobId = repoA.saveJob(null, "Offline job", "", "", day, "GBP")

        // Break the network: local save must still work and stay pending.
        InMemoryTeamStore.networkDown = true
        try {
            repoA.sync()
            fail("Expected NETWORK")
        } catch (error: TeamException) {
            assertEquals(TeamError.NETWORK, error.error)
        }
        val pending = databaseA.workLogDao().getTeamJob(jobId, owner.teamId)!!
        assertTrue("Offline edit stays dirty", pending.dirty)
        assertEquals(listOf(jobId), repoA.observeJobs(owner.teamId).first().map { it.id })

        // Restore the network. The next sync sends the pending job.
        InMemoryTeamStore.networkDown = false
        repoA.sync()
        assertFalse(databaseA.workLogDao().getTeamJob(jobId, owner.teamId)!!.dirty)

        // A second device joins after the job exists. An unassigned job stays off that phone.
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        repoB.sync()
        assertTrue(repoB.observeJobs(member.teamId).first().isEmpty())
        // The owner assigns the job to Ben; the next sync brings it to Ben's phone.
        repoA.saveJob(jobId, "Offline job", "", "", day, "GBP", assignedUids = listOf(member.memberId))
        repoA.sync()
        repoB.sync()
        assertEquals(listOf("Offline job"), repoB.observeJobs(member.teamId).first().map { it.title })
    }

    @Test
    fun editMadeDuringSyncIsNotOverwrittenByAColleaguesChange() = runBlocking {
        val owner = repoA.createTeam("Busy Team", "Anna")
        val jobId = repoA.saveJob(null, "Original", "", "", day, "GBP")
        repoA.sync()

        // The backend is created after sync() has read the unsent rows, so this edit lands in the middle of the sync.
        var editDuringSync = true
        TeamBackends.override = { session ->
            if (editDuringSync && session != null) {
                editDuringSync = false
                runBlocking { repoA.saveJob(jobId, "Changed by Anna", "", "", day, "GBP") }
            }
            InMemoryTeamBackend(session)
        }
        repoA.sync()
        val kept = databaseA.workLogDao().getTeamJob(jobId, owner.teamId)!!
        assertTrue("The edit still waits for the next sync", kept.dirty)

        repoA.sync()
        assertFalse(databaseA.workLogDao().getTeamJob(jobId, owner.teamId)!!.dirty)
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        repoA.saveJob(jobId, "Changed by Anna", "", "", day, "GBP", assignedUids = listOf(member.memberId))
        repoA.sync()
        repoB.sync()
        assertEquals("Changed by Anna", databaseB.workLogDao().getTeamJob(jobId, member.teamId)!!.title)
    }

    @Test
    fun onlyOwnerManagesTeamJobsAndReadsTheInviteCode() = runBlocking {
        val owner = repoA.createTeam("Roles Team", "Anna")
        assertTrue(owner.inviteCode.length == 8)
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        assertTrue("A member never gets the invite code", member.inviteCode.isBlank())

        // Owner reads the code in the overview; the member gets no code.
        val ownerInfo = InMemoryTeamBackend(owner).getTeam()
        assertEquals(owner.inviteCode, ownerInfo.session.inviteCode)
        val memberInfo = InMemoryTeamBackend(member).getTeam()
        assertTrue(memberInfo.session.inviteCode.isBlank())

        // A member cannot create, edit or delete team jobs.
        try {
            repoB.saveJob(null, "Not allowed", "", "", day, "GBP")
            fail("Expected FORBIDDEN for a member creating a job")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }
        val jobId = repoA.saveJob(null, "Owner job", "", "", day, "GBP")
        repoA.sync()
        repoB.sync()
        try {
            repoB.saveJob(jobId, "Changed by member", "", "", day, "GBP")
            fail("Expected FORBIDDEN for a member editing a job")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }
        try {
            repoB.deleteJob(jobId)
            fail("Expected FORBIDDEN for a member deleting a job")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }
        // The backend ignores a job from a member too, also when called directly.
        run {
            InMemoryTeamBackend(member).sync(
                since = 0,
                jobs = listOf(TeamJobDto(id = "m-job", title = "Member job", workDate = day, updatedAt = System.currentTimeMillis())),
                entries = emptyList(),
            )
            assertFalse("m-job" in InMemoryTeamStore.teams.getValue(owner.teamId).jobs)
        }
    }

    @Test
    fun inviteCodeIsClearedFromMemberDocuments() = runBlocking {
        val owner = repoA.createTeam("Code Clean Team", "Anna")
        val request = repoB.joinTeam(owner.inviteCode, "Ben")
        val team = InMemoryTeamStore.teams.getValue(owner.teamId)
        val member = team.members.getValue(request.memberId)
        assertTrue("A join request does not keep the invite code", member.inviteCode.isEmpty())

        // App 1.4.2 to 1.4.4 stored the code in the member document. Accepting clears it.
        member.inviteCode = owner.inviteCode
        repoA.acceptMember(request.memberId)
        assertTrue("Accepting clears the stored invite code", member.inviteCode.isEmpty())

        // An older accepted member document keeps the code until a refresh or sync clears it.
        member.inviteCode = owner.inviteCode
        repoA.refreshOverview()
        assertTrue("The owner refresh clears member invite codes", member.inviteCode.isEmpty())

        member.inviteCode = owner.inviteCode
        repoA.sync()
        assertTrue("The owner sync clears member invite codes", member.inviteCode.isEmpty())

        member.inviteCode = owner.inviteCode
        repoB.refreshOverview()
        assertTrue("A member refresh clears the own invite code", member.inviteCode.isEmpty())

        member.inviteCode = owner.inviteCode
        repoB.sync()
        assertTrue("A member sync clears the own invite code", member.inviteCode.isEmpty())
    }

    @Test
    fun rotatingTheInviteCodeStopsTheOldCode() = runBlocking {
        val owner = repoA.createTeam("Code Team", "Anna")
        val oldCode = owner.inviteCode
        val newCode = repoA.rotateInvite()
        assertEquals(8, newCode.length)
        assertTrue(newCode != oldCode)
        assertEquals(newCode, InMemoryTeamBackend(owner).getTeam().session.inviteCode)
        try {
            repoB.joinTeam(oldCode, "Ben")
            fail("Expected INVITE_INVALID for the old code")
        } catch (error: TeamException) {
            assertEquals(TeamError.INVITE_INVALID, error.error)
        }
        val member = joinApproved(repoA, repoB, newCode, "Ben")
        assertEquals(owner.teamId, member.teamId)
    }

    @Test
    fun removedMemberLosesAccessAndCannotReadTheInviteCode() = runBlocking {
        val owner = repoA.createTeam("Removal Team", "Anna")
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        repoA.removeMember(member.memberId)
        // The backend refuses team reads for the removed member.
        try {
            InMemoryTeamBackend(member).getTeam()
            fail("Expected UNAUTHORIZED for a removed member")
        } catch (error: TeamException) {
            assertEquals(TeamError.UNAUTHORIZED, error.error)
        }
        // The removed member's next sync clears the local team copy and the session.
        try {
            repoB.sync()
            fail("Expected UNAUTHORIZED at the next sync")
        } catch (error: TeamException) {
            assertEquals(TeamError.UNAUTHORIZED, error.error)
        }
        assertNull(storeB.load())
        assertTrue(databaseB.workLogDao().getAllTeamJobs(member.teamId).isEmpty())
    }

    @Test
    fun leavingDuringARefreshDoesNotBringTheSessionBack() = runBlocking {
        val owner = repoA.createTeam("Refresh Team", "Anna")
        joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        TeamBackends.override = { session ->
            if (session != null) runBlocking { storeB.clear() }
            InMemoryTeamBackend(session)
        }
        repoB.refreshOverview()
        assertNull(storeB.load())
    }

    @Test
    fun rotatedRefreshTokenIsSavedAfterSync() = runBlocking {
        repoA.createTeam("Token Team", "Anna")
        val before = storeA.load()!!
        var rotations = 0
        TeamBackends.override = { session ->
            val delegate = InMemoryTeamBackend(session)
            object : TeamBackend by delegate {
                override val refreshToken: String?
                    get() = if (rotations > 0) "mem:${before.memberId}-rotated-$rotations" else delegate.refreshToken
                override fun sync(
                    since: Long,
                    jobs: List<TeamJobDto>,
                    entries: List<TeamEntryDto>,
                    payments: List<TeamPaymentDto>,
                    daysOff: List<TeamDayOffDto>,
                ): SyncResponse {
                    rotations += 1
                    return delegate.sync(since, jobs, entries, payments, daysOff)
                }
            }
        }
        repoA.sync()
        assertEquals("mem:${before.memberId}-rotated-1", storeA.load()!!.token)
        assertEquals(true, storeA.load()!!.lastSeq >= 0)
    }

    @Test
    fun leavingTeamRemovesSharedDataButKeepsPrivateRecords() = runBlocking {
        val owner = repoA.createTeam("Leaving Team", "Anna")
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        repoA.saveJob(null, "Shared job", "", "", day, "GBP")
        repoA.sync()
        repoB.sync()

        // A phone with a team session cannot create a second team.
        try {
            repoB.createTeam("Second Team", "Ben")
            fail("Expected FORBIDDEN while a session exists")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }

        // Private client data on the member phone must stay.
        val privateRepo = WorkLogRepository(databaseB)
        privateRepo.saveClient(ClientInput(name = "Private Client"), null)

        repoB.leaveTeam()
        assertNull(storeB.load())
        assertTrue(databaseB.workLogDao().getAllTeamJobs(member.teamId).isEmpty())
        assertTrue(databaseB.workLogDao().getAllTeamEntries(member.teamId).isEmpty())
        assertEquals(listOf("Private Client"), privateRepo.observeClients().first().map { it.name })

        // The owner no longer sees the member after sync.
        repoA.sync()
        assertEquals(listOf("Anna"), repoA.refreshOverview().map { it.name })

        // The owner cannot leave; the member cannot rotate the invite code.
        try {
            repoA.leaveTeam()
            fail("Expected OWNER_CANNOT_LEAVE")
        } catch (error: TeamException) {
            assertEquals(TeamError.OWNER_CANNOT_LEAVE, error.error)
        }
        // Sync with no team is harmless for the local store.
        val freshRepo = TeamRepository(databaseB, storeB, projectId, testApiKey)
        try {
            freshRepo.sync()
        } catch (error: TeamException) {
            fail("Sync without a team should do nothing: ${error.error}")
        }
        val newOwner = repoA.rotateInvite()
        assertEquals(8, newOwner.length)
    }

    @Test
    fun oldNodeServerSessionIsDroppedAndInvalidInvitesAreRejected() = runBlocking {
        // A session saved by the old Node team server cannot reach Firebase: drop it and its data.
        val stale = TeamSession(
            serverUrl = "https://teams.example.com",
            teamId = "old-team",
            teamName = "Old Team",
            memberId = "old-member",
            memberName = "Anna",
            role = "owner",
            token = "old-token",
            inviteCode = "OLDCODE1",
            lastSeq = 5,
        )
        storeA.put(stale)
        val result = repoA.sync()
        assertTrue(result.members.isEmpty())
        assertNull(storeA.load())

        try {
            repoA.joinTeam("BADCODE1", "Ben")
            fail("Expected INVITE_INVALID")
        } catch (error: TeamException) {
            assertEquals(TeamError.INVITE_INVALID, error.error)
        }
        assertNull(storeA.load())
        assertTrue(databaseA.workLogDao().getAllTeamJobs("none").isEmpty())

        // After the stale session is gone, a new team can be created.
        val owner = repoA.createTeam("New Team", "Anna")
        assertEquals(projectId, owner.serverUrl)
    }

    @Test
    fun workerSeesOnlyAssignedJobs_andUnassignRemovesTheJobFromThePhone() = runBlocking {
        val owner = repoA.createTeam("Assigned Team", "Anna")
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        val mine = repoA.saveJob(
            null, "My job", "Clean", "1 Main Street", day, "GBP",
            assignedUids = listOf(member.memberId),
            startMinute = 540,
            endMinute = 660,
            contactName = "Jane",
            contactPhone = "+441234",
            amountToCollectMinor = 12_500,
        )
        repoA.saveJob(null, "Owner only", "", "", day, "GBP")
        repoA.sync()

        val first = repoB.sync()
        assertEquals(listOf("My job"), repoB.observeJobs(member.teamId).first().map { it.title })
        assertEquals(listOf("My job"), first.newJobs.map { it.title })
        val onPhone = repoB.observeJobs(member.teamId).first().single()
        assertEquals(540, onPhone.startMinute)
        assertEquals(660, onPhone.endMinute)
        assertEquals("Jane", onPhone.contactName)
        assertEquals("+441234", onPhone.contactPhone)
        assertEquals(12_500L, onPhone.amountToCollectMinor)
        assertEquals(TeamJobStatus.PLANNED, onPhone.status)

        // The owner unassigns the job: the next worker sync drops the row from that phone.
        repoA.saveJob(
            mine, "My job", "Clean", "1 Main Street", day, "GBP",
            assignedUids = emptyList(),
            startMinute = 540,
            endMinute = 660,
            contactName = "Jane",
            contactPhone = "+441234",
            amountToCollectMinor = 12_500,
        )
        repoA.sync()
        repoB.sync()
        assertTrue(repoB.observeJobs(member.teamId).first().isEmpty())
        assertTrue(databaseB.workLogDao().getAllTeamJobs(member.teamId).isEmpty())
        // The owner still has it.
        assertEquals(listOf("My job", "Owner only"), repoA.observeJobs(owner.teamId).first().map { it.title }.sorted())
    }

    @Test
    fun workerStartsAndFinishesAssignedJob_andCannotChangeOtherFields() = runBlocking {
        val owner = repoA.createTeam("Status Team", "Anna")
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        val jobId = repoA.saveJob(
            null, "Status job", "", "", day, "GBP",
            assignedUids = listOf(member.memberId),
            startMinute = 480,
            endMinute = 600,
        )
        repoA.sync()
        repoB.sync()

        // The owner does not use the worker Start action.
        try {
            repoA.startJob(jobId)
            fail("Expected FORBIDDEN for the owner calling Start")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }

        // Start works offline and reaches the owner at the next sync.
        repoB.startJob(jobId)
        assertTrue(databaseB.workLogDao().getTeamJob(jobId, member.teamId)!!.dirty)
        repoB.sync()
        repoA.sync()
        assertEquals(TeamJobStatus.STARTED, databaseA.workLogDao().getTeamJob(jobId, owner.teamId)!!.status)

        // A worker cannot change any other job field: only the status is taken from the request.
        run {
            InMemoryTeamBackend(member).sync(
                since = 0,
                jobs = listOf(
                    TeamJobDto(
                        id = jobId,
                        title = "Hacked",
                        createdBy = member.memberId,
                        createdByName = "Ben",
                        workDate = day,
                        currency = "GBP",
                        updatedAt = System.currentTimeMillis() + 60_000,
                        assignedUids = listOf(member.memberId),
                        startMinute = 480,
                        endMinute = 600,
                        status = TeamJobStatus.DONE,
                    ),
                ),
                entries = emptyList(),
            )
        }
        repoB.sync()
        repoA.sync()
        assertEquals(TeamJobStatus.DONE, databaseA.workLogDao().getTeamJob(jobId, owner.teamId)!!.status)
        assertEquals("Status job", databaseA.workLogDao().getTeamJob(jobId, owner.teamId)!!.title)

        // A done job cannot be started again.
        try {
            repoB.startJob(jobId)
            fail("Expected FORBIDDEN for a done job")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }

        // A member who is not assigned to the job cannot start it.
        val otherStore = MemoryTeamSessionStore()
        val otherContext = ApplicationProvider.getApplicationContext<Context>()
        val otherDb = Room.inMemoryDatabaseBuilder(otherContext, WorkLogDatabase::class.java).allowMainThreadQueries().build()
        try {
            val otherRepo = TeamRepository(otherDb, otherStore, projectId, testApiKey)
            val other = joinApproved(repoA, otherRepo, owner.inviteCode, "Chris")
            assertTrue(otherDb.workLogDao().getAllTeamJobs(other.teamId).isEmpty())
            try {
                otherRepo.startJob(jobId)
                fail("Expected NOT_FOUND for an unassigned member")
            } catch (error: TeamException) {
                assertEquals(TeamError.NOT_FOUND, error.error)
            }
        } finally {
            otherDb.close()
        }
    }

    @Test
    fun syncReportsNewChangedAndCancelledJobsForTheWorker() = runBlocking {
        val owner = repoA.createTeam("Notify Team", "Anna")
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        val jobId = repoA.saveJob(
            null, "Notify job", "", "", day, "GBP",
            assignedUids = listOf(member.memberId),
            startMinute = 600,
        )
        repoA.sync()

        val first = repoB.sync()
        assertEquals(listOf("Notify job"), first.newJobs.map { it.title })
        assertTrue(first.changedJobs.isEmpty())
        assertTrue(first.cancelledJobs.isEmpty())

        // A second sync with no change raises nothing.
        val second = repoB.sync()
        assertTrue(second.newJobs.isEmpty())
        assertTrue(second.changedJobs.isEmpty())
        assertTrue(second.cancelledJobs.isEmpty())

        // Owner changes the time and the title.
        repoA.saveJob(
            jobId, "Notify job moved", "Bring keys", "", day, "GBP",
            assignedUids = listOf(member.memberId),
            startMinute = 660,
            endMinute = 720,
        )
        repoA.sync()
        val changed = repoB.sync()
        assertEquals(listOf("Notify job moved"), changed.changedJobs.map { it.title })
        assertEquals(660, changed.changedJobs.single().startMinute)

        // Owner cancels (deletes) the job.
        repoA.deleteJob(jobId)
        repoA.sync()
        val cancelled = repoB.sync()
        assertEquals(listOf("Notify job moved"), cancelled.cancelledJobs.map { it.title })
        assertTrue(repoB.observeJobs(member.teamId).first().isEmpty())
    }

    @Test
    fun emailSignInKeepsTheSameAccount_andRestoresTheTeamOnANewPhone() = runBlocking {
        val owner = repoA.createTeam("Email Team", "Anna")
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")

        // Link email and password to the existing anonymous account: same user id and team.
        assertEquals("anna@example.test", repoA.linkEmail("Anna@Example.test", "secret1"))
        assertEquals("anna@example.test", storeA.load()!!.email)
        assertEquals(owner.memberId, storeA.load()!!.memberId)
        assertEquals("ben@example.test", repoB.linkEmail("ben@example.test", "secret2"))

        val jobId = repoA.saveJob(
            null, "Sign-in job", "", "", day, "GBP",
            assignedUids = listOf(member.memberId),
        )
        repoA.sync()
        repoB.sync()

        // A worker on a new phone signs in with email and gets the same job and membership.
        val phoneStore = MemoryTeamSessionStore()
        val phoneContext = ApplicationProvider.getApplicationContext<Context>()
        val phoneDb = Room.inMemoryDatabaseBuilder(phoneContext, WorkLogDatabase::class.java).allowMainThreadQueries().build()
        try {
            val phoneRepo = TeamRepository(phoneDb, phoneStore, projectId, testApiKey)
            val restored = phoneRepo.signInWithEmail("ben@example.test", "secret2")
            assertEquals(member.teamId, restored.teamId)
            assertEquals(member.memberId, restored.memberId)
            assertEquals("Ben", restored.memberName)
            assertFalse(restored.isOwner)
            assertEquals("ben@example.test", restored.email)
            phoneRepo.sync()
            assertEquals(listOf("Sign-in job"), phoneRepo.observeJobs(restored.teamId).first().map { it.title })
        } finally {
            phoneDb.close()
        }

        // Wrong password and unused email are refused.
        val badDb = Room.inMemoryDatabaseBuilder(phoneContext, WorkLogDatabase::class.java).allowMainThreadQueries().build()
        try {
            val badRepo = TeamRepository(badDb, MemoryTeamSessionStore(), projectId, testApiKey)
            try {
                badRepo.signInWithEmail("ben@example.test", "wrong-password")
                fail("Expected BAD_CREDENTIALS")
            } catch (error: TeamException) {
                assertEquals(TeamError.BAD_CREDENTIALS, error.error)
            }
            try {
                badRepo.signInWithEmail("nobody@example.test", "secret9")
                fail("Expected BAD_CREDENTIALS")
            } catch (error: TeamException) {
                assertEquals(TeamError.BAD_CREDENTIALS, error.error)
            }
        } finally {
            badDb.close()
        }

        // An account with a session cannot sign in over it.
        try {
            repoA.signInWithEmail("ben@example.test", "secret2")
            fail("Expected FORBIDDEN while a session exists")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }
        // Linking an email already used by another account fails.
        try {
            repoA.linkEmail("ben@example.test", "secret3")
            fail("Expected EMAIL_IN_USE")
        } catch (error: TeamException) {
            assertEquals(TeamError.EMAIL_IN_USE, error.error)
        }
    }

    @Test
    fun workerRecordsPaymentsAndCorrections_andOwnerMarksCashHandedOver() = runBlocking {
        val owner = repoA.createTeam("Cash Team", "Anna")
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        val jobId = repoA.saveJob(
            null, "Cash job", "", "", day, "GBP",
            assignedUids = listOf(member.memberId),
            amountToCollectMinor = 12_500,
        )
        repoA.sync()
        repoB.sync()

        // The owner never records a worker payment.
        try {
            repoA.recordPayment(jobId, 1000)
            fail("Expected FORBIDDEN for the owner")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }
        // A worker cannot record a payment for a job not assigned to them or with a bad amount.
        try {
            repoB.recordPayment(jobId, 0)
            fail("Expected INVALID_INPUT")
        } catch (error: TeamException) {
            assertEquals(TeamError.INVALID_INPUT, error.error)
        }

        // Record a cash payment offline: it stays dirty and syncs later. Retry is safe.
        val paymentId = repoB.recordPayment(jobId, 10_000, TeamPaymentMethod.CASH, "Deposit")
        assertTrue(databaseB.workLogDao().getTeamPayment(paymentId, member.teamId)!!.dirty)
        repoB.sync()
        repoA.sync()
        val onOwner = databaseA.workLogDao().getTeamPayment(paymentId, owner.teamId)!!
        assertEquals(10_000L, onOwner.amountMinor)
        assertEquals("cash", onOwner.method)
        assertEquals("Ben", onOwner.workerName)
        assertEquals(member.memberId, onOwner.workerUid)
        assertEquals(0L, onOwner.cashHandedOverAt)
        val countAfterFirst = databaseA.workLogDao().getAllTeamPayments(owner.teamId).size
        repoB.sync()
        repoA.sync()
        assertEquals("A repeated sync must not duplicate a payment", countAfterFirst, databaseA.workLogDao().getAllTeamPayments(owner.teamId).size)

        // Cash not yet handed over is visible to the owner and to the worker.
        val ow = databaseA.workLogDao().getTeamPayment(paymentId, owner.teamId)!!
        assertEquals(mapOf("GBP" to 10_000L), outstandingCashByCurrency(listOf(ow), member.memberId))
        assertTrue(jobAmountDiffers(databaseA.workLogDao().getTeamJob(jobId, owner.teamId)!!, listOf(ow)))

        // The worker corrects a wrong amount with a negative record linked to the original.
        val correctionId = repoB.correctPayment(paymentId, -2_000, "Counted again")
        repoB.sync()
        repoA.sync()
        val correction = databaseA.workLogDao().getTeamPayment(correctionId, owner.teamId)!!
        assertEquals(-2_000L, correction.amountMinor)
        assertEquals(TeamPaymentKind.CORRECTION, correction.kind)
        assertEquals(paymentId, correction.correctsId)
        assertEquals(8_000L, netPaidForJob(databaseA.workLogDao().getAllTeamPayments(owner.teamId), jobId))
        // A correction cannot be larger than the original, and the worker cannot correct twice over the limit.
        try {
            repoB.correctPayment(paymentId, -20_000)
            fail("Expected INVALID_INPUT")
        } catch (error: TeamException) {
            assertEquals(TeamError.INVALID_INPUT, error.error)
        }
        try {
            repoB.correctPayment(paymentId, -9_000)
            fail("Expected INVALID_INPUT: only 8,000 is left")
        } catch (error: TeamException) {
            assertEquals(TeamError.INVALID_INPUT, error.error)
        }
        // Another worker cannot correct Ben's payment.
        val otherStore = MemoryTeamSessionStore()
        val otherDb = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(),
            WorkLogDatabase::class.java,
        ).allowMainThreadQueries().build()
        try {
            val otherRepo = TeamRepository(otherDb, otherStore, projectId, testApiKey)
            val other = joinApproved(repoA, otherRepo, owner.inviteCode, "Chris")
            repoA.sync()
            otherRepo.sync()
            databaseA.workLogDao().getTeamJob(jobId, owner.teamId)
            try {
                otherRepo.correctPayment(paymentId, -100)
                fail("Expected NOT_FOUND for another worker")
            } catch (error: TeamException) {
                assertEquals(TeamError.NOT_FOUND, error.error)
            }
            // Not assigned: cannot record a payment either.
            try {
                otherRepo.recordPayment(jobId, 500)
                fail("Expected NOT_FOUND for an unassigned worker")
            } catch (error: TeamException) {
                assertEquals(TeamError.NOT_FOUND, error.error)
            }
            assertTrue(other.memberId.isNotBlank())
        } finally {
            otherDb.close()
        }

        // Only the owner marks cash handed over; the worker sees the status at the next sync.
        try {
            repoB.markPaymentHandedOver(paymentId)
            fail("Expected FORBIDDEN for a worker")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }
        repoA.markPaymentHandedOver(paymentId)
        assertTrue(databaseA.workLogDao().getTeamPayment(paymentId, owner.teamId)!!.ownerConfirmed)
        assertTrue(databaseA.workLogDao().getTeamPayment(paymentId, owner.teamId)!!.cashHandedOverAt > 0)
        // The correction follows its payment, so nothing is left to hand over.
        assertTrue(outstandingCashByCurrency(databaseA.workLogDao().getAllTeamPayments(owner.teamId)).isEmpty())
        repoB.sync()
        assertTrue(databaseB.workLogDao().getTeamPayment(paymentId, member.teamId)!!.cashHandedOverAt > 0)

        // Owner links the payment to a private payment record; the link stays local.
        val privatePaymentId = 77L
        repoA.linkPaymentToPrivate(paymentId, privatePaymentId)
        assertEquals(privatePaymentId, databaseA.workLogDao().getTeamPayment(paymentId, owner.teamId)!!.linkedPaymentId)
        repoA.sync()
        repoB.sync()
        assertEquals(privatePaymentId, databaseA.workLogDao().getTeamPayment(paymentId, owner.teamId)!!.linkedPaymentId)
        assertNull(databaseB.workLogDao().getTeamPayment(paymentId, member.teamId)!!.linkedPaymentId)

        // The server refuses edits and deletes of a payment, and a second hand-over change.
        try {
            InMemoryTeamBackend(member).sync(
                since = 0,
                jobs = emptyList(),
                entries = emptyList(),
                payments = listOf(
                    TeamPaymentDto(
                        id = paymentId,
                        jobId = jobId,
                        workerUid = member.memberId,
                        workerName = "Ben",
                        amountMinor = 99_000,
                        currency = "GBP",
                        paidAt = System.currentTimeMillis(),
                    ),
                ),
            )
            // Write-once: the existing record is kept, not changed.
            repoA.sync()
            assertEquals(10_000L, databaseA.workLogDao().getTeamPayment(paymentId, owner.teamId)!!.amountMinor)
        } catch (error: TeamException) {
            fail("A retry with an existing id must not fail: ${error.error}")
        }
    }

    @Test
    fun leaveWarningsShowUnsyncedChangesAndCashNotHandedOver() = runBlocking {
        val owner = repoA.createTeam("Warn Team", "Anna")
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        val jobId = repoA.saveJob(
            null, "Warn job", "", "", day, "GBP",
            assignedUids = listOf(member.memberId),
            amountToCollectMinor = 5_000,
        )
        repoA.sync()
        repoB.sync()

        assertEquals(0, repoB.unsyncedCount())
        InMemoryTeamStore.networkDown = true
        val paymentId = repoB.recordPayment(jobId, 5_000, TeamPaymentMethod.CASH)
        assertEquals(1, repoB.unsyncedCount())
        val pending = databaseB.workLogDao().getTeamPayment(paymentId, member.teamId)!!
        assertEquals(mapOf("GBP" to 5_000L), outstandingCashByCurrency(listOf(pending), member.memberId))

        InMemoryTeamStore.networkDown = false
        repoB.sync()
        repoA.sync()
        assertEquals(0, repoB.unsyncedCount())
        val ownerRow = databaseA.workLogDao().getTeamPayment(paymentId, owner.teamId)!!
        assertEquals(mapOf("GBP" to 5_000L), outstandingCashByCurrency(listOf(ownerRow), member.memberId))
        repoA.markPaymentHandedOver(paymentId)
        repoB.sync()
        assertTrue(outstandingCashByCurrency(databaseB.workLogDao().getAllTeamPayments(member.teamId), member.memberId).isEmpty())
    }

    @Test
    fun newMemberWaitsForApproval_andDeclinedRequestClearsThePhone() = runBlocking {
        val owner = repoA.createTeam("Approval Team", "Anna")
        val jobId = repoA.saveJob(null, "Owner job", "", "", day, "GBP")
        repoA.sync()

        // Joining with the code is only a request. The worker gets no team data yet.
        val request = repoB.joinTeam(owner.inviteCode, "Ben")
        assertTrue(request.pending)
        assertTrue(storeB.load()!!.pending)
        val waiting = repoB.sync()
        assertTrue("A pending requester gets no members", waiting.members.isEmpty())
        assertTrue(storeB.load()!!.pending)
        assertTrue(repoB.observeJobs(request.teamId).first().isEmpty())
        try {
            InMemoryTeamBackend(storeB.load()).sync(0, emptyList(), emptyList())
            fail("Expected FORBIDDEN for a pending requester syncing team data")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }
        // The owner sees the request and can accept only as the owner.
        val requestRow = repoA.refreshOverview().single { it.id == request.memberId }
        assertEquals(TeamMemberStatus.PENDING, requestRow.status)
        try {
            repoB.acceptMember(request.memberId)
            fail("Expected FORBIDDEN for a pending requester accepting themselves")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }
        try {
            repoB.declineMember(request.memberId)
            fail("Expected FORBIDDEN for a non-owner declining a request")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }

        // The requester links an email while waiting for the owner.
        assertEquals("ben@example.test", repoB.linkEmail("ben@example.test", "secret3"))

        // The owner declines: the waiting phone is released and shown the answer.
        repoA.declineMember(request.memberId)
        assertEquals(listOf("Anna"), repoA.refreshOverview().map { it.name })
        try {
            repoB.sync()
            fail("Expected REQUEST_DECLINED")
        } catch (error: TeamException) {
            assertEquals(TeamError.REQUEST_DECLINED, error.error)
        }
        assertNull(storeB.load())
        assertTrue(databaseB.workLogDao().getAllTeamJobs(request.teamId).isEmpty())

        // The same account (with its email) can ask again; its user id stays the same.
        val again = repoB.joinTeam(owner.inviteCode, "Ben")
        assertTrue(again.pending)
        assertEquals(request.memberId, again.memberId)
        assertEquals("ben@example.test", again.email)
        val phoneDb = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            WorkLogDatabase::class.java,
        ).allowMainThreadQueries().build()
        val phoneStore = MemoryTeamSessionStore()
        try {
            val phoneRepo = TeamRepository(phoneDb, phoneStore, projectId, testApiKey)
            val restoredPending = phoneRepo.signInWithEmail("ben@example.test", "secret3")
            assertTrue(restoredPending.pending)
            phoneRepo.sync()
            assertTrue(phoneStore.load()!!.pending)

            // The owner accepts. Both phones become normal members and get an assigned job.
            repoA.acceptMember(again.memberId)
            val acceptedMember = repoA.sync().members.single { it.id == again.memberId }
            assertEquals(TeamMemberStatus.ACTIVE, acceptedMember.status)
            repoA.saveJob(jobId, "Owner job", "", "", day, "GBP", assignedUids = listOf(again.memberId))
            repoA.sync()
            repoB.sync()
            phoneRepo.sync()
            assertFalse(storeB.load()!!.pending)
            assertFalse(phoneStore.load()!!.pending)
            assertEquals(listOf("Owner job"), repoB.observeJobs(again.teamId).first().map { it.title })
            assertEquals(listOf("Owner job"), phoneRepo.observeJobs(again.teamId).first().map { it.title })
        } finally {
            phoneDb.close()
        }
    }

    @Test
    fun pendingRequesterCanCancel_theRequestAndAskAgain() = runBlocking {
        val owner = repoA.createTeam("Cancel Team", "Anna")
        val request = repoB.joinTeam(owner.inviteCode, "Ben")
        assertTrue(request.pending)
        // Cancelling uses the same action as leaving a team.
        repoB.leaveTeam()
        assertNull(storeB.load())
        assertEquals(listOf("Anna"), repoA.refreshOverview().map { it.name })
        // The invite code still works for a new request, and the owner can accept it.
        val again = repoB.joinTeam(owner.inviteCode, "Ben")
        assertTrue(again.pending)
        repoA.acceptMember(again.memberId)
        assertEquals(TeamMemberStatus.ACTIVE, repoA.refreshOverview().single { it.id == again.memberId }.status)
        repoB.sync()
        assertFalse(storeB.load()!!.pending)
    }

    @Test
    fun doneJobWithoutPaymentIsFlagged() = runBlocking {
        val owner = repoA.createTeam("Flag Team", "Anna")
        val jobId = repoA.saveJob(null, "Done job", "", "", day, "GBP", status = TeamJobStatus.DONE)
        repoA.sync()
        val job = databaseA.workLogDao().getTeamJob(jobId, owner.teamId)!!
        assertTrue(doneJobHasNoPayment(job, emptyList()))
        assertFalse(jobAmountDiffers(job, emptyList()))
    }

    @Test
    fun workerDaysOffReachTheOwner_andRemovalLeavesBothPhones() = runBlocking {
        val owner = repoA.createTeam("Days Off Team", "Anna")
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        val secondDay = day + 1

        // A worker marks days off offline; the rows are dirty until sync.
        InMemoryTeamStore.networkDown = true
        repoB.markDayOff(day)
        repoB.markDayOff(secondDay)
        repoB.markDayOff(day)
        assertEquals("Marking the same day again adds no row", 2, repoB.unsyncedCount())
        InMemoryTeamStore.networkDown = false
        repoB.sync()
        assertEquals(0, repoB.unsyncedCount())
        assertEquals(listOf(day, secondDay), repoB.observeDaysOff(member.teamId).first().map { it.workDate })

        // The owner sees the days off after sync, with the worker's name.
        repoA.sync()
        val ownerDays = repoA.observeDaysOff(owner.teamId).first()
        assertEquals(listOf(day, secondDay), ownerDays.map { it.workDate })
        assertEquals(listOf("Ben", "Ben"), ownerDays.map { it.memberName })

        // The worker removes one day; the owner sees the removal at the next sync.
        repoB.unmarkDayOff(day)
        assertEquals(1, repoB.unsyncedCount())
        repoB.sync()
        repoA.sync()
        assertEquals(listOf(secondDay), repoB.observeDaysOff(member.teamId).first().map { it.workDate })
        assertEquals(listOf(secondDay), repoA.observeDaysOff(owner.teamId).first().map { it.workDate })
        assertTrue(databaseB.workLogDao().getTeamDayOff(dayOffId(member.memberId, day), member.teamId)!!.deleted)

        // The owner cannot mark a day off (workers only).
        try {
            repoA.markDayOff(secondDay + 1)
            fail("Expected FORBIDDEN for the owner marking a day off")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }

        // The backend refuses day-off writes from the owner, also when called directly.
        try {
            InMemoryTeamBackend(owner).sync(
                since = 0,
                jobs = emptyList(),
                entries = emptyList(),
                daysOff = listOf(
                    TeamDayOffDto(
                        id = dayOffId(owner.memberId, secondDay + 1),
                        memberId = owner.memberId,
                        workDate = secondDay + 1,
                        updatedAt = System.currentTimeMillis(),
                    ),
                ),
            )
            fail("Expected FORBIDDEN for the owner writing a day off")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }
        // The backend always stores a worker's own member id and name, not the request's.
        InMemoryTeamBackend(member).sync(
            since = 0,
            jobs = emptyList(),
            entries = emptyList(),
            daysOff = listOf(
                TeamDayOffDto(
                    id = dayOffId(member.memberId, secondDay + 1),
                    memberId = "someone-else",
                    memberName = "Other",
                    workDate = secondDay + 1,
                    updatedAt = System.currentTimeMillis(),
                ),
            ),
        )
        repoA.sync()
        val ownerDaysNow = repoA.observeDaysOff(owner.teamId).first()
        assertEquals(listOf(secondDay, secondDay + 1), ownerDaysNow.map { it.workDate })
        assertEquals(listOf("Ben", "Ben"), ownerDaysNow.map { it.memberName })
    }

    @Test
    fun leavingTeamRemovesDaysOffToo() = runBlocking {
        val owner = repoA.createTeam("Days Off Leave Team", "Anna")
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        repoB.markDayOff(day)
        repoB.sync()
        repoA.sync()
        assertEquals(listOf(day), repoA.observeDaysOff(owner.teamId).first().map { it.workDate })
        repoB.leaveTeam()
        assertTrue(databaseB.workLogDao().getAllTeamDaysOff(member.teamId).isEmpty())
        assertNull(storeB.load())
        // The owner's next sync drops the days off of the member who left.
        repoA.sync()
        assertTrue(repoA.observeDaysOff(owner.teamId).first().isEmpty())
    }

    @Test
    fun ownerDeletesTeamData_andRemovedJobsAndPhonesLeaveTheServer() = runBlocking {
        val owner = repoA.createTeam("Delete Team", "Anna")
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        val mail = "anna-${System.nanoTime()}@example.test"
        assertEquals(mail, repoA.linkEmail(mail, "secret-1"))

        // Shared data with a client phone number, and a job the owner removes (a tombstone).
        val removedJob = repoA.saveJob(
            null, "Removed job", "", "1 Main Street", day, "GBP",
            assignedUids = listOf(member.memberId), contactName = "Jane", contactPhone = "+441234",
        )
        val liveJob = repoA.saveJob(null, "Live job", "", "", day, "GBP", assignedUids = listOf(member.memberId))
        repoA.sync()
        repoB.sync()
        repoA.deleteJob(removedJob)
        repoA.sync()
        repoB.sync()
        repoB.saveEntry(null, liveJob, day, 60, 0, "Done")
        repoB.recordPayment(liveJob, 5_000)
        repoB.markDayOff(day)
        repoB.sync()
        repoA.sync()
        val team = InMemoryTeamStore.teams.getValue(owner.teamId)
        assertTrue("A removed job stays on the server until the wipe", team.jobs.getValue(removedJob).deleted)
        assertEquals("+441234", team.jobs.getValue(removedJob).contactPhone)
        assertEquals(1, team.entries.size)
        assertEquals(1, team.payments.size)
        assertEquals(1, team.daysOff.size)

        // A worker cannot delete team data.
        try {
            repoB.deleteTeam()
            fail("Expected FORBIDDEN for a worker deleting the team")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }
        assertNotNull(storeB.load())
        assertTrue(InMemoryTeamStore.teams.containsKey(owner.teamId))

        // The owner deletes the team and all team data; the owner phone clears its shared copy.
        repoA.deleteTeam()
        assertNull(storeA.load())
        assertTrue(databaseA.workLogDao().getAllTeamJobs(owner.teamId).isEmpty())
        assertTrue(databaseA.workLogDao().getAllTeamEntries(owner.teamId).isEmpty())
        assertTrue(databaseA.workLogDao().getAllTeamPayments(owner.teamId).isEmpty())
        assertTrue(databaseA.workLogDao().getAllTeamDaysOff(owner.teamId).isEmpty())

        // Nothing is left on the server: with the team go the removed job with its client
        // phone number, the entries, payments, days off, members and the invite code.
        assertFalse(InMemoryTeamStore.teams.containsKey(owner.teamId))
        assertNull(InMemoryTeamStore.privateInvites[owner.teamId])
        assertTrue(InMemoryTeamStore.invites.values.none { it == owner.teamId })

        // The worker's next sync finds no team and clears the shared copy on the worker phone.
        try {
            repoB.sync()
            fail("Expected UNAUTHORIZED after the owner deleted the team")
        } catch (error: TeamException) {
            assertEquals(TeamError.UNAUTHORIZED, error.error)
        }
        assertNull(storeB.load())
        assertTrue(databaseB.workLogDao().getAllTeamJobs(member.teamId).isEmpty())
        assertTrue(databaseB.workLogDao().getAllTeamEntries(member.teamId).isEmpty())
        assertTrue(databaseB.workLogDao().getAllTeamPayments(member.teamId).isEmpty())
        assertTrue(databaseB.workLogDao().getAllTeamDaysOff(member.teamId).isEmpty())

        // The linked email account is kept for the next team.
        val next = repoA.createTeam("Next Team", "Anna")
        assertEquals(mail, next.email)
        assertTrue(next.teamId != owner.teamId)
    }

    @Test
    fun ownerDeletesAccount_teamAndSignInGo_privateDataStays() = runBlocking {
        val owner = repoA.createTeam("Delete Account", "Anna")
        val mail = "anna-${System.nanoTime()}@example.test"
        assertEquals(mail, repoA.linkEmail(mail, "secret-1"))

        // A wrong password changes nothing.
        try {
            repoA.deleteAccount("wrong")
            fail("Expected BAD_CREDENTIALS for a wrong password")
        } catch (error: TeamException) {
            assertEquals(TeamError.BAD_CREDENTIALS, error.error)
        }
        assertNotNull(storeA.load())
        assertTrue(InMemoryTeamStore.teams.containsKey(owner.teamId))

        // The account and the whole team go; the phone clears its shared copy.
        repoA.deleteAccount("secret-1")
        assertNull(storeA.load())
        assertFalse(InMemoryTeamStore.teams.containsKey(owner.teamId))
        assertTrue(InMemoryTeamStore.invites.values.none { it == owner.teamId })
        assertTrue(InMemoryTeamStore.accounts.isEmpty())
        assertTrue(InMemoryTeamStore.userTeams.isEmpty())
        assertTrue(databaseA.workLogDao().getAllTeamJobs(owner.teamId).isEmpty())

        // The deleted sign-in no longer works.
        try {
            repoB.signInWithEmail(mail, "secret-1")
            fail("Expected BAD_CREDENTIALS for a deleted account")
        } catch (error: TeamException) {
            assertEquals(TeamError.BAD_CREDENTIALS, error.error)
        }
    }

    @Test
    fun workerDeletesAccount_teamStays_accountAndSignInGo() = runBlocking {
        val owner = repoA.createTeam("Worker Account", "Anna")
        val member = joinApproved(repoA, repoB, owner.inviteCode, "Ben")
        val mail = "ben-${System.nanoTime()}@example.test"
        assertEquals(mail, repoB.linkEmail(mail, "secret-2"))
        repoB.sync()

        // A wrong password changes nothing.
        try {
            repoB.deleteAccount("wrong")
            fail("Expected BAD_CREDENTIALS for a wrong password")
        } catch (error: TeamException) {
            assertEquals(TeamError.BAD_CREDENTIALS, error.error)
        }
        assertNotNull(storeB.load())
        assertTrue(InMemoryTeamStore.teams.getValue(owner.teamId).members.containsKey(member.memberId))

        // The worker's account, membership and sign-in go; the team stays.
        repoB.deleteAccount("secret-2")
        assertNull(storeB.load())
        val team = InMemoryTeamStore.teams.getValue(owner.teamId)
        assertFalse(team.members.containsKey(member.memberId))
        assertFalse(InMemoryTeamStore.userTeams.containsKey(member.memberId))
        assertEquals(1, team.members.size)
        assertTrue(InMemoryTeamStore.accounts.isEmpty())

        // The owner still works with the team, and the deleted worker cannot sign in.
        repoA.sync()
        assertEquals(listOf("Anna"), repoA.refreshOverview().map { it.name })
        try {
            repoB.signInWithEmail(mail, "secret-2")
            fail("Expected BAD_CREDENTIALS for a deleted account")
        } catch (error: TeamException) {
            assertEquals(TeamError.BAD_CREDENTIALS, error.error)
        }
    }

    @Test
    fun anonymousOwnerDeletesAccount_withoutPassword() = runBlocking {
        val owner = repoA.createTeam("Anon Account", "Cara")
        repoA.deleteAccount(null)
        assertNull(storeA.load())
        assertFalse(InMemoryTeamStore.teams.containsKey(owner.teamId))
        assertTrue(InMemoryTeamStore.userTeams.isEmpty())
    }

    @Test
    fun pendingRequesterDeletesAccount_requestAndAccountGo() = runBlocking {
        val owner = repoA.createTeam("Pending Account", "Anna")
        val request = repoB.joinTeam(owner.inviteCode, "Ben")
        assertTrue(request.pending)

        // A pending requester has no email link; delete the anonymous account without a password.
        repoB.deleteAccount(null)
        assertNull(storeB.load())
        assertFalse(InMemoryTeamStore.teams.getValue(owner.teamId).members.containsKey(request.memberId))
        assertFalse(InMemoryTeamStore.userTeams.containsKey(request.memberId))

        // The owner no longer sees the request, and the invite code still works for a new account.
        repoA.sync()
        assertEquals(listOf("Anna"), repoA.refreshOverview().map { it.name })
        val again = repoB.joinTeam(owner.inviteCode, "Ben")
        assertTrue(again.pending)
        assertTrue(again.memberId != request.memberId)
    }

    @Test
    fun teamlessEmailAccountDeletesAccount_afterTeamIsGone() = runBlocking {
        val owner = repoA.createTeam("Teamless Account", "Anna")
        val mail = "anna-${System.nanoTime()}@example.test"
        assertEquals(mail, repoA.linkEmail(mail, "secret-1"))
        repoA.deleteTeam()
        assertNull(storeA.load())
        assertEquals(mail, repoA.teamlessEmail.value)

        // A wrong password changes nothing: the account stays and keeps its link.
        try {
            repoA.deleteAccount("wrong")
            fail("Expected BAD_CREDENTIALS for a wrong password")
        } catch (error: TeamException) {
            assertEquals(TeamError.BAD_CREDENTIALS, error.error)
        }
        assertEquals(mail, repoA.teamlessEmail.value)
        assertTrue(InMemoryTeamStore.accounts.containsKey(mail))

        // The right password deletes the account and clears the remembered email.
        repoA.deleteAccount("secret-1")
        assertNull(repoA.teamlessEmail.value)
        assertTrue(InMemoryTeamStore.accounts.isEmpty())
        try {
            repoB.signInWithEmail(mail, "secret-1")
            fail("Expected BAD_CREDENTIALS for a deleted account")
        } catch (error: TeamException) {
            assertEquals(TeamError.BAD_CREDENTIALS, error.error)
        }

        // An email sign-in that finds no team also remembers the account, so it can be deleted.
        val other = repoA.createTeam("Other Account", "Dora")
        val doraMail = "dora-${System.nanoTime()}@example.test"
        assertEquals(doraMail, repoA.linkEmail(doraMail, "secret-4"))
        repoA.deleteTeam()
        val phone = repoB
        try {
            phone.signInWithEmail(doraMail, "secret-4")
            fail("Expected NO_TEAM for an account without a team")
        } catch (error: TeamException) {
            assertEquals(TeamError.NO_TEAM, error.error)
        }
        assertEquals(doraMail, phone.teamlessEmail.value)
        phone.deleteAccount("secret-4")
        assertNull(phone.teamlessEmail.value)
        assertFalse(InMemoryTeamStore.accounts.containsKey(doraMail))
        assertFalse(InMemoryTeamStore.teams.containsKey(other.teamId))
    }
}
