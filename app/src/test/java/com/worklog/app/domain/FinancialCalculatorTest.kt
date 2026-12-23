package com.worklog.app.domain

import com.worklog.app.domain.calculator.FinancialCalculator
import com.worklog.app.domain.calculator.PercentageError
import com.worklog.app.domain.model.InvoiceBaseStatus
import com.worklog.app.domain.model.InvoiceDisplayStatus
import com.worklog.app.domain.model.PaymentStatus
import com.worklog.app.domain.model.PeriodPreset
import com.worklog.app.domain.model.DateRangeFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class FinancialCalculatorTest {

    @Test
    fun jobTotal_addsExpensesToHoursTimesRate() {
        val total = FinancialCalculator.calculateJobTotalMinor(
            hours = BigDecimal("4"),
            hourlyRateMinor = 3000,
            additionalExpensesMinor = 1500,
        )
        assertEquals(13500L, total)
    }

    @Test
    fun jobTotal_roundsHalfUpToMinorUnit() {
        val total = FinancialCalculator.calculateJobTotalMinor(
            hours = BigDecimal("1.333"),
            hourlyRateMinor = 1000,
            additionalExpensesMinor = 0,
        )
        assertEquals(1333L, total)
    }

    @Test
    fun fiftyFiftySplit_matchesSpecificationExample() {
        val total = FinancialCalculator.calculateJobTotalMinor(BigDecimal("4"), 3000, 0)
        val shares = FinancialCalculator.allocateEarnings(total, listOf(BigDecimal("50"), BigDecimal("50")))
        assertEquals(12000L, total)
        assertEquals(listOf(6000L, 6000L), shares)
    }

    @Test
    fun split_distributesRemainderWithoutLosingAMinorUnit() {
        val shares = FinancialCalculator.allocateEarnings(10000, listOf(BigDecimal("33.33"), BigDecimal("33.33"), BigDecimal("33.34")))
        assertEquals(10000L, shares.sum())
        assertEquals(listOf(3333L, 3333L, 3334L), shares)

        val uneven = FinancialCalculator.allocateEarnings(100, listOf(BigDecimal("33.3333"), BigDecimal("33.3333"), BigDecimal("33.3334")))
        assertEquals(100L, uneven.sum())
        assertTrue(uneven.all { it in 33L..34L })
    }

    @Test
    fun singleWorker_canReceiveOneHundredPercent() {
        val shares = FinancialCalculator.allocateEarnings(12001, listOf(BigDecimal("100")))
        assertEquals(listOf(12001L), shares)
    }

    @Test
    fun expenses_canBeExcludedFromSplit() {
        val total = FinancialCalculator.calculateJobTotalMinor(BigDecimal("4"), 3000, 1500)
        val base = FinancialCalculator.splitBaseMinor(total, 1500, includeExpensesInSplit = false)
        assertEquals(12000L, base)
        assertEquals(total, FinancialCalculator.splitBaseMinor(total, 1500, includeExpensesInSplit = true))
    }

    @Test
    fun percentageValidation_rejectsInvalidDistributions() {
        assertEquals(PercentageError.EMPTY, FinancialCalculator.validatePercentages(emptyList()))
        assertEquals(PercentageError.NEGATIVE, FinancialCalculator.validatePercentages(listOf(BigDecimal("120"), BigDecimal("-20"))))
        assertEquals(PercentageError.EXCEEDS_100, FinancialCalculator.validatePercentages(listOf(BigDecimal("101"))))
        assertEquals(PercentageError.NOT_100, FinancialCalculator.validatePercentages(listOf(BigDecimal("50"), BigDecimal("49.99"))))
        assertEquals(PercentageError.NONE, FinancialCalculator.validatePercentages(listOf(BigDecimal("33.33"), BigDecimal("33.33"), BigDecimal("33.34"))))
    }

    @Test
    fun paymentStatuses_coverAllCases() {
        assertEquals(PaymentStatus.UNPAID, FinancialCalculator.paymentSummary(12000, 0).status)
        val partial = FinancialCalculator.paymentSummary(12000, 8000)
        assertEquals(PaymentStatus.PARTIALLY_PAID, partial.status)
        assertEquals(4000L, partial.outstandingMinor)
        assertEquals(0L, partial.creditMinor)
        assertEquals(PaymentStatus.FULLY_PAID, FinancialCalculator.paymentSummary(12000, 12000).status)
        val over = FinancialCalculator.paymentSummary(12000, 15000)
        assertEquals(PaymentStatus.OVERPAID, over.status)
        assertEquals(0L, over.outstandingMinor)
        assertEquals(3000L, over.creditMinor)
    }

    @Test
    fun invoiceStatus_isDerivedFromPaymentsAndDueDate() {
        val today = LocalDate.of(2026, 12, 23).toEpochDay()
        assertEquals(
            InvoiceDisplayStatus.READY,
            FinancialCalculator.invoiceFinancials(12000, 0, InvoiceBaseStatus.READY, today + 5, today).displayStatus,
        )
        assertEquals(
            InvoiceDisplayStatus.OVERDUE,
            FinancialCalculator.invoiceFinancials(12000, 0, InvoiceBaseStatus.SENT, today - 1, today).displayStatus,
        )
        assertEquals(
            InvoiceDisplayStatus.PARTIALLY_PAID,
            FinancialCalculator.invoiceFinancials(12000, 8000, InvoiceBaseStatus.SENT, today - 1, today).displayStatus,
        )
        assertEquals(
            InvoiceDisplayStatus.PAID,
            FinancialCalculator.invoiceFinancials(12000, 12000, InvoiceBaseStatus.SENT, today - 1, today).displayStatus,
        )
        assertFalse(FinancialCalculator.invoiceFinancials(12000, 0, InvoiceBaseStatus.DRAFT, today - 10, today).isOverdue)
    }

    @Test
    fun dateRanges_coverCalendarBoundaries() {
        val today = LocalDate.of(2026, 12, 23)
        val day = DateRangeFilter(PeriodPreset.TODAY).resolve(today)
        assertEquals(today.toEpochDay(), day.startDay)
        assertEquals(today.toEpochDay(), day.endDay)

        val week = DateRangeFilter(PeriodPreset.THIS_WEEK).resolve(today)
        assertEquals(LocalDate.of(2026, 12, 21).toEpochDay(), week.startDay)
        assertEquals(LocalDate.of(2026, 12, 27).toEpochDay(), week.endDay)

        val month = DateRangeFilter(PeriodPreset.THIS_MONTH).resolve(today)
        assertEquals(LocalDate.of(2026, 12, 1).toEpochDay(), month.startDay)
        assertEquals(LocalDate.of(2026, 12, 31).toEpochDay(), month.endDay)

        val year = DateRangeFilter(PeriodPreset.THIS_YEAR).resolve(today)
        assertEquals(LocalDate.of(2026, 1, 1).toEpochDay(), year.startDay)
        assertEquals(LocalDate.of(2026, 12, 31).toEpochDay(), year.endDay)

        val custom = DateRangeFilter(PeriodPreset.CUSTOM, customFrom = 20, customTo = 10).resolve(today)
        assertEquals(10L, custom.startDay)
        assertEquals(20L, custom.endDay)
    }
}
