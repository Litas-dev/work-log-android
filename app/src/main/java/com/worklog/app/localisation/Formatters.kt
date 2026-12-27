package com.worklog.app.localisation

import com.worklog.app.domain.model.DateFormatOption
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DateFormat
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Currency
import java.util.Date
import java.util.Locale

/** Invoices, invoice emails and invoice previews are always in English, whatever the app language. */
const val INVOICE_LANGUAGE_TAG = "en"

/** Supported app languages: English, Lithuanian and Russian. Anything else falls back to English. */
fun normalizeLanguageTag(languageTag: String?): String = when (languageTag?.lowercase()) {
    "lt" -> "lt"
    "ru" -> "ru"
    else -> "en"
}

fun localeFor(languageTag: String): Locale = Locale.forLanguageTag(normalizeLanguageTag(languageTag))

/** Locale used for all invoice text, dates and numbers: always English. */
fun invoiceLocale(): Locale = localeFor(INVOICE_LANGUAGE_TAG)

fun formatMoney(minorUnits: Long, currencyCode: String, locale: Locale): String {
    val format = NumberFormat.getCurrencyInstance(locale)
    runCatching { format.currency = Currency.getInstance(currencyCode) }
    format.minimumFractionDigits = 2
    format.maximumFractionDigits = 2
    return format.format(BigDecimal.valueOf(minorUnits, 2))
}

fun formatNumber(value: Double, locale: Locale, maxFractionDigits: Int = 2): String {
    val format = NumberFormat.getNumberInstance(locale)
    format.minimumFractionDigits = 0
    format.maximumFractionDigits = maxFractionDigits
    return format.format(value)
}

fun formatPercent(percentage: Double, locale: Locale): String {
    val format = NumberFormat.getPercentInstance(locale)
    format.minimumFractionDigits = 0
    format.maximumFractionDigits = 2
    return format.format(percentage / 100.0)
}

fun formatDate(epochDay: Long, option: DateFormatOption, locale: Locale): String {
    val date = LocalDate.ofEpochDay(epochDay)
    val formatter = option.pattern?.let { DateTimeFormatter.ofPattern(it, locale) }
        ?: DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    return formatter.format(date)
}

fun formatDateForLanguage(epochDay: Long, languageTag: String): String =
    formatDate(epochDay, DateFormatOption.SYSTEM, localeFor(languageTag))

fun formatShortMonth(year: Int, month: Int, locale: Locale, pattern: String = "LLLL yyyy"): String =
    DateTimeFormatter.ofPattern(pattern, locale).format(java.time.YearMonth.of(year, month).atDay(1))

fun formatDateTime(epochMillis: Long, locale: Locale): String {
    val formatter = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale)
    return formatter.format(Date(epochMillis))
}

// ---- Input parsing and editing helpers ----

private val plainNumberRegex = Regex("^\\d+([.,]\\d+)?$")

/** Accepts both "30.50" and "30,50" on every keyboard layout used in the app. */
fun parseDecimalInput(raw: String): BigDecimal? {
    val cleaned = raw.trim().replace("\u00A0", "").replace(" ", "")
    if (cleaned.isEmpty() || !plainNumberRegex.matches(cleaned)) return null
    return runCatching { BigDecimal(cleaned.replace(',', '.')) }.getOrNull()
}

fun parseMoneyToMinor(raw: String): Long? {
    val value = parseDecimalInput(raw) ?: return null
    if (value < BigDecimal.ZERO) return null
    val scaled = runCatching { value.setScale(2, RoundingMode.UNNECESSARY) }.getOrNull() ?: return null
    return runCatching { scaled.movePointRight(2).longValueExact() }.getOrNull()
}

fun parseHours(raw: String): BigDecimal? {
    val value = parseDecimalInput(raw) ?: return null
    if (value <= BigDecimal.ZERO) return null
    if (value.stripTrailingZeros().scale() > 4) return null
    return value
}

fun parsePercentage(raw: String): BigDecimal? {
    val value = parseDecimalInput(raw) ?: return null
    if (value < BigDecimal.ZERO || value > BigDecimal("100")) return null
    if (value.stripTrailingZeros().scale() > 4) return null
    return value
}

fun moneyToInput(minorUnits: Long): String =
    BigDecimal.valueOf(minorUnits, 2).stripTrailingZeros().toPlainString()

fun decimalToInput(value: Double): String {
    val decimal = BigDecimal.valueOf(value).stripTrailingZeros()
    return if (decimal.scale() < 0) decimal.setScale(0).toPlainString() else decimal.toPlainString()
}

fun decimalToInput(value: BigDecimal?): String = value?.stripTrailingZeros()?.toPlainString() ?: ""

// DatePicker works in UTC milliseconds; stored dates are LocalDate epoch days.
fun epochDayToPickerMillis(epochDay: Long): Long =
    LocalDate.ofEpochDay(epochDay).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

fun pickerMillisToEpochDay(utcMillis: Long): Long =
    Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()

fun todayEpochDay(): Long = LocalDate.now().toEpochDay()

fun todayLocalDate(): LocalDate = LocalDate.now(ZoneId.systemDefault())

// ---- Currency and language display helpers (codes are language-neutral) ----

fun currencySymbol(currencyCode: String, locale: Locale): String =
    runCatching { Currency.getInstance(currencyCode).getSymbol(locale) }.getOrDefault(currencyCode)

fun currencyLabel(currencyCode: String, locale: Locale): String =
    "$currencyCode (${currencySymbol(currencyCode, locale)})"
