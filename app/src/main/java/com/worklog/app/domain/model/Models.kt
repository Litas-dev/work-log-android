package com.worklog.app.domain.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

enum class JobStatus { SCHEDULED, IN_PROGRESS, COMPLETED, CANCELLED }

enum class WorkedWith { ALONE, WITH_COLLEAGUE, MULTIPLE_COLLEAGUES }

enum class PaymentMethod { BANK_TRANSFER, CASH, CARD, OTHER }

enum class PaymentStatus { UNPAID, PARTIALLY_PAID, FULLY_PAID, OVERPAID }

enum class InvoiceBaseStatus { DRAFT, READY, SENT }

enum class InvoiceDisplayStatus { DRAFT, READY, SENT, PARTIALLY_PAID, PAID, OVERDUE }

enum class AppLanguage(val tag: String) {
    ENGLISH("en"),
    LITHUANIAN("lt"),
    RUSSIAN("ru");

    companion object {
        fun fromTag(tag: String?): AppLanguage = entries.firstOrNull { it.tag == tag } ?: ENGLISH
    }
}

enum class AppTheme(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromKey(key: String?): AppTheme = entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

enum class DateFormatOption(val pattern: String?) {
    SYSTEM(null),
    DMY("dd/MM/yyyy"),
    YMD("yyyy-MM-dd"),
    DOT("dd.MM.yyyy");

    companion object {
        fun fromName(name: String?): DateFormatOption = entries.firstOrNull { it.name == name } ?: SYSTEM
    }
}

/** How often a job repeats. NONE means a one-off job. */
enum class RepeatRule {
    NONE, WEEKLY, BIWEEKLY, MONTHLY;

    /**
     * The first date after [day] (epoch day) for this rule. Monthly dates are counted from
     * [anchorDay], so a job on the 31st comes back on the last day of shorter months and then
     * on the 31st again, without drifting.
     */
    fun nextAfter(day: Long, anchorDay: Long = day): Long = when (this) {
        NONE -> day
        WEEKLY -> day + 7
        BIWEEKLY -> day + 14
        MONTHLY -> {
            val anchor = LocalDate.ofEpochDay(anchorDay)
            val current = LocalDate.ofEpochDay(day)
            var months = java.time.temporal.ChronoUnit.MONTHS.between(anchor, current).coerceAtLeast(0L)
            var candidate = anchor.plusMonths(months)
            while (candidate.toEpochDay() <= day) {
                months += 1
                candidate = anchor.plusMonths(months)
            }
            candidate.toEpochDay()
        }
    }

    companion object {
        fun fromName(name: String?): RepeatRule = entries.firstOrNull { it.name == name } ?: NONE
    }
}

enum class DistanceUnit { MI, KM;
    companion object {
        fun fromName(name: String?): DistanceUnit = entries.firstOrNull { it.name == name } ?: MI
    }
}

enum class PeriodPreset { TODAY, THIS_WEEK, THIS_MONTH, THIS_YEAR, ALL_TIME, CUSTOM }

val SUPPORTED_CURRENCIES: List<String> = listOf("GBP", "NOK", "EUR")

fun String.asJobStatus(): JobStatus = JobStatus.entries.firstOrNull { it.name == this } ?: JobStatus.SCHEDULED
fun String.asWorkedWith(): WorkedWith = WorkedWith.entries.firstOrNull { it.name == this } ?: WorkedWith.ALONE
fun String.asPaymentMethod(): PaymentMethod = PaymentMethod.entries.firstOrNull { it.name == this } ?: PaymentMethod.OTHER
fun String.asInvoiceBaseStatus(): InvoiceBaseStatus =
    InvoiceBaseStatus.entries.firstOrNull { it.name == this } ?: InvoiceBaseStatus.READY

fun PaymentMethod.displayNameKey(): String = when (this) {
    PaymentMethod.BANK_TRANSFER -> "bank_transfer"
    PaymentMethod.CASH -> "cash"
    PaymentMethod.CARD -> "card"
    PaymentMethod.OTHER -> "other"
}

data class PaymentSummary(
    val totalMinor: Long,
    val paidMinor: Long,
    val outstandingMinor: Long,
    val creditMinor: Long,
    val status: PaymentStatus,
)

data class InvoiceFinancials(
    val totalMinor: Long,
    val paidMinor: Long,
    val balanceMinor: Long,
    val creditMinor: Long,
    val paymentStatus: PaymentStatus,
    val displayStatus: InvoiceDisplayStatus,
    val isOverdue: Boolean,
)

data class DateRangeFilter(
    val preset: PeriodPreset,
    val customFrom: Long? = null,
    val customTo: Long? = null,
) {
    fun resolve(today: LocalDate = LocalDate.now()): DateRange = when (preset) {
        PeriodPreset.TODAY -> DateRange(today.toEpochDay(), today.toEpochDay())
        PeriodPreset.THIS_WEEK -> {
            val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val sunday = monday.plusDays(6)
            DateRange(monday.toEpochDay(), sunday.toEpochDay())
        }
        PeriodPreset.THIS_MONTH -> {
            val first = today.withDayOfMonth(1)
            val last = today.with(TemporalAdjusters.lastDayOfMonth())
            DateRange(first.toEpochDay(), last.toEpochDay())
        }
        PeriodPreset.THIS_YEAR -> DateRange(
            LocalDate.of(today.year, 1, 1).toEpochDay(),
            LocalDate.of(today.year, 12, 31).toEpochDay(),
        )
        PeriodPreset.ALL_TIME -> DateRange(0L, MAX_EPOCH_DAY)
        PeriodPreset.CUSTOM -> {
            val defaultFirst = today.withDayOfMonth(1).toEpochDay()
            val last = today.with(TemporalAdjusters.lastDayOfMonth()).toEpochDay()
            val from = customFrom ?: defaultFirst
            val to = customTo ?: last
            if (from <= to) DateRange(from, to) else DateRange(to, from)
        }
    }

    companion object {
        const val MAX_EPOCH_DAY: Long = 3_652_059L // 9999-12-31
    }
}

data class DateRange(val startDay: Long, val endDay: Long) {
    operator fun contains(day: Long): Boolean = day in startDay..endDay

    fun startDate(): LocalDate = LocalDate.ofEpochDay(startDay)
    fun endDate(): LocalDate = LocalDate.ofEpochDay(endDay)

    companion object {
        val ALL_TIME = DateRange(0L, DateRangeFilter.MAX_EPOCH_DAY)

        fun monthOf(date: LocalDate): DateRange {
            val ym = YearMonth.from(date)
            return DateRange(ym.atDay(1).toEpochDay(), ym.atEndOfMonth().toEpochDay())
        }
    }
}

data class YearMonthKey(val year: Int, val month: Int, val key: String)
