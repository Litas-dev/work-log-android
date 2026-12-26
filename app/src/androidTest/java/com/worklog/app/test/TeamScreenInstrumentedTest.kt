package com.worklog.app.test

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.printToString
import androidx.core.os.LocaleListCompat
import androidx.room.withTransaction
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.worklog.app.BuildConfig
import com.worklog.app.MainActivity
import com.worklog.app.R
import com.worklog.app.WorkLogApplication
import com.worklog.app.data.database.BusinessSettingsEntity
import com.worklog.app.data.repository.AppPreferences
import com.worklog.app.localisation.localizedContext
import com.worklog.app.team.InMemoryTeamBackend
import com.worklog.app.team.InMemoryTeamStore
import com.worklog.app.team.TeamBackends
import com.worklog.app.team.TeamJobDto
import com.worklog.app.team.toSession
import com.worklog.app.team.TeamSyncScheduler
import com.worklog.app.team.TeamSyncWorker
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/**
 * Real-device (emulator) test of the Team screen and the WorkManager background worker.
 * The Firebase backend is replaced by [InMemoryTeamBackend] (debug builds), so the test
 * needs no network access.
 */
@RunWith(AndroidJUnit4::class)
class TeamScreenInstrumentedTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var app: WorkLogApplication
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val day = LocalDate.of(2026, 12, 24).toEpochDay()

    @Before
    fun setUp() {
        InMemoryTeamStore.reset()
        TeamBackends.override = { session -> InMemoryTeamBackend(session) }
        runBlocking {
            context = ApplicationProvider.getApplicationContext()
        app = context as WorkLogApplication
        val repo = app.container.repository
        repo.initialize()
        val dao = app.container.database.workLogDao()
        app.container.database.withTransaction {
            dao.clearAllTeamEntries()
            dao.clearAllTeamJobs()
        }
        dao.upsertSettings(BusinessSettingsEntity(autoCheckUpdates = false))
        app.container.preferences.clearTeamSession()
        app.container.preferences.replace(AppPreferences(languageTag = "en", themeKey = "light", onboardingComplete = true))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en"))
        }
        TeamSyncScheduler.apply(context, false)
        WorkManager.getInstance(context).cancelUniqueWork("team_sync_test").result.get()
            scenario = ActivityScenario.launch(MainActivity::class.java)
        }
    }

    @After
    fun tearDown() {
        TeamBackends.override = null
        InMemoryTeamStore.reset()
        if (!::app.isInitialized) return
        runBlocking {
            runCatching { WorkManager.getInstance(context).cancelUniqueWork("team_sync_test").result.get() }
            runCatching { TeamSyncScheduler.apply(context, false) }
            if (::scenario.isInitialized) runCatching { scenario.close() }
            runCatching { app.container.preferences.clearTeamSession() }
            runCatching {
                val dao = app.container.database.workLogDao()
                app.container.database.withTransaction {
                    dao.clearAllTeamEntries()
                    dao.clearAllTeamJobs()
                }
            }
        }
    }

    private fun text(resId: Int, vararg args: Any?): String {
        val english = localizedContext(context, "en")
        return if (args.isEmpty()) english.getString(resId) else english.getString(resId, *args)
    }

    private fun waitForText(value: String, timeoutMillis: Long = 15_000, substring: Boolean = false) {
        try {
            composeRule.waitUntil(timeoutMillis = timeoutMillis) {
                composeRule.onAllNodesWithText(value, substring = substring).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: Throwable) {
            val tree = runCatching { composeRule.onRoot(useUnmergedTree = true).printToString() }.getOrElse { "unavailable: $it" }
            throw AssertionError("Text not found: '$value'. UI tree:\n${tree.take(5000)}", e)
        }
        composeRule.waitForIdle()
    }

    private fun scrollListTo(value: String) {
        composeRule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(value, substring = false))
        composeRule.waitForIdle()
    }

    private fun fillField(label: String, value: String) {
        val node = composeRule.onAllNodes(hasSetTextAction() and hasText(label, substring = true)).onFirst()
        node.performScrollTo()
        node.performTextReplacement(value)
        composeRule.waitForIdle()
    }

    private fun clickButton(value: String) {
        val node = composeRule.onAllNodes(hasText(value) and hasClickAction()).onFirst()
        // Dialog buttons are not inside a scroll container, so only scroll when possible.
        runCatching { node.performScrollTo() }
        composeRule.waitForIdle()
        node.performClick()
        composeRule.waitForIdle()
    }

    private fun clickText(value: String) {
        val node = composeRule.onAllNodesWithText(value).onFirst()
        // On a small screen the item can be partly behind the bottom bar, so bring it fully into view first.
        runCatching { node.performScrollTo() }
        composeRule.waitForIdle()
        node.performClick()
        composeRule.waitForIdle()
    }

    private fun back() {
        composeRule.onNodeWithContentDescription(text(R.string.action_back), useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
    }

    private fun waitForServerState(timeoutMillis: Long = 15_000, check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (runCatching { check() }.getOrDefault(false)) return
            Thread.sleep(200)
        }
        fail("Server state did not arrive in time")
    }

    private fun waitForWorkFinished(uniqueName: String, timeoutMillis: Long = 25_000): WorkInfo {
        val deadline = System.currentTimeMillis() + timeoutMillis
        var last: WorkInfo? = null
        while (System.currentTimeMillis() < deadline) {
            last = WorkManager.getInstance(context).getWorkInfosForUniqueWork(uniqueName).get().firstOrNull()
            if (last != null && last.state.isFinished) return last
            Thread.sleep(200)
        }
        fail("Work '$uniqueName' did not finish. Last state: ${last?.state}")
        error("unreachable")
    }

    @Test
    fun teamScreenCreatesSharesAndBackgroundWorkerPullsAColleagueUpdate() {
        waitForText(text(R.string.dashboard_title))

        // Settings -> Team.
        composeRule.onNodeWithContentDescription(text(R.string.nav_settings), useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        waitForText(text(R.string.settings_language_title))
        scrollListTo(text(R.string.team_title))
        clickText(text(R.string.team_title))
        waitForText(text(R.string.team_intro_title))

        // Create a team through the real form.
        fillField(text(R.string.team_create_name), "Emulator Team")
        fillField(text(R.string.team_your_name), "Anna")
        clickButton(text(R.string.team_create_button))
        waitForText("Emulator Team")
        waitForText(text(R.string.team_sync_now), substring = true)
        scrollListTo(text(R.string.team_jobs_title))
        waitForText(text(R.string.team_jobs_title))

        val owner = runBlocking { app.container.teamRepository.session.filterNotNull().first() }
        assertTrue(owner.isOwner)

        // Periodic background sync is scheduled as soon as the team is created.
        val periodic = WorkManager.getInstance(context).getWorkInfosForUniqueWork("team_sync").get()
        assertTrue("Periodic team sync should be scheduled", periodic.isNotEmpty())
        assertTrue(
            "Periodic team sync should be waiting or running, not ${periodic.map { it.state }}",
            periodic.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING },
        )

        // Add a shared job and work entry through the UI.
        scrollListTo(text(R.string.team_add_job))
        clickButton(text(R.string.team_add_job))
        fillField(text(R.string.team_job_title), "Office clean")
        fillField(text(R.string.team_job_description), "Kitchen and stairs")
        clickButton(text(R.string.team_save))
        waitForText("Office clean")

        clickButton(text(R.string.team_add_work))
        fillField(text(R.string.team_work_hours), "1.5")
        fillField(text(R.string.team_work_note), "Kitchen")
        clickButton(text(R.string.team_save))
        waitForText("Anna · 1.5 h")
        scrollListTo(text(R.string.team_sync_now))
        waitForText(text(R.string.team_sync_now))
        clickButton(text(R.string.team_sync_now))

        // A second member joins through the backend and sees the owner's UI changes.
        val benAuth = InMemoryTeamBackend().joinTeam(owner.inviteCode, "Ben")
        val benSession = benAuth.session.toSession(BuildConfig.FIREBASE_PROJECT_ID, benAuth.token)
        val benApi = InMemoryTeamBackend(benSession)
        // Only the owner creates jobs; the owner phone's own backend is used for the background job.
        val ownerApi = InMemoryTeamBackend(owner)
        // A worker sees only assigned jobs: the owner assigns the job to Ben.
        val officeJob = runBlocking {
            app.container.database.workLogDao().getAllTeamJobs(owner.teamId).first { it.title == "Office clean" }
        }
        ownerApi.sync(
            since = 0,
            jobs = listOf(
                TeamJobDto(
                    id = officeJob.id,
                    title = "Office clean",
                    description = "Kitchen and stairs",
                    workDate = officeJob.workDate,
                    currency = "GBP",
                    createdBy = owner.memberId,
                    createdByName = "Anna",
                    updatedAt = officeJob.updatedAt + 5000,
                    assignedUids = listOf(benSession.memberId),
                ),
            ),
            entries = emptyList(),
        )
        waitForServerState {
            val snapshot = benApi.sync(0, emptyList(), emptyList())
            snapshot.jobs.any { it.title == "Office clean" } &&
                snapshot.entries.sumOf { it.minutes } == 90
        }

        // Leave the Team tab (a top-level tab has no Back arrow) via the Settings tab so the
        // Team screen's own polling cannot do the background pull.
        composeRule.onNodeWithContentDescription(text(R.string.nav_settings), useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        // Settings keeps its scroll position, so the Team card is visible but the top card is not.
        waitForText(text(R.string.team_title))

        val backgroundJobId = "bg-job-${System.nanoTime()}"
        ownerApi.sync(
            since = 0,
            jobs = listOf(
                TeamJobDto(
                    id = backgroundJobId,
                    title = "Ben background job",
                    workDate = day,
                    currency = "GBP",
                    updatedAt = System.currentTimeMillis(),
                ),
            ),
            entries = emptyList(),
        )

        val request = OneTimeWorkRequestBuilder<TeamSyncWorker>().build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork("team_sync_test", ExistingWorkPolicy.REPLACE, request)
            .result
            .get()
        val finished = waitForWorkFinished("team_sync_test")
        assertEquals(WorkInfo.State.SUCCEEDED, finished.state)

        // The worker wrote the new server job into the real Room database.
        val stored = runBlocking { app.container.database.workLogDao().getAllTeamJobs(owner.teamId) }
        assertTrue(
            "Background sync should store Ben's job; stored=${stored.map { it.title }}",
            stored.any { it.id == backgroundJobId && it.title == "Ben background job" && !it.dirty },
        )

        // Opening the Team screen again shows the job pulled in the background.
        scrollListTo(text(R.string.team_title))
        clickText(text(R.string.team_title))
        waitForText("Emulator Team")
        scrollListTo(text(R.string.team_jobs_title))
        waitForText(text(R.string.team_jobs_title))
        scrollListTo("Ben background job")
        waitForText("Ben background job")
        // Both members are listed after sync.
        scrollListTo("Ben")
        waitForText("Ben")
        assertNotNull(owner.inviteCode)
        assertFalse(owner.inviteCode.isBlank())
    }
}
