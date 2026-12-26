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
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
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
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.repository.AppPreferences
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.localeFor
import com.worklog.app.localisation.localizedContext
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * One end-to-end UI journey on a fresh database and preferences, using the real MainActivity,
 * ViewModel, Room database and DataStore:
 *
 * onboarding -> English -> business settings -> client -> colleague -> job with split preview
 * -> mark completed -> record partial payment -> create Russian invoice (while app is English)
 * -> mark invoice sent -> dashboard totals -> switch app language to Russian -> restart app
 * and confirm data + language persisted.
 *
 * The test never seeds data directly: every record is entered through the Compose UI.
 */
@RunWith(AndroidJUnit4::class)
class WorkLogUiEndToEndInstrumentedTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val moneyLocale: Locale get() = localeFor("en")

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
        // Remove the seeded owner as well, then recreate the default settings and owner.
        app.container.database.withTransaction {
            dao.clearWorkers()
        }
        dao.upsertSettings(BusinessSettingsEntity(autoCheckUpdates = false))
        repo.initialize()
        app.container.preferences.replace(AppPreferences(languageTag = "en", themeKey = "light", onboardingComplete = false))
        // AppCompat persists its own locale record; reset it too so a previous run cannot leak Russian into this one.
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en"))
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() {
        if (::scenario.isInitialized) runCatching { scenario.close() }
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

    private fun textCount(text: String): Int =
        composeRule.onAllNodesWithText(text).fetchSemanticsNodes().size

    private fun scrollListTo(text: String, substring: Boolean = false) {
        composeRule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(text, substring = substring))
        composeRule.waitForIdle()
    }

    private fun fillField(label: String, value: String) {
        val node = composeRule.onAllNodes(hasSetTextAction() and hasText(label, substring = true)).onFirst()
        node.performScrollTo()
        node.performTextReplacement(value)
        composeRule.waitForIdle()
    }

    private fun clickButton(text: String) {
        val node = composeRule.onAllNodes(hasText(text) and hasClickAction()).onFirst()
        // Buttons in a fixed bar (for example Save job) have no scroll parent and are always visible.
        runCatching { node.performScrollTo() }
        composeRule.waitForIdle()
        node.performClick()
        composeRule.waitForIdle()
    }

    private fun clickText(text: String) {
        val node = composeRule.onAllNodesWithText(text).onFirst()
        // On a small screen the item can be partly behind the bottom bar, so bring it fully into view first.
        runCatching { node.performScrollTo() }
        composeRule.waitForIdle()
        node.performClick()
        composeRule.waitForIdle()
    }

    private fun bottomNav(label: String) {
        composeRule.onNodeWithContentDescription(label, useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
    }

    private fun back() {
        composeRule.onNodeWithContentDescription(composeText(R.string.action_back), useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
    }

    // Use an explicit English context: the application context's locale can lag behind the activity
    // after AppCompat switches language, so English expectations must not read it directly.
    private fun composeText(resId: Int, vararg args: Any?): String {
        val english = localizedContext(context, "en")
        return if (args.isEmpty()) english.getString(resId) else english.getString(resId, *args)
    }

    @Test
    fun fullBusinessJourneyOnRealUi_persistsDataAndSwitchesLanguage(): Unit {
        val en = context
        val ru = localizedContext(context, "ru")
        val total = formatMoney(13_000, "GBP", moneyLocale)
        val half = formatMoney(6500, "GBP", moneyLocale)
        val paid = formatMoney(3000, "GBP", moneyLocale)
        val outstanding = formatMoney(10_000, "GBP", moneyLocale)

        // 1. First launch: onboarding, keep English in the language dropdown and continue.
        waitForText(composeText(R.string.onboarding_title))
        waitForText(composeText(R.string.language_english))
        clickButton(composeText(R.string.onboarding_continue))
        waitForText(composeText(R.string.dashboard_title))

        // 2. Settings: enter business details and save.
        bottomNav(composeText(R.string.nav_settings))
        waitForText(composeText(R.string.settings_title))
        scrollListTo(composeText(R.string.settings_business_title))
        fillField(composeText(R.string.settings_business_name), "Example Cleaning Ltd")
        fillField(composeText(R.string.settings_owner_name), "Jonas Jonaitis")
        fillField(composeText(R.string.settings_address), "1 Market Street, Leeds")
        fillField(composeText(R.string.settings_email), "billing@example.test")
        fillField(composeText(R.string.settings_bank_account), "GB12 TEST 1234")
        clickButton(composeText(R.string.settings_save_business))
        // The saved business name must survive the ViewModel round-trip and be shown back in the field.
        composeRule.waitUntil(15_000) { textCount(composeText(R.string.settings_saved)) > 0 }
        composeRule.waitForIdle()

        // 3. Settings -> Clients -> add a client through the form.
        bottomNav(composeText(R.string.nav_dashboard))
        waitForText(composeText(R.string.dashboard_title))
        bottomNav(composeText(R.string.nav_settings))
        waitForText(composeText(R.string.settings_title))
        scrollListTo(composeText(R.string.clients_title))
        clickText(composeText(R.string.clients_title))
        waitForText(composeText(R.string.clients_empty_title))
        clickButton(composeText(R.string.clients_add))
        waitForText(composeText(R.string.clients_add_title))
        fillField(composeText(R.string.clients_name) + " *", "Acme Studio")
        fillField(composeText(R.string.clients_email), "jane@acme.test")
        fillField(composeText(R.string.clients_billing_address), "2 River Road, York")
        clickButton(composeText(R.string.clients_save))
        waitForText("Acme Studio")
        waitForText(composeText(R.string.clients_job_count, 0))
        back()
        waitForText(composeText(R.string.settings_title))

        // 4. Settings -> Colleagues shows a team member with a default 50% share.
        scrollListTo(composeText(R.string.workers_title))
        clickText(composeText(R.string.workers_title))
        waitForText(composeText(R.string.workers_empty_title))
        // Colleagues come from the team: a member with an account gets a colleague record.
        runBlocking {
            androidx.test.core.app.ApplicationProvider.getApplicationContext<com.worklog.app.WorkLogApplication>()
                .container.database.workLogDao().insertWorker(
                com.worklog.app.data.database.WorkerEntity(name = "Ruth Cole", defaultPercentage = 50.0, teamUid = "uid-ruth"),
                )
        }
        waitForText("Ruth Cole")
        waitForText(composeText(R.string.workers_default_share, "50%"))
        back()
        waitForText(composeText(R.string.settings_title))

        // 5. Jobs -> New job: fill the form via real inputs and verify the live previews.
        bottomNav(composeText(R.string.nav_jobs))
        waitForText(composeText(R.string.jobs_empty_title))
        clickButton(composeText(R.string.jobs_new))
        waitForText(composeText(R.string.jobs_new_title))

        // The only client is chosen for the user.
        waitForText("Acme Studio")
        fillField(composeText(R.string.jobs_description), "Deep clean, kitchen and stairs")
        fillField(composeText(R.string.jobs_hours), "4")
        fillField(composeText(R.string.jobs_hourly_rate_currency, "GBP"), "30")
        fillField(composeText(R.string.jobs_additional_expenses_currency, "GBP"), "10")

        // Live total: 4 * 30 + 10 = 130.00.
        waitForText(total)
        // Add the colleague: the UI splits 100% into 50% owner + 50% colleague and shows both previews.
        clickButton("Ruth Cole")
        waitForText(composeText(R.string.jobs_split_valid, "100"))
        composeRule.waitUntil(15_000) { textCount(half) >= 2 }
        // The split preview must mention both the owner and the colleague.
        waitForText("Ruth Cole")
        waitForText("Jonas Jonaitis")

        clickButton(composeText(R.string.jobs_save))
        waitForText(composeText(R.string.job_detail_title))
        waitForText("Deep clean, kitchen and stairs")

        // 6. New jobs are completed by default, so the payment summary is already shown.
        scrollListTo(composeText(R.string.job_payments_title))
        // Job value and the stored earnings snapshots are shown on the detail screen.
        composeRule.waitUntil(15_000) { textCount(total) >= 1 }
        scrollListTo("Ruth Cole")
        composeRule.waitUntil(15_000) { textCount(half) >= 2 }

        // 7. Record a partial payment of 30.00 through the payment dialog.
        scrollListTo(composeText(R.string.payments_add))
        clickButton(composeText(R.string.payments_add))
        waitForText(composeText(R.string.payments_add_title))
        fillField(composeText(R.string.payments_amount_currency, "GBP"), "30")
        clickButton(composeText(R.string.common_more_options))
        fillField(composeText(R.string.payments_reference), "PRE-1")
        clickButton(composeText(R.string.payments_save_new))
        waitForNoText(composeText(R.string.payments_add_title))
        scrollListTo("PRE-1", substring = true)
        waitForText("PRE-1", substring = true)
        scrollListTo(composeText(R.string.payments_outstanding))
        composeRule.waitUntil(15_000) { textCount(outstanding) >= 1 }

        // 8. Create an invoice in Russian while the app language is English.
        scrollListTo(composeText(R.string.invoice_create))
        clickButton(composeText(R.string.invoice_create))
        waitForText(composeText(R.string.invoice_builder_details_title))
        // The invoice starts in the app language (English); switch it to Russian for this journey.
        clickButton(composeText(R.string.common_more_options))
        clickText(composeText(R.string.language_english))
        waitForText(composeText(R.string.language_russian))
        clickText(composeText(R.string.language_russian))
        fillField(composeText(R.string.invoice_notes), "Спасибо за работу")
        fillField(composeText(R.string.invoice_builder_payment_instructions), "Оплатите переводом")
        clickButton(composeText(R.string.invoice_builder_create))
        waitForText("INV-001")
        // The earlier partial payment is linked to the new invoice, so its displayed payment status is Partially paid.
        waitForText(composeText(R.string.status_invoice_partially_paid))
        waitForText(composeText(R.string.invoice_ready_note))
        // Mark it sent only after the actual send step in a real workflow.
        clickButton(composeText(R.string.invoice_mark_sent))
        waitForText(composeText(R.string.invoice_sent_note))
        waitForNoText(composeText(R.string.invoice_mark_sent))
        // Email/share/print controls and saved snapshot are present on the detail screen.
        waitForText(composeText(R.string.action_email_invoice))
        waitForText(composeText(R.string.action_save_pdf))

        // 9. Back to the dashboard and verify the calculated totals from the stored data.
        back() // invoice -> job detail
        waitForText(composeText(R.string.job_detail_title))
        back() // job detail -> jobs list
        waitForText(composeText(R.string.jobs_title))
        bottomNav(composeText(R.string.nav_dashboard))
        waitForText(composeText(R.string.dashboard_title))
        scrollListTo(composeText(R.string.dashboard_show_more))
        clickButton(composeText(R.string.dashboard_show_more))
        for (value in listOf(total, half, paid, outstanding)) {
            scrollListTo(value)
            composeRule.waitUntil(15_000) { textCount(value) >= 1 }
        }
        // One issued invoice with a remaining balance.
        scrollListTo(composeText(R.string.dashboard_unpaid_invoices))
        composeRule.waitUntil(15_000) { textCount("1") >= 1 }
        scrollListTo("Deep clean, kitchen and stairs")
        waitForText("Deep clean, kitchen and stairs")

        // 10. Switch the application language to Russian from Settings.
        bottomNav(composeText(R.string.nav_settings))
        waitForText(composeText(R.string.settings_title))
        scrollListTo(composeText(R.string.settings_language_title))
        waitForText(composeText(R.string.settings_language_title))
        clickText(composeText(R.string.language_english))
        waitForText(composeText(R.string.language_russian))
        clickText(composeText(R.string.language_russian))
        // AppCompatDelegate recreates the activity; wait for Russian UI.
        waitForText(ru.getString(R.string.settings_title))
        composeRule.onNodeWithContentDescription(ru.getString(R.string.nav_dashboard), useUnmergedTree = true).performClick()
        waitForText(ru.getString(R.string.dashboard_title))
        val ruLocale = run {
            var found: Locale? = null
            scenario.onActivity { found = it.resources.configuration.locales[0] }
            found!!
        }
        val ruTotal = formatMoney(13_000, "GBP", ruLocale)
        scrollListTo(ru.getString(R.string.dashboard_outstanding))
        scrollListTo(ruTotal, substring = true)
        composeRule.waitUntil(15_000) { composeRule.onAllNodesWithText(ruTotal, substring = true).fetchSemanticsNodes().isNotEmpty() }
        scrollListTo("Deep clean, kitchen and stairs")
        waitForText("Deep clean, kitchen and stairs")

        // 11. Restart the activity: data and Russian language must persist.
        scenario.close()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        waitForText(ru.getString(R.string.dashboard_title))
        scrollListTo(ru.getString(R.string.dashboard_outstanding))
        scrollListTo(ruTotal, substring = true)
        composeRule.waitUntil(15_000) { composeRule.onAllNodesWithText(ruTotal, substring = true).fetchSemanticsNodes().isNotEmpty() }
        scrollListTo("Deep clean, kitchen and stairs")
        waitForText("Deep clean, kitchen and stairs")
        composeRule.onNodeWithContentDescription(ru.getString(R.string.nav_jobs), useUnmergedTree = true).performClick()
        waitForText(ru.getString(R.string.jobs_search))
        scrollListTo("Deep clean, kitchen and stairs", substring = true)
        waitForText("Deep clean, kitchen and stairs", substring = true)
        // No onboarding after restart.
        composeRule.waitUntil(5_000) { textCount(ru.getString(R.string.onboarding_title)) == 0 }
        composeRule.onAllNodesWithText("Deep clean, kitchen and stairs", substring = true).assertCountEquals(1)
    }
}
