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
 * Guards the three-language promise for every string key in R.string (main UI, PDF and backup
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
    fun everyStringResource_existsInEnglishLithuanianAndRussianWithMatchingPlaceholders() {
        val en = localizedContext("en")
        val lt = localizedContext("lt")
        val ru = localizedContext("ru")
        val fields = R.string::class.java.declaredFields
            .filter { it.type == Int::class.javaPrimitiveType }
        assertTrue("Expected a large string catalogue", fields.size > 550)

        val failures = mutableListOf<String>()
        for (field in fields) {
            val resId = field.getInt(null)
            val name = field.name
            val enText = runCatching { en.getString(resId) }.getOrNull()
            val ltText = runCatching { lt.getString(resId) }.getOrNull()
            val ruText = runCatching { ru.getString(resId) }.getOrNull()
            if (enText.isNullOrBlank()) failures += "$name: missing English text"
            if (ltText.isNullOrBlank()) failures += "$name: missing Lithuanian text"
            if (ruText.isNullOrBlank()) failures += "$name: missing Russian text"
            if (enText != null && ltText != null && ruText != null) {
                val enPlaceholders = placeholderRegex.findAll(enText).map { it.value }.sorted().toList()
                val ltPlaceholders = placeholderRegex.findAll(ltText).map { it.value }.sorted().toList()
                val ruPlaceholders = placeholderRegex.findAll(ruText).map { it.value }.sorted().toList()
                if (enPlaceholders != ltPlaceholders) {
                    failures += "$name: placeholders en=$enPlaceholders lt=$ltPlaceholders"
                }
                if (enPlaceholders != ruPlaceholders) {
                    failures += "$name: placeholders en=$enPlaceholders ru=$ruPlaceholders"
                }
            }
        }
        assertEquals("Resource parity failures:\n" + failures.joinToString("\n"), 0, failures.size)
    }

    @Test
    fun keyUserFacingStrings_areActuallyLocalizedToLithuanianAndRussian() {
        val en = localizedContext("en")
        val lt = localizedContext("lt")
        val ru = localizedContext("ru")
        val mustDiffer = listOf(
            R.string.nav_dashboard, R.string.nav_jobs, R.string.nav_payments, R.string.nav_invoices,
            R.string.nav_settings, R.string.dashboard_title, R.string.jobs_title, R.string.clients_title,
            R.string.workers_title, R.string.payments_title, R.string.invoices_title, R.string.earnings_title,
            R.string.settings_title, R.string.backup_title, R.string.update_title, R.string.error_name_required,
            R.string.status_job_completed, R.string.payment_method_bank_transfer, R.string.onboarding_title,
        )
        for (resId in mustDiffer) {
            val enText = en.getString(resId)
            val name = en.resources.getResourceEntryName(resId)
            assertFalse("Expected different Lithuanian translation for $name", enText == lt.getString(resId))
            assertFalse("Expected different Russian translation for $name", enText == ru.getString(resId))
            assertFalse("Expected Lithuanian and Russian translations to differ for $name", lt.getString(resId) == ru.getString(resId))
        }
        // Lithuanian diacritics must round-trip intact.
        assertTrue(lt.getString(R.string.onboarding_title).contains("ą"))
        assertTrue(lt.getString(R.string.onboarding_lithuanian_desc).contains("ų"))
        assertTrue(lt.getString(R.string.workers_contact).contains("ė"))
        assertTrue(lt.getString(R.string.error_backup_validation_failed).contains("ų"))
        assertTrue(lt.getString(R.string.settings_business_title).contains("Į"))
        // Russian Cyrillic text must round-trip intact.
        assertTrue(ru.getString(R.string.onboarding_title).contains("ы"))
        assertTrue(ru.getString(R.string.onboarding_russian_desc).contains("Продолжить"))
        assertTrue(ru.getString(R.string.workers_contact).contains("я"))
        assertTrue(ru.getString(R.string.error_backup_validation_failed).contains("Резервная"))
        assertTrue(ru.getString(R.string.settings_business_title).contains("ы"))
    }

    @Test
    fun formattingHelpers_areLocaleAwareAndPreserveCurrency() {
        val en = Locale.forLanguageTag("en-GB")
        val lt = Locale.forLanguageTag("lt-LT")
        val ru = Locale.forLanguageTag("ru-RU")
        val gbp = formatMoney(123_456L, "GBP", en)
        val eurLt = formatMoney(123_456L, "EUR", lt)
        val eurRu = formatMoney(123_456L, "EUR", ru)
        val nok = formatMoney(5_000L, "NOK", en)
        assertTrue(gbp.contains("£"))
        assertTrue(eurLt.contains("€"))
        assertTrue(eurRu.contains("€"))
        assertTrue(nok.contains("kr") || nok.contains("NOK"))
        assertFalse(gbp == formatMoney(123_456L, "EUR", en))
        // Numbers and dates are localised.
        assertFalse(formatNumber(1234.5, lt).contains(".5"))
        assertFalse(formatNumber(1234.5, ru).contains(".5"))
        val dateEn = formatDate(20_806L, com.worklog.app.domain.model.DateFormatOption.SYSTEM, en)
        val dateLt = formatDate(20_806L, com.worklog.app.domain.model.DateFormatOption.SYSTEM, lt)
        val dateRu = formatDate(20_806L, com.worklog.app.domain.model.DateFormatOption.SYSTEM, ru)
        assertTrue(dateEn.isNotBlank() && dateLt.isNotBlank() && dateRu.isNotBlank())
        assertFalse(dateEn == dateLt)
        assertFalse(dateEn == dateRu)
        assertEquals("2026-12-19", formatDate(20_806L, com.worklog.app.domain.model.DateFormatOption.YMD, en))
        // All three languages are kept; unknown tags fall back to English.
        assertEquals("en", normalizeLanguageTag("en"))
        assertEquals("lt", normalizeLanguageTag("lt"))
        assertEquals("ru", normalizeLanguageTag("ru"))
        assertEquals("en", normalizeLanguageTag("de"))
        // Parsing user input accepts both decimal comma and dot.
        assertEquals(1250L, parseMoneyToMinor("12,50"))
        assertEquals(1250L, parseMoneyToMinor("12.50"))
        assertEquals(java.math.BigDecimal("12.50"), parseDecimalInput("12,50"))
        assertFalse(parseMoneyToMinor("12.345") == 1234L)
        assertEquals(null, parseMoneyToMinor("-1"))
    }
}
