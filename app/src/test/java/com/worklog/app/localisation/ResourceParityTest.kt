package com.worklog.app.localisation

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.worklog.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * Guards the two-language promise for every string key in R.string (main UI, PDF and backup
 * resources). A missing translation or a changed placeholder count fails the build.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResourceParityTest {

    private val placeholderRegex = Regex("%(?:\\d+\\$)?[sd%]")

    private fun localizedContext(tag: String): Context {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val config = Configuration(base.resources.configuration)
        val locale = Locale.forLanguageTag(tag)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    @Test
    fun everyStringResource_existsInEnglishAndLithuanianWithMatchingPlaceholders() {
        val en = localizedContext("en")
        val lt = localizedContext("lt")
        val fields = R.string::class.java.declaredFields
            .filter { it.type == Int::class.javaPrimitiveType }
        assertTrue("Expected a large string catalogue", fields.size > 550)

        val failures = mutableListOf<String>()
        for (field in fields) {
            val resId = field.getInt(null)
            val name = field.name
            val enText = runCatching { en.getString(resId) }.getOrNull()
            val ltText = runCatching { lt.getString(resId) }.getOrNull()
            if (enText.isNullOrBlank()) failures += "$name: missing English text"
            if (ltText.isNullOrBlank()) failures += "$name: missing Lithuanian text"
            if (enText != null && ltText != null) {
                val enPlaceholders = placeholderRegex.findAll(enText).map { it.value }.sorted().toList()
                val ltPlaceholders = placeholderRegex.findAll(ltText).map { it.value }.sorted().toList()
                if (enPlaceholders != ltPlaceholders) {
                    failures += "$name: placeholders en=$enPlaceholders lt=$ltPlaceholders"
                }
            }
        }
        assertEquals("Resource parity failures:\n" + failures.joinToString("\n"), 0, failures.size)
    }

    @Test
    fun keyUserFacingStrings_areActuallyLocalizedToLithuanian() {
        val en = localizedContext("en")
        val lt = localizedContext("lt")
        val mustDiffer = listOf(
            R.string.nav_dashboard, R.string.nav_jobs, R.string.nav_payments, R.string.nav_invoices,
            R.string.nav_settings, R.string.dashboard_title, R.string.jobs_title, R.string.clients_title,
            R.string.workers_title, R.string.payments_title, R.string.invoices_title, R.string.earnings_title,
            R.string.settings_title, R.string.backup_title, R.string.update_title, R.string.error_name_required,
            R.string.status_job_completed, R.string.payment_method_bank_transfer, R.string.onboarding_title,
        )
        for (resId in mustDiffer) {
            val enText = en.getString(resId)
            val ltText = lt.getString(resId)
            assertFalse("Expected different translations for ${en.resources.getResourceEntryName(resId)}", enText == ltText)
        }
        // Lithuanian diacritics must round-trip intact.
        assertTrue(lt.getString(R.string.onboarding_title).contains("ą"))
        assertTrue(lt.getString(R.string.onboarding_lithuanian_desc).contains("ų"))
        assertTrue(lt.getString(R.string.workers_contact).contains("ė"))
        assertTrue(lt.getString(R.string.error_backup_validation_failed).contains("ų"))
        assertTrue(lt.getString(R.string.settings_business_title).contains("Į"))
    }

    @Test
    fun formattingHelpers_areLocaleAwareAndPreserveCurrency() {
        val en = Locale.forLanguageTag("en-GB")
        val lt = Locale.forLanguageTag("lt-LT")
        val gbp = formatMoney(123_456L, "GBP", en)
        val eurLt = formatMoney(123_456L, "EUR", lt)
        val nok = formatMoney(5_000L, "NOK", en)
        assertTrue(gbp.contains("£"))
        assertTrue(eurLt.contains("€"))
        assertTrue(nok.contains("kr") || nok.contains("NOK"))
        assertFalse(gbp == formatMoney(123_456L, "EUR", en))
        // Numbers and dates are localised.
        assertFalse(formatNumber(1234.5, lt).contains(".5"))
        val dateEn = formatDate(20_806L, com.worklog.app.domain.model.DateFormatOption.SYSTEM, en)
        val dateLt = formatDate(20_806L, com.worklog.app.domain.model.DateFormatOption.SYSTEM, lt)
        assertTrue(dateEn.isNotBlank() && dateLt.isNotBlank())
        assertFalse(dateEn == dateLt)
        assertEquals("2026-12-19", formatDate(20_806L, com.worklog.app.domain.model.DateFormatOption.YMD, en))
        // Parsing user input accepts both decimal comma and dot.
        assertEquals(1250L, parseMoneyToMinor("12,50"))
        assertEquals(1250L, parseMoneyToMinor("12.50"))
        assertEquals(java.math.BigDecimal("12.50"), parseDecimalInput("12,50"))
        assertFalse(parseMoneyToMinor("12.345") == 1234L)
        assertEquals(null, parseMoneyToMinor("-1"))
    }
}
