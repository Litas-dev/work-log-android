package com.worklog.app.test

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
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
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.room.withTransaction
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.worklog.app.MainActivity
import com.worklog.app.R
import com.worklog.app.WorkLogApplication
import com.worklog.app.data.database.BusinessSettingsEntity
import com.worklog.app.data.repository.AppPreferences
import com.worklog.app.data.repository.DemoDataDefaults
import com.worklog.app.localisation.localizedContext
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies two user-visible flows on the real MainActivity and database:
 *  - bottom navigation always opens the selected tab (Dashboard never reopens Settings);
 *  - Settings can load demo data and remove it again, leaving the app empty.
 */
@RunWith(AndroidJUnit4::class)
class DemoDataAndNavigationInstrumentedTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        val app = context as WorkLogApplication
        val repo = app.container.repository
        repo.initialize()
        val dao = app.container.database.workLogDao()
        app.container.database.withTransaction {
            dao.clearInvoiceItems()
            dao.clearPayments()
            dao.clearInvoices()
            dao.clearJobWorkers()
            dao.clearJobs()
            dao.clearWorkers()
            dao.clearClients()
        }
        dao.upsertSettings(BusinessSettingsEntity(autoCheckUpdates = false))
        repo.initialize()
        app.container.preferences.replace(
            AppPreferences(languageTag = "en", themeKey = "light", onboardingComplete = true),
        )
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en"))
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() {
        if (::scenario.isInitialized) runCatching { scenario.close() }
    }

    private fun composeText(resId: Int, vararg args: Any?): String {
        val english = localizedContext(context, "en")
        return if (args.isEmpty()) english.getString(resId) else english.getString(resId, *args)
    }

    private fun waitForText(text: String, timeoutMillis: Long = 15_000, substring: Boolean = false) {
        try {
            composeRule.waitUntil(timeoutMillis = timeoutMillis) {
                composeRule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (e: Throwable) {
            val tree = runCatching { composeRule.onRoot(useUnmergedTree = true).printToString() }.getOrElse { "unavailable: $it" }
            throw AssertionError("Text not found: '$text'. UI tree:\n${tree.take(4000)}", e)
        }
        composeRule.waitForIdle()
    }

    private fun waitForNoText(text: String, timeoutMillis: Long = 15_000) {
        composeRule.waitUntil(timeoutMillis = timeoutMillis) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
        }
        composeRule.waitForIdle()
    }

    private fun scrollListTo(text: String, substring: Boolean = false) {
        composeRule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(text, substring = substring))
        composeRule.waitForIdle()
    }

    private fun clickButton(text: String) {
        val node = composeRule.onAllNodes(hasText(text) and hasClickAction()).onFirst()
        node.performScrollTo()
        composeRule.waitForIdle()
        node.performClick()
        composeRule.waitForIdle()
    }

    private fun bottomNav(label: String) {
        composeRule.onNodeWithContentDescription(label, useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun bottomTabsOpenCorrectScreen_andDemoDataCanBeLoadedAndRemoved() {
        val dashboardTitle = composeText(R.string.dashboard_title)
        val settingsTitle = composeText(R.string.settings_title)

        // Bottom navigation must open the selected tab every time, including after several switches.
        waitForText(dashboardTitle)
        bottomNav(composeText(R.string.nav_settings))
        waitForText(settingsTitle)
        bottomNav(composeText(R.string.nav_dashboard))
        waitForText(dashboardTitle)
        waitForNoText(composeText(R.string.settings_demo_title))
        bottomNav(composeText(R.string.nav_jobs))
        waitForText(composeText(R.string.jobs_search))
        bottomNav(composeText(R.string.nav_settings))
        waitForText(settingsTitle)
        bottomNav(composeText(R.string.nav_dashboard))
        waitForText(dashboardTitle)
        waitForNoText(composeText(R.string.settings_demo_title))

        // Load demo data from Settings.
        bottomNav(composeText(R.string.nav_settings))
        waitForText(settingsTitle)
        scrollListTo(composeText(R.string.settings_demo_title))
        scrollListTo(composeText(R.string.settings_demo_load))
        waitForText(composeText(R.string.settings_demo_status_none))
        clickButton(composeText(R.string.settings_demo_load))
        waitForText(composeText(R.string.settings_demo_loaded))
        scrollListTo(composeText(R.string.settings_demo_status_loaded))
        waitForText(composeText(R.string.settings_demo_status_loaded))

        // Demo records are visible on the Dashboard and Jobs screens.
        bottomNav(composeText(R.string.nav_dashboard))
        waitForText(dashboardTitle)
        scrollListTo(DemoDataDefaults.JOB_CLEAN, substring = true)
        waitForText(DemoDataDefaults.JOB_CLEAN, substring = true)
        bottomNav(composeText(R.string.nav_jobs))
        waitForText(composeText(R.string.jobs_search))
        // Wait until the jobs list has loaded its records before scrolling through it.
        // Job cards show the description together with the date, so match by substring.
        waitForText(DemoDataDefaults.JOB_SCHEDULED, substring = true)
        scrollListTo(DemoDataDefaults.JOB_WINDOWS, substring = true)
        waitForText(DemoDataDefaults.JOB_WINDOWS, substring = true)

        // Remove demo data from Settings: confirm, then all demo records disappear.
        bottomNav(composeText(R.string.nav_settings))
        waitForText(settingsTitle)
        scrollListTo(composeText(R.string.settings_demo_remove))
        clickButton(composeText(R.string.settings_demo_remove))
        waitForText(composeText(R.string.settings_demo_remove_confirm_title))
        composeRule.onAllNodes(
            hasText(composeText(R.string.settings_demo_remove_confirm_button)) and hasClickAction(),
        ).onLast().performClick()
        composeRule.waitForIdle()
        waitForText(composeText(R.string.settings_demo_removed))
        scrollListTo(composeText(R.string.settings_demo_status_none))
        waitForText(composeText(R.string.settings_demo_status_none))

        bottomNav(composeText(R.string.nav_dashboard))
        waitForText(dashboardTitle)
        composeRule.waitUntil(15_000) {
            composeRule.onAllNodesWithText("Demo –", substring = true).fetchSemanticsNodes().isEmpty()
        }
        scrollListTo(composeText(R.string.jobs_empty_title))
        waitForText(composeText(R.string.jobs_empty_title))
        composeRule.onAllNodesWithText("Demo –", substring = true).assertCountEquals(0)

        bottomNav(composeText(R.string.nav_jobs))
        waitForText(composeText(R.string.jobs_empty_title))
        composeRule.onAllNodesWithText("Demo –", substring = true).assertCountEquals(0)
    }
}
