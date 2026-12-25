package com.worklog.app.team

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.worklog.app.data.database.TeamJobEntity
import com.worklog.app.data.database.TeamWorkEntryEntity
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.repository.ClientInput
import com.worklog.app.data.repository.WorkLogRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.nio.file.Files
import java.time.LocalDate

private class MemoryTeamSessionStore : TeamSessionStore {
    private val _session = MutableStateFlow<TeamSession?>(null)
    private val _serverUrl = MutableStateFlow("")
    override val session: Flow<TeamSession?> = _session
    override val serverUrl: Flow<String> = _serverUrl
    override suspend fun load(): TeamSession? = _session.value
    override suspend fun save(session: TeamSession) { _session.value = session }
    override suspend fun updateLastSeq(teamId: String, seq: Long) {
        val current = _session.value ?: return
        if (current.teamId == teamId && seq > current.lastSeq) _session.value = current.copy(lastSeq = seq)
    }
    override suspend fun clear() { _session.value = null }
    override suspend fun saveServerUrl(url: String) { _serverUrl.value = url }
    fun replaceServerUrl(url: String) {
        val current = _session.value ?: return
        _session.value = current.copy(serverUrl = url)
    }
}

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

    @Before
    fun setUp() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        databaseA = Room.inMemoryDatabaseBuilder(context, WorkLogDatabase::class.java).allowMainThreadQueries().build()
        databaseB = Room.inMemoryDatabaseBuilder(context, WorkLogDatabase::class.java).allowMainThreadQueries().build()
        WorkLogRepository(databaseA).initialize()
        WorkLogRepository(databaseB).initialize()
        storeA = MemoryTeamSessionStore()
        storeB = MemoryTeamSessionStore()
        repoA = TeamRepository(databaseA, storeA, allowCleartext = true)
        repoB = TeamRepository(databaseB, storeB, allowCleartext = true)
    }

    @After
    fun tearDown() {
        databaseA.close()
        databaseB.close()
    }

    @Test
    fun twoMembersShareJobsAndHours_otherTeamCannotSeeThem_andRemovalRevokesAccess() = runBlocking {
        val owner = repoA.createTeam(baseUrl, "Clean Team", "Anna")
        assertTrue(owner.isOwner)
        assertEquals("Clean Team", owner.teamName)

        val member = repoB.joinTeam(baseUrl, owner.inviteCode.lowercase(), "Ben")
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
            val otherRepo = TeamRepository(otherDb, otherStore, allowCleartext = true)
            val other = otherRepo.createTeam(baseUrl, "Other Team", "Chris")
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
        val owner = repoA.createTeam(baseUrl, "Offline Team", "Anna")
        val jobId = repoA.saveJob(null, "Offline job", "", "", day, "GBP")

        // Break the server address: local save must still work and stay pending.
        storeA.replaceServerUrl("http://127.0.0.1:1")
        try {
            repoA.sync()
            fail("Expected NETWORK")
        } catch (error: TeamException) {
            assertEquals(TeamError.NETWORK, error.error)
        }
        val pending = databaseA.workLogDao().getTeamJob(jobId, owner.teamId)!!
        assertTrue("Offline edit stays dirty", pending.dirty)
        assertEquals(listOf(jobId), repoA.observeJobs(owner.teamId).first().map { it.id })

        // Restore the real address. The next sync sends the pending job.
        storeA.replaceServerUrl(baseUrl)
        repoA.sync()
        assertFalse(databaseA.workLogDao().getTeamJob(jobId, owner.teamId)!!.dirty)

        // A second device joins after the job exists and pulls the full history.
        val member = repoB.joinTeam(baseUrl, owner.inviteCode, "Ben")
        repoB.sync()
        assertEquals(listOf("Offline job"), repoB.observeJobs(member.teamId).first().map { it.title })
    }

    @Test
    fun editMadeDuringSyncIsNotOverwrittenByAColleaguesChange() = runBlocking {
        val owner = repoA.createTeam(baseUrl, "Busy Team", "Anna")
        val member = repoB.joinTeam(baseUrl, owner.inviteCode, "Ben")
        val jobId = repoB.saveJob(null, "Original", "", "", day, "GBP")
        repoB.sync()
        repoA.sync()
        repoB.saveJob(jobId, "Changed by Ben", "", "", day, "GBP")
        repoB.sync()

        // The API is created after sync() has read the unsent rows, so this edit lands in the middle of the sync.
        var editDuringSync = true
        val racing = TeamRepository(databaseA, storeA, allowCleartext = true, apiFactory = { url, token ->
            if (editDuringSync) {
                editDuringSync = false
                runBlocking { repoA.saveJob(jobId, "Changed by Anna", "", "", day, "GBP") }
            }
            TeamApi(url, token)
        })
        racing.sync()
        val kept = databaseA.workLogDao().getTeamJob(jobId, owner.teamId)!!
        assertEquals("Changed by Anna", kept.title)
        assertTrue("The edit still waits for the next sync", kept.dirty)

        racing.sync()
        repoB.sync()
        assertEquals("Changed by Anna", databaseB.workLogDao().getTeamJob(jobId, member.teamId)!!.title)
    }

    @Test
    fun leavingDuringARefreshDoesNotBringTheSessionBack() = runBlocking {
        val owner = repoA.createTeam(baseUrl, "Refresh Team", "Anna")
        repoB.joinTeam(baseUrl, owner.inviteCode, "Ben")
        val token = storeB.load()!!.token
        val racing = TeamRepository(databaseB, storeB, allowCleartext = true, apiFactory = { url, _ ->
            runBlocking { storeB.clear() }
            TeamApi(url, token)
        })
        racing.refreshOverview()
        assertNull(storeB.load())
    }

    @Test
    fun leavingTeamRemovesSharedDataButKeepsPrivateRecords() = runBlocking {
        val owner = repoA.createTeam(baseUrl, "Leaving Team", "Anna")
        val member = repoB.joinTeam(baseUrl, owner.inviteCode, "Ben")
        repoA.saveJob(null, "Shared job", "", "", day, "GBP")
        repoA.sync()
        repoB.sync()

        // A phone with a team session cannot create a second team.
        try {
            repoB.createTeam(baseUrl, "Second Team", "Ben")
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
        val freshRepo = TeamRepository(databaseB, storeB, allowCleartext = true)
        try {
            freshRepo.sync()
        } catch (error: TeamException) {
            fail("Sync without a team should do nothing: ${error.error}")
        }
        val newOwner = repoA.rotateInvite()
        assertEquals(8, newOwner.length)
    }

    @Test
    fun rejectsPlainHttpOutsideLocalDebugUseAndInvalidInvites() = runBlocking {
        val strict = TeamRepository(databaseA, storeA, allowCleartext = false)
        try {
            strict.createTeam("http://teams.example.com", "Team", "Anna")
            fail("Expected INVALID_SERVER_URL")
        } catch (error: TeamException) {
            assertEquals(TeamError.INVALID_SERVER_URL, error.error)
        }
        try {
            strict.createTeam("http://127.0.0.1:8787", "Team", "Anna")
            fail("Expected INVALID_SERVER_URL")
        } catch (error: TeamException) {
            assertEquals(TeamError.INVALID_SERVER_URL, error.error)
        }
        try {
            repoA.joinTeam(baseUrl, "BADCODE1", "Ben")
            fail("Expected INVITE_INVALID")
        } catch (error: TeamException) {
            assertEquals(TeamError.INVITE_INVALID, error.error)
        }
        assertNull(storeA.load())
        assertTrue(databaseA.workLogDao().getAllTeamJobs("none").isEmpty())
    }

    companion object {
        private lateinit var process: Process
        private var baseUrl = ""

        @BeforeClass
        @JvmStatic
        fun startServer() {
            val script = listOf(File("../server/src/server.mjs"), File("server/src/server.mjs"))
                .firstOrNull { it.isFile }
                ?: error("Cannot find server/src/server.mjs")
            val dataDir = Files.createTempDirectory("worklog-team-junit-").toFile()
            val port = ServerSocket(0).use { it.localPort }
            process = ProcessBuilder(
                "node",
                script.absolutePath,
                "--host", "127.0.0.1",
                "--port", port.toString(),
                "--data", File(dataDir, "state.json").absolutePath,
            ).redirectErrorStream(true)
                .redirectOutput(File(dataDir, "server.log"))
                .start()
            baseUrl = "http://127.0.0.1:$port"
            val deadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < deadline) {
                try {
                    val connection = URL("$baseUrl/health").openConnection() as HttpURLConnection
                    connection.connectTimeout = 300
                    connection.readTimeout = 300
                    if (connection.responseCode == 200) {
                        connection.disconnect()
                        return
                    }
                    connection.disconnect()
                } catch (_: Exception) {
                    // Server is still starting.
                }
                Thread.sleep(100)
            }
            process.destroyForcibly()
            error("Team server did not start")
        }

        @AfterClass
        @JvmStatic
        fun stopServer() {
            if (::process.isInitialized) process.destroy()
        }
    }
}
