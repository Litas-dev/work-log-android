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
import androidx.compose.ui.test.onLast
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
import com.worklog.app.team.TeamSession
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
            dao.clearAllTeamPayments()
            dao.clearAllTeamDaysOff()
        }
        dao.upsertSettings(BusinessSettingsEntity(autoCheckUpdates = false))
        app.container.preferences.clearTeamSession()
        app.container.preferences.replace(AppPreferences(languageTag = "en", themeKey = "light", onboardingComplete = true))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en"))
        }
        // The worker app asks for notifications when it opens. Without this the system dialog
        // covers the app and the test cannot see the worker screens.
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS").close()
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
                    dao.clearAllTeamPayments()
                    dao.clearAllTeamDaysOff()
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

        // The privacy notice sits above the join and create forms, so scroll to the create form.
        scrollListTo(text(R.string.team_create_title))
        waitForText(text(R.string.team_create_title))

        // Create a team through the real form.
        fillField(text(R.string.team_create_name), "Emulator Team")
        // "Your name" is also in the invite code form above, so use the one below it.
        composeRule.onAllNodes(hasSetTextAction() and hasText(text(R.string.team_your_name), substring = true)).onLast().run {
            performScrollTo()
            performTextReplacement("Anna")
        }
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

        // Add a work entry to a team job through the UI.
        runBlocking {
            app.container.teamRepository.saveJob(null, "Office clean", "Kitchen and stairs", "", day, "GBP")
        }
        scrollListTo("Office clean")
        waitForText("Office clean")

        clickButton(text(R.string.team_add_work))
        fillField(text(R.string.team_work_hours), "1.5")
        fillField(text(R.string.team_work_note), "Kitchen")
        clickButton(text(R.string.team_save))
        waitForText("Anna · 1.5 h")
        scrollListTo(text(R.string.team_sync_now))
        waitForText(text(R.string.team_sync_now))
        clickButton(text(R.string.team_sync_now))

        // Ben asks to join through the backend. The owner declines this first request.
        val benRequest = InMemoryTeamBackend().joinTeam(owner.inviteCode, "Ben")
        assertTrue(benRequest.session.pending)
        val benId = benRequest.session.memberId
        val benToken = benRequest.token
        scrollListTo(text(R.string.team_sync_now))
        waitForText(text(R.string.team_sync_now))
        clickButton(text(R.string.team_sync_now))
        scrollListTo(text(R.string.team_requests_title))
        waitForText(text(R.string.team_requests_title))
        // The heading and the buttons are separate list items: bring the button itself on screen.
        scrollListTo(text(R.string.team_decline))
        waitForText(text(R.string.team_decline))
        clickButton(text(R.string.team_decline))
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText(text(R.string.team_requests_title)).fetchSemanticsNodes().isEmpty()
        }
        composeRule.waitForIdle()

        // Ben asks again with the same account. The owner accepts this request in the Team screen.
        val benAgain = InMemoryTeamBackend(
            TeamSession(
                serverUrl = "", teamId = "", teamName = "", memberId = benId, memberName = "Ben",
                role = "member", token = benToken, inviteCode = "",
            ),
        ).joinTeam(owner.inviteCode, "Ben")
        assertTrue(benAgain.session.pending)
        val benSession = benAgain.session.toSession(BuildConfig.FIREBASE_PROJECT_ID, benAgain.token)
        val benApi = InMemoryTeamBackend(benSession)
        // Only the owner creates jobs; the owner phone's own backend is used for the background job.
        val ownerApi = InMemoryTeamBackend(owner)
        scrollListTo(text(R.string.team_sync_now))
        waitForText(text(R.string.team_sync_now))
        clickButton(text(R.string.team_sync_now))
        scrollListTo(text(R.string.team_requests_title))
        waitForText(text(R.string.team_requests_title))
        scrollListTo(text(R.string.team_accept))
        waitForText(text(R.string.team_accept))
        clickButton(text(R.string.team_accept))
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText(text(R.string.team_requests_title)).fetchSemanticsNodes().isEmpty()
        }
        composeRule.waitForIdle()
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

    /** The owner gives a job from the Jobs screen to a team member; the worker's Finish completes it. */
    @Test
    fun ownerAssignsAJobInTheJobForm_andTheWorkerFinishCompletesIt() {
        waitForText(text(R.string.dashboard_title))
        val ben = runBlocking {
            app.container.database.workLogDao().let { dao ->
                dao.getTeamLinkedJobs().forEach { dao.deleteJob(it) }
                dao.getAllWorkers().filter { it.name == "Ben" }.forEach { dao.deleteWorker(it) }
            }
            val owner = app.container.teamRepository.createTeam("Bright Clean", "Anna")
            app.container.repository.saveClient(com.worklog.app.data.repository.ClientInput(name = "Acme Studio", phone = "+44 1"), null)
            val joined = InMemoryTeamBackend().joinTeam(owner.inviteCode, "Ben")
            assertTrue(joined.session.pending)
            // The owner accepts the request, so Ben can get a job in the normal job form.
            InMemoryTeamBackend(owner).acceptMember(joined.session.memberId)
            joined.session.toSession(BuildConfig.FIREBASE_PROJECT_ID, joined.token)
        }
        composeRule.onNodeWithContentDescription(text(R.string.nav_jobs), useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        clickButton(text(R.string.jobs_new))
        waitForText(text(R.string.jobs_new_title))
        // The form syncs when it opens, so the new member is there without opening the Team tab.
        waitForText("Ben")
        if (composeRule.onAllNodesWithText("Acme Studio").fetchSemanticsNodes().isEmpty()) {
            clickText(text(R.string.jobs_select_client))
            waitForText("Acme Studio")
            clickText("Acme Studio")
        }
        fillField(text(R.string.jobs_description), "Office clean")
        clickButton("Ben")
        // The time and money fields appear when the worker is on the job.
        waitForText(text(R.string.team_job_start_time))
        fillField(text(R.string.team_job_start_time), "09:00")
        fillField(text(R.string.team_job_end_time), "11:00")
        fillField(text(R.string.jobs_hours), "2")
        fillField(text(R.string.jobs_hourly_rate_currency, "GBP"), "60")
        clickText(text(R.string.job_worker_collects_amount, "£120.00"))
        clickButton(text(R.string.jobs_save))
        waitForText(text(R.string.job_detail_title))
        waitForText("Ben")

        // Ben gets the job with the time and the amount, but no private data.
        val benApi = InMemoryTeamBackend(ben)
        var shared: TeamJobDto? = null
        waitForServerState {
            shared = runBlocking { benApi.sync(0, emptyList(), emptyList()) }.jobs.firstOrNull { it.title == "Office clean" }
            shared != null
        }
        assertEquals(12_000L, shared!!.amountToCollectMinor)
        assertEquals(540, shared!!.startMinute)
        assertEquals("planned", shared!!.status)

        runBlocking {
            benApi.sync(0, listOf(shared!!.copy(status = "done", updatedAt = System.currentTimeMillis() + 1000)), emptyList())
            app.container.teamRepository.sync().let { app.container.teamJobBridge.afterSync(it.members) }
        }
        val own = runBlocking { app.container.database.workLogDao().getTeamLinkedJobs().single() }
        assertEquals("COMPLETED", own.status)
        waitForText(text(R.string.team_status_done), substring = true)
    }

    /** The worker's day: join, one button, one finish step, then My money. */
    @Test
    fun workerStartsAndFinishesAJobInOneFlow() {
        waitForText(text(R.string.dashboard_title))
        val today = LocalDate.now().toEpochDay()
        runBlocking {
            val joined = InMemoryTeamBackend().createTeam("Bright Clean", "Anna")
            val anna = joined.session.toSession(BuildConfig.FIREBASE_PROJECT_ID, joined.token)
            val request = app.container.teamRepository.joinTeam(anna.inviteCode, "Ben")
            assertTrue(request.pending)
            // The owner accepts the request; the worker phone learns the answer at the next sync.
            InMemoryTeamBackend(anna).acceptMember(request.memberId)
            InMemoryTeamBackend(anna).sync(
                0,
                listOf(
                    TeamJobDto(
                        id = "job-1", title = "Office clean", workDate = today, updatedAt = System.currentTimeMillis(),
                        assignedUids = listOf(request.memberId), startMinute = 540, endMinute = 660, amountToCollectMinor = 12_000,
                    ),
                ),
                emptyList(),
            )
            app.container.teamRepository.sync()
        }
        waitForText("Office clean")
        clickButton(text(R.string.team_job_start))
        waitForText(text(R.string.team_job_finish))
        clickButton(text(R.string.team_job_finish))
        waitForText(text(R.string.team_finish_collect, "£120.00"))
        // Money must be answered: nothing is saved until the worker chooses.
        clickButton(text(R.string.team_finish_save))
        waitForText(text(R.string.team_finish_choose))
        fillField(text(R.string.team_work_hours), "2")
        clickButton(text(R.string.team_payment_method_cash))
        clickButton(text(R.string.team_finish_save))
        waitForText(text(R.string.team_jobs_finished))
        val dao = app.container.database.workLogDao()
        val teamId = runBlocking { app.container.teamRepository.session.filterNotNull().first() }.teamId
        runBlocking {
            assertEquals("done", dao.getTeamJob("job-1", teamId)!!.status)
            assertEquals(listOf(120), dao.getAllTeamEntries(teamId).map { it.minutes })
            assertEquals(listOf(12_000L), dao.getAllTeamPayments(teamId).map { it.amountMinor })
        }
        composeRule.onNodeWithContentDescription(text(R.string.nav_my_money), useUnmergedTree = true).performClick()
        waitForText(text(R.string.team_money_cash))
        waitForText("£120.00")
        waitForText(text(R.string.team_money_hours_value, "2"))
    }
}
