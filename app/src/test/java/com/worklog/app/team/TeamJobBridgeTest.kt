package com.worklog.app.team

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.worklog.app.data.database.TeamDayOffEntity
import com.worklog.app.data.database.TeamJobEntity
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.repository.ClientInput
import com.worklog.app.data.repository.JobInput
import com.worklog.app.data.repository.JobWorkerInput
import com.worklog.app.data.repository.WorkLogRepository
import com.worklog.app.data.repository.WorkerInput
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.RepeatRule
import com.worklog.app.domain.model.WorkedWith
import com.worklog.app.ui.groupWorkerJobs
import com.worklog.app.ui.offWorkerNames
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate

private class Store : TeamSessionStore {
    private val state = MutableStateFlow<TeamSession?>(null)
    override val session: Flow<TeamSession?> = state
    override suspend fun load() = state.value
    override suspend fun save(session: TeamSession) { state.value = session }
    override suspend fun updateLastSeq(teamId: String, seq: Long) { state.value = state.value?.copy(lastSeq = seq) }
    override suspend fun clear() { state.value = null }
}

/** The owner's own jobs, the shared copies, and the worker's finish step. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TeamJobBridgeTest {
    private val today = LocalDate.now().toEpochDay()
    private lateinit var ownerDb: WorkLogDatabase
    private lateinit var benDb: WorkLogDatabase
    private lateinit var own: WorkLogRepository
    private lateinit var owner: TeamRepository
    private lateinit var ben: TeamRepository
    private lateinit var bridge: TeamJobBridge
    private lateinit var benSession: TeamSession
    private var clientId = 0L

    @Before
    fun setUp() = runBlocking {
        InMemoryTeamStore.reset()
        TeamBackends.override = { InMemoryTeamBackend(it) }
        val context: Context = ApplicationProvider.getApplicationContext()
        fun db() = Room.inMemoryDatabaseBuilder(context, WorkLogDatabase::class.java).allowMainThreadQueries().build()
        ownerDb = db()
        benDb = db()
        own = WorkLogRepository(ownerDb)
        own.initialize()
        owner = TeamRepository(ownerDb, Store())
        ben = TeamRepository(benDb, Store())
        bridge = TeamJobBridge(ownerDb, owner)
        val session = owner.createTeam("Bright Clean", "Anna")
        // Ruth and "ben" were added by hand in an older version.
        own.saveWorker(WorkerInput("Ruth"), null)
        own.saveWorker(WorkerInput("ben", defaultPercentage = BigDecimal("40")), null)
        val request = ben.joinTeam(session.inviteCode, "Ben")
        assertTrue(request.pending)
        owner.acceptMember(request.memberId)
        benSession = request
        clientId = own.saveClient(ClientInput(name = "Acme", contactPerson = "Jane", phone = "+44 1"), null)
        syncOwner()
    }

    @After
    fun tearDown() {
        TeamBackends.override = null
        InMemoryTeamStore.reset()
        ownerDb.close()
        benDb.close()
    }

    private suspend fun syncOwner() {
        if (bridge.afterSync(owner.sync().members, today)) owner.sync()
    }

    private val ownerDao get() = ownerDb.workLogDao()
    private suspend fun benWorker() = ownerDao.getAllWorkers().single { it.teamUid == benSession.memberId }
    private suspend fun benJobs() = ben.sync().let { benDb.workLogDao().getAllTeamJobs(benSession.teamId).filter { !it.deleted } }

    private suspend fun input(withBen: Boolean, status: JobStatus = JobStatus.SCHEDULED, repeat: RepeatRule = RepeatRule.NONE, text: String = "Office clean\nKey at reception"): JobInput {
        val me = ownerDao.getOwnerWorker()!!.id
        val rows = listOf(JobWorkerInput(me, BigDecimal("100"))) +
            if (withBen) listOf(JobWorkerInput(benWorker().id, BigDecimal.ZERO)) else emptyList()
        return JobInput(
            jobDate = today, clientId = clientId, address = "1 Main Street", description = text,
            workedWith = WorkedWith.ALONE, hours = BigDecimal("2"), hourlyRateMinor = 6000, notes = "PRIVATE",
            status = status, workers = rows, repeat = repeat,
        )
    }

    @Test
    fun aMemberUsesTheOldColleagueRecord_andLosesTheLinkWhenRemoved() = runBlocking<Unit> {
        val workers = ownerDao.getAllWorkers().filter { !it.isOwner }
        assertEquals(listOf("Ruth", "ben"), workers.map { it.name })
        assertEquals("", workers.first { it.name == "Ruth" }.teamUid)
        assertEquals(40.0, benWorker().defaultPercentage!!, 0.0)
        bridge.linkMembers(emptyList())
        assertEquals("An incomplete list changes nothing", benSession.memberId, benWorker().teamUid)
        owner.removeMember(benSession.memberId)
        syncOwner()
        assertTrue(ownerDao.getAllWorkers().none { it.teamUid.isNotEmpty() })
    }

    @Test
    fun assignedJobReachesTheWorker_andHisStatusComesBack() = runBlocking<Unit> {
        val id = own.saveJob(input(withBen = true), null)
        assertTrue(bridge.publish(id, TeamJobDetails(540, 660, 12_000)))
        owner.sync()
        val job = benJobs().single()
        assertEquals("Office clean", job.title)
        assertEquals("Jane", job.contactName)
        assertEquals(12_000L, job.amountToCollectMinor)
        assertFalse("Private notes stay on the owner's phone", job.toString().contains("PRIVATE"))

        ben.startJob(job.id)
        ben.sync()
        syncOwner()
        assertEquals(JobStatus.IN_PROGRESS.name, ownerDao.getJob(id)!!.status)

        // An edit without new details keeps the time and the amount.
        own.saveJob(input(withBen = true, status = JobStatus.IN_PROGRESS, text = "Office deep clean"), id)
        assertTrue(bridge.publish(id))
        owner.sync()
        val edited = benJobs().single()
        assertEquals(job.id, edited.id)
        assertEquals("Office deep clean", edited.title)
        assertEquals(540, edited.startMinute)
        assertEquals(TeamJobStatus.STARTED, edited.status)

        ben.completeJob(job.id, today, 120, 12_000)
        ben.sync()
        syncOwner()
        assertEquals(JobStatus.COMPLETED.name, ownerDao.getJob(id)!!.status)
        assertEquals(12_000L, ownerDao.getAllTeamPayments(benSession.teamId).single().amountMinor)
        assertEquals(120, ownerDao.getAllTeamEntries(benSession.teamId).single().minutes)
    }

    @Test
    fun ownJobsStayPrivate_unassignAndDeleteTakeTheJobBack() = runBlocking<Unit> {
        val mine = own.saveJob(input(withBen = false), null)
        val past = own.saveJob(input(withBen = true, status = JobStatus.COMPLETED), null)
        assertFalse(bridge.publish(mine))
        assertFalse("A finished job is not sent as new work", bridge.publish(past))
        syncOwner()
        assertTrue(benJobs().isEmpty())

        val id = own.saveJob(input(withBen = true), null)
        bridge.publish(id)
        owner.sync()
        assertEquals(1, benJobs().size)
        own.saveJob(input(withBen = false), id)
        bridge.publish(id)
        owner.sync()
        assertTrue(benJobs().isEmpty())

        own.saveJob(input(withBen = true), id)
        bridge.publish(id)
        owner.sync()
        assertEquals(1, benJobs().size)
        val before = bridge.linkedIds()
        own.deleteJob(id)
        assertTrue(bridge.removeOrphans(before))
        owner.sync()
        assertTrue(benJobs().isEmpty())
    }

    @Test
    fun repeatingAndDuplicatedJobsGetTheirOwnSharedCopy() = runBlocking<Unit> {
        val id = own.saveJob(input(withBen = true, repeat = RepeatRule.WEEKLY), null)
        bridge.publish(id)
        syncOwner()
        val jobs = benJobs()
        assertEquals(3, jobs.size)
        assertEquals(setOf(today, today + 7, today + 14), jobs.map { it.workDate }.toSet())
        val copy = own.duplicateJob(id)
        assertNull(ownerDao.getJob(copy)!!.teamJobId)
        val before = bridge.linkedIds()
        own.stopRepeating(id)
        bridge.removeOrphans(before)
        syncOwner()
        assertEquals("The first visit and the duplicate", 2, benJobs().size)
    }

    @Test
    fun finishSavesAllOrNothing_andStillWorksWhenAColleagueWasFaster() = runBlocking<Unit> {
        val id = own.saveJob(input(withBen = true), null)
        bridge.publish(id)
        owner.sync()
        val job = benJobs().single()
        try {
            ben.completeJob(job.id, today, 60, 100, "bitcoin")
            fail("Expected INVALID_INPUT")
        } catch (error: TeamException) {
            assertEquals(TeamError.INVALID_INPUT, error.error)
        }
        val dao = benDb.workLogDao()
        assertTrue("The hours are rolled back too", dao.getAllTeamEntries(benSession.teamId).isEmpty())
        assertEquals(TeamJobStatus.PLANNED, dao.getTeamJob(job.id, benSession.teamId)!!.status)

        ben.finishJob(job.id)
        ben.completeJob(job.id, today, 60)
        assertEquals(60, dao.getAllTeamEntries(benSession.teamId).single().minutes)
    }

    @Test
    fun timedHoursAreRoundedAndForgottenTimersAreIgnored() {
        val minute = 60_000L
        assertNull(timedMinutes(0, 100 * minute))
        assertNull(timedMinutes(200 * minute, 100 * minute))
        assertEquals(15, timedMinutes(minute, 2 * minute))
        assertEquals(120, timedMinutes(minute, 124 * minute))
        assertEquals(135, timedMinutes(minute, 130 * minute))
        assertNull(timedMinutes(minute, 1000 * minute))
    }

    @Test
    fun workerListPutsTheStartedJobFirst() {
        fun job(id: String, day: Long, status: String, start: Int = -1) = TeamJobItem(
            TeamJobEntity(id = id, teamId = "t", title = id, workDate = day, createdBy = "", createdByName = "", updatedAt = 1, assignedUids = "ben", startMinute = start, status = status),
            emptyList(),
        )
        val jobs = listOf(
            job("later", 100, "planned", 800), job("early", 100, "planned", 500), job("next", 101, "planned"),
            job("forgotten", 95, "planned"), job("ancient", 10, "planned"), job("done", 99, "done"), job("cancelled", 100, "cancelled"),
        )
        val groups = groupWorkerJobs(jobs, "ben", 100)
        assertEquals("early", groups.main!!.job.id)
        assertEquals(setOf("later", "cancelled"), groups.today.map { it.job.id }.toSet())
        assertEquals(listOf("forgotten"), groups.unfinished.map { it.job.id })
        assertEquals(listOf("next"), groups.nextDays.map { it.job.id })
        assertEquals(listOf("done"), groups.finished.map { it.job.id })
        val withStarted = groupWorkerJobs(jobs + job("now", 100, "started", 900), "ben", 100)
        assertEquals("now", withStarted.main!!.job.id)
        assertTrue(groupWorkerJobs(jobs, "other", 100).isEmpty)
    }

    @Test
    fun ownerWarningNamesAssignedWorkersWhoAreOffOnTheJobDate() {
        val members = listOf(
            TeamMemberDto("ben", "Ben", "member"),
            TeamMemberDto("dan", "Dan", "member"),
            TeamMemberDto("anna", "Anna", "owner"),
        )
        fun off(memberId: String, day: Long, deleted: Boolean = false) = TeamDayOffEntity(
            id = dayOffId(memberId, day),
            teamId = "t",
            memberId = memberId,
            workDate = day,
            updatedAt = 1,
            deleted = deleted,
        )
        val daysOff = listOf(off("ben", 100), off("dan", 101), off("dan", 100, deleted = true))
        assertEquals(listOf("Ben"), offWorkerNames(100, listOf("ben", "dan"), daysOff, members))
        assertEquals(listOf("Dan"), offWorkerNames(101, listOf("ben", "dan"), daysOff, members))
        assertTrue(offWorkerNames(100, listOf("dan"), daysOff, members).isEmpty())
        assertTrue(offWorkerNames(102, listOf("ben"), daysOff, members).isEmpty())
        assertTrue(offWorkerNames(100, emptyList(), daysOff, members).isEmpty())
        // A removed member or a pending person is not active: no warning.
        assertTrue(offWorkerNames(100, listOf("gone"), listOf(off("gone", 100)), members).isEmpty())
        val withPending = members + TeamMemberDto("pat", "Pat", "member", status = TeamMemberStatus.PENDING)
        assertTrue(offWorkerNames(100, listOf("pat"), listOf(off("pat", 100)), withPending).isEmpty())
    }

    @Test
    fun ownerDeletesTeam_ownJobsLoseTheSharedLink() = runBlocking<Unit> {
        val id = own.saveJob(input(withBen = true), null)
        bridge.publish(id)
        syncOwner()
        val sharedId = ownerDao.getJob(id)!!.teamJobId
        assertTrue("The shared job is linked", sharedId != null)
        val removedSharedId = requireNotNull(sharedId)

        owner.deleteTeam()

        // The private job stays on the owner phone; the link to the removed shared copy is gone,
        // so a later team never sees a stale shared job id.
        val kept = ownerDao.getJob(id)!!
        assertEquals(id, kept.id)
        assertNull(kept.teamJobId)
        assertTrue(InMemoryTeamStore.teams.values.none { team -> team.jobs.containsKey(removedSharedId) })
    }
}
