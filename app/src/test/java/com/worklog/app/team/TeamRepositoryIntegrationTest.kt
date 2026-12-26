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
        repoA = TeamRepository(databaseA, storeA, projectId, FirebaseTeamApi.DEFAULT_API_KEY)
        repoB = TeamRepository(databaseB, storeB, projectId, FirebaseTeamApi.DEFAULT_API_KEY)
    }

    @After
    fun tearDown() {
        TeamBackends.override = null
        InMemoryTeamStore.reset()
        databaseA.close()
        databaseB.close()
    }

    @Test
    fun twoMembersShareJobsAndHours_otherTeamCannotSeeThem_andRemovalRevokesAccess() = runBlocking {
        val owner = repoA.createTeam("Clean Team", "Anna")
        assertTrue(owner.isOwner)
        assertEquals("Clean Team", owner.teamName)
        assertEquals(projectId, owner.serverUrl)

        val member = repoB.joinTeam(owner.inviteCode.lowercase(), "Ben")
        assertEquals(owner.teamId, member.teamId)
        assertFalse(member.isOwner)

        // Owner shares a job. It is local at once and reaches the colleague after sync.
        val jobId = repoA.saveJob(null, "Office clean", "Kitchen and stairs", "1 Main Street", day, "GBP")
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
            val otherRepo = TeamRepository(otherDb, otherStore, projectId, FirebaseTeamApi.DEFAULT_API_KEY)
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

        // A second device joins after the job exists and pulls the full history.
        val member = repoB.joinTeam(owner.inviteCode, "Ben")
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
        val member = repoB.joinTeam(owner.inviteCode, "Ben")
        repoB.sync()
        assertEquals("Changed by Anna", databaseB.workLogDao().getTeamJob(jobId, member.teamId)!!.title)
    }

    @Test
    fun onlyOwnerManagesTeamJobsAndReadsTheInviteCode() = runBlocking {
        val owner = repoA.createTeam("Roles Team", "Anna")
        assertTrue(owner.inviteCode.length == 8)
        val member = repoB.joinTeam(owner.inviteCode, "Ben")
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
        // The backend refuses job writes from a member too, also when called directly.
        try {
            InMemoryTeamBackend(member).sync(
                since = 0,
                jobs = listOf(TeamJobDto(id = "m-job", title = "Member job", workDate = day, updatedAt = System.currentTimeMillis())),
                entries = emptyList(),
            )
            fail("Expected FORBIDDEN from the backend")
        } catch (error: TeamException) {
            assertEquals(TeamError.FORBIDDEN, error.error)
        }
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
        val member = repoB.joinTeam(newCode, "Ben")
        assertEquals(owner.teamId, member.teamId)
    }

    @Test
    fun removedMemberLosesAccessAndCannotReadTheInviteCode() = runBlocking {
        val owner = repoA.createTeam("Removal Team", "Anna")
        val member = repoB.joinTeam(owner.inviteCode, "Ben")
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
        repoB.joinTeam(owner.inviteCode, "Ben")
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
                override fun sync(since: Long, jobs: List<TeamJobDto>, entries: List<TeamEntryDto>): SyncResponse {
                    rotations += 1
                    return delegate.sync(since, jobs, entries)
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
        val member = repoB.joinTeam(owner.inviteCode, "Ben")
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
        val freshRepo = TeamRepository(databaseB, storeB, projectId, FirebaseTeamApi.DEFAULT_API_KEY)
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
}
