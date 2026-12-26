package com.worklog.app.domain.calculator

import com.worklog.app.domain.model.InvoiceBaseStatus
import com.worklog.app.domain.model.InvoiceDisplayStatus
import com.worklog.app.domain.model.InvoiceFinancials
import com.worklog.app.domain.model.PaymentStatus
import com.worklog.app.domain.model.PaymentSummary
import java.math.BigDecimal
import java.math.RoundingMode

enum class PercentageError { NONE, EMPTY, NEGATIVE, EXCEEDS_100, NOT_100 }

/**
 * All money is handled in integer minor units (pence, cents, ore). Percentages and hours use
 * BigDecimal. No binary floating point is used for financial results.
 */
object FinancialCalculator {
    private val HUNDRED: BigDecimal = BigDecimal("100")
    private val TOLERANCE: BigDecimal = BigDecimal("0.0001")

    fun calculateJobTotalMinor(hours: BigDecimal, hourlyRateMinor: Long, additionalExpensesMinor: Long): Long {
        require(hours >= BigDecimal.ZERO) { "hours must not be negative" }
        require(hourlyRateMinor >= 0) { "rate must not be negative" }
        require(additionalExpensesMinor >= 0) { "expenses must not be negative" }
        return hours.multiply(BigDecimal.valueOf(hourlyRateMinor))
            .add(BigDecimal.valueOf(additionalExpensesMinor))
            .setScale(0, RoundingMode.HALF_UP)
            .longValueExact()
    }

    /** VAT on a net amount, rounded half up to whole minor units. A rate of 0 gives 0. */
    fun vatMinor(netMinor: Long, ratePercent: Double): Long {
        require(netMinor >= 0) { "net must not be negative" }
        require(ratePercent.isFinite() && ratePercent >= 0.0 && ratePercent <= 100.0) { "invalid VAT rate" }
        if (ratePercent == 0.0) return 0L
        return BigDecimal.valueOf(netMinor)
            .multiply(BigDecimal.valueOf(ratePercent))
            .divide(HUNDRED, 0, RoundingMode.HALF_UP)
            .longValueExact()
    }

    /** Tax allowance for a distance at a rate per mile or kilometre, rounded half up. */
    fun mileageAllowanceMinor(distance: Double, rateMinor: Long): Long {
        if (!distance.isFinite() || distance <= 0.0 || rateMinor <= 0) return 0L
        return BigDecimal.valueOf(distance)
            .multiply(BigDecimal.valueOf(rateMinor))
            .setScale(0, RoundingMode.HALF_UP)
            .longValueExact()
    }

    /** Returns the part of the job total that is split between workers. */
    fun splitBaseMinor(totalMinor: Long, additionalExpensesMinor: Long, includeExpensesInSplit: Boolean): Long {
        if (includeExpensesInSplit) return totalMinor
        return (totalMinor - additionalExpensesMinor).coerceAtLeast(0L)
    }

    fun validatePercentages(percentages: List<BigDecimal>): PercentageError {
        if (percentages.isEmpty()) return PercentageError.EMPTY
        if (percentages.any { it < BigDecimal.ZERO }) return PercentageError.NEGATIVE
        if (percentages.any { it > HUNDRED }) return PercentageError.EXCEEDS_100
        val sum = percentages.fold(BigDecimal.ZERO, BigDecimal::add)
        return if ((sum - HUNDRED).abs() <= TOLERANCE) PercentageError.NONE else PercentageError.NOT_100
    }

    /**
     * Splits [totalMinor] by percentages that sum to 100. Each worker first receives the floor
     * of their exact share. Remaining minor units go, one each, to the largest fractional
     * remainders (stable by list order). The result always sums exactly to totalMinor.
     */
    fun allocateEarnings(totalMinor: Long, percentages: List<BigDecimal>): List<Long> {
        require(totalMinor >= 0) { "total must not be negative" }
        require(validatePercentages(percentages) == PercentageError.NONE) {
            "percentages must be non-negative and sum to 100"
        }
        val exactShares = percentages.map { pct ->
            BigDecimal.valueOf(totalMinor).multiply(pct).divide(HUNDRED, 12, RoundingMode.DOWN)
        }
        val floors = exactShares.map { it.setScale(0, RoundingMode.FLOOR).longValueExact() }.toMutableList()
        var remaining = totalMinor - floors.sum()
        if (remaining > 0) {
            val order = exactShares.indices.sortedWith(
                compareByDescending<Int> { exactShares[it].subtract(BigDecimal(floors[it])) }.thenBy { it },
            )
            var cursor = 0
            while (remaining > 0) {
                val index = order[cursor % order.size]
                floors[index] = floors[index] + 1
                remaining -= 1
                cursor += 1
            }
        }
        return floors
    }

    /** Preview helper for a single row. The saved values use [allocateEarnings] for exact totals. */
    fun singleShareMinor(baseMinor: Long, percentage: BigDecimal): Long =
        if (baseMinor <= 0 || percentage <= BigDecimal.ZERO) 0L
        else BigDecimal.valueOf(baseMinor).multiply(percentage).divide(HUNDRED, 0, RoundingMode.HALF_UP).longValueExact()

    fun paymentSummary(totalMinor: Long, paidMinor: Long): PaymentSummary {
        val paid = paidMinor.coerceAtLeast(0L)
        val total = totalMinor.coerceAtLeast(0L)
        val outstanding = (total - paid).coerceAtLeast(0L)
        val credit = (paid - total).coerceAtLeast(0L)
        val status = when {
            total == 0L && paid == 0L -> PaymentStatus.FULLY_PAID
            paid <= 0L -> PaymentStatus.UNPAID
            paid > total -> PaymentStatus.OVERPAID
            paid == total -> PaymentStatus.FULLY_PAID
            else -> PaymentStatus.PARTIALLY_PAID
        }
        return PaymentSummary(total, paid, outstanding, credit, status)
    }

    fun invoiceFinancials(
        totalMinor: Long,
        paidMinor: Long,
        baseStatus: InvoiceBaseStatus,
        dueDateEpochDay: Long,
        todayEpochDay: Long,
    ): InvoiceFinancials {
        val summary = paymentSummary(totalMinor, paidMinor)
        val overdue = summary.outstandingMinor > 0 && dueDateEpochDay < todayEpochDay
        val display = when {
            baseStatus == InvoiceBaseStatus.DRAFT -> InvoiceDisplayStatus.DRAFT
            summary.status == PaymentStatus.FULLY_PAID || summary.status == PaymentStatus.OVERPAID ->
                InvoiceDisplayStatus.PAID
            summary.status == PaymentStatus.PARTIALLY_PAID -> InvoiceDisplayStatus.PARTIALLY_PAID
            overdue -> InvoiceDisplayStatus.OVERDUE
            baseStatus == InvoiceBaseStatus.SENT -> InvoiceDisplayStatus.SENT
            else -> InvoiceDisplayStatus.READY
        }
        return InvoiceFinancials(
            totalMinor = summary.totalMinor,
            paidMinor = summary.paidMinor,
            balanceMinor = (totalMinor - summary.paidMinor).coerceAtLeast(0L),
            creditMinor = summary.creditMinor,
            paymentStatus = summary.status,
            displayStatus = display,
            isOverdue = overdue && display != InvoiceDisplayStatus.DRAFT,
        )
    }
}
