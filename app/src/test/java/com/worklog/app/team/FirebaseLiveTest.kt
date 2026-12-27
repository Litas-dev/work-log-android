package com.worklog.app.team

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.worklog.app.BuildConfig
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.repository.WorkLogRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

private class LiveSessionStore : TeamSessionStore {
    private val _session = MutableStateFlow<TeamSession?>(null)
    override val session: Flow<TeamSession?> = _session
    override suspend fun load(): TeamSession? = _session.value
    override suspend fun save(session: TeamSession) { _session.value = session }
    override suspend fun updateLastSeq(teamId: String, seq: Long) {
        val current = _session.value ?: return
        if (current.teamId == teamId && seq > current.lastSeq) _session.value = current.copy(lastSeq = seq)
    }
    override suspend fun clear() { _session.value = null }
}

/**
 * End-to-end test against the real Firestore project and anonymous Firebase Auth.
 * It runs only when the environment variable FIREBASE_LIVE_TEST=1 is set:
 *   FIREBASE_LIVE_TEST=1 ./gradlew :app:testDebugUnitTest --tests '*FirebaseLiveTest*'
 * Each run creates a new team in the project. Firestore rules must be published first
 * (see firebase/firestore.rules).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirebaseLiveTest {

    private lateinit var dbA: WorkLogDatabase
    private lateinit var dbB: WorkLogDatabase
    private val day = LocalDate.of(2026, 12, 24).toEpochDay()

    @Before
    fun setUp() = runBlocking {
        assumeTrue("Set FIREBASE_LIVE_TEST=1 to run live Firebase tests", System.getenv("FIREBASE_LIVE_TEST") == "1")
        TeamBackends.override = null
        val context: Context = ApplicationProvider.getApplicationContext()
        dbA = Room.inMemoryDatabaseBuilder(context, WorkLogDatabase::class.java).allowMainThreadQueries().build()
        dbB = Room.inMemoryDatabaseBuilder(context, WorkLogDatabase::class.java).allowMainThreadQueries().build()
        WorkLogRepository(dbA).initialize()
        WorkLogRepository(dbB).initialize()
    }

    @After
    fun tearDown() {
        if (::dbA.isInitialized) dbA.close()
        if (::dbB.isInitialized) dbB.close()
    }

    @Test
    fun realFirestoreTeamLifecycle() = runBlocking {
        val storeA = LiveSessionStore()
        val storeB = LiveSessionStore()
        // The live key comes from FIREBASE_API_KEY (environment or Gradle property) via BuildConfig.
        assumeTrue("Set FIREBASE_API_KEY to run the live Firebase test", BuildConfig.FIREBASE_API_KEY.isNotBlank())
        val repoA = TeamRepository(dbA, storeA, apiKey = BuildConfig.FIREBASE_API_KEY)
        val repoB = TeamRepository(dbB, storeB, apiKey = BuildConfig.FIREBASE_API_KEY)

        val owner = repoA.createTeam("Live test team", "Anna")
        assertEquals("kostas-coding-ai", owner.serverUrl)
        assertTrue(owner.token.isNotBlank())

        val request = repoB.joinTeam(owner.inviteCode, "Ben")
        assertTrue(request.pending)
        repoA.acceptMember(request.memberId)
        repoB.sync()
        val member = repoB.session.first()!!
        assertFalse(member.pending)
        assertEquals(owner.teamId, member.teamId)

        val jobId = repoA.saveJob(
            null, "Office clean", "Kitchen", "1 Main Street", day, "GBP",
            assignedUids = listOf(member.memberId),
        )
        repoA.sync()
        repoB.sync()
        assertEquals(listOf("Office clean"), repoB.observeJobs(member.teamId).first().map { it.title })

        val entryId = repoB.saveEntry(null, jobId, day, 90, 500, "Kitchen")
        repoB.sync()
        repoA.sync()
        assertEquals(90, dbA.workLogDao().getTeamEntry(entryId, owner.teamId)!!.minutes)

        // Owner edits Ben's entry, then Ben's next sync gets the edit.
        repoA.saveEntry(entryId, jobId, day, 120, 500, "Edited by owner")
        repoA.sync()
        repoB.sync()
        assertEquals(120, dbB.workLogDao().getTeamEntry(entryId, member.teamId)!!.minutes)

        val newCode = repoA.rotateInvite()
        assertEquals(8, newCode.length)
        assertTrue(repoA.refreshOverview().any { it.name == "Ben" })

        // Removing the member blocks access at once (rules check the member document).
        repoA.removeMember(member.memberId)
        try {
            repoB.sync()
            fail("Expected UNAUTHORIZED after removal")
        } catch (error: TeamException) {
            assertEquals(TeamError.UNAUTHORIZED, error.error)
        }
        assertNull(storeB.load())
        assertTrue(dbB.workLogDao().getAllTeamJobs(member.teamId).isEmpty())
    }
}
