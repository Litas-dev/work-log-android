package com.worklog.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.domain.calculator.FinancialCalculator
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.AppException
import com.worklog.app.domain.model.AppLanguage
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.PaymentMethod
import com.worklog.app.domain.model.RepeatRule
import com.worklog.app.domain.model.WorkedWith
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate

/** Repeating jobs, VAT, mileage and invoices that cover several jobs (v1.2.0). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NewFeaturesRepositoryTest {

    private lateinit var database: WorkLogDatabase
    private lateinit var repo: WorkLogRepository
    private var owner: Long = 0
    private var client: Long = 0
    private val today = LocalDate.now().toEpochDay()

    @Before
    fun setUp() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, WorkLogDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = WorkLogRepository(database)
        repo.initialize()
        repo.saveSettings(repo.getSettingsOrDefault().copy(businessName = "Test Ltd"))
        owner = repo.dao.getOwnerWorker()!!.id
        client = repo.saveClient(ClientInput(name = "Harbour Café"), null)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun job(
        day: Long = today,
        hours: String = "2",
        rate: Long = 2000,
        expenses: Long = 0,
        status: JobStatus = JobStatus.COMPLETED,
        repeat: RepeatRule = RepeatRule.NONE,
        addVat: Boolean = false,
        distance: Double = 0.0,
        description: String = "Office clean",
    ) = JobInput(
        jobDate = day,
        clientId = client,
        description = description,
        workedWith = WorkedWith.ALONE,
        hours = BigDecimal(hours),
        hourlyRateMinor = rate,
        additionalExpensesMinor = expenses,
        status = status,
        workers = listOf(JobWorkerInput(owner, BigDecimal("100"))),
        repeat = repeat,
        addVat = addVat,
        distance = distance,
    )

    private inline fun expectError(expected: AppError, block: () -> Unit) {
        try {
            block()
            fail("Expected $expected")
        } catch (e: AppException) {
            assertEquals(expected, e.error)
        }
    }

    @Test
    fun vat_isAddedOnTopAndNeverSplit() = runBlocking {
        repo.saveSettings(repo.getSettingsOrDefault().copy(vatRegistered = true, vatRatePercent = 20.0, vatNumber = "GB123"))
        val id = repo.saveJob(job(hours = "3", rate = 2500, expenses = 500, addVat = true), null)
        val saved = repo.dao.getJob(id)!!
        assertEquals(8000L, saved.netMinor)
        assertEquals(1600L, saved.vatMinor)
        assertEquals(9600L, saved.totalMinor)
        assertEquals(8000L, saved.splitBaseMinor)
        assertEquals(8000L, repo.dao.getJobWorkers(id).sumOf { it.earningsMinor })

        val invoiceId = repo.createInvoice(
            InvoiceInput(id, today, today + 14, AppLanguage.ENGLISH, billingAmountMinor = 9600),
        )
        val invoice = repo.dao.getInvoice(invoiceId)!!
        assertEquals(9600L, invoice.totalMinor)
        assertEquals(1600L, invoice.vatMinor)
        assertEquals("GB123", invoice.sellerVatNumber)
        assertEquals(8000L, repo.dao.getInvoiceItems(invoiceId).sumOf { it.totalMinor })
    }

    @Test
    fun vat_isNotAddedWhenTheBusinessIsNotRegistered() = runBlocking {
        val id = repo.saveJob(job(addVat = true), null)
        assertEquals(0L, repo.dao.getJob(id)!!.vatMinor)
        assertEquals(4000L, repo.dao.getJob(id)!!.totalMinor)
    }

    @Test
    fun mileage_isStoredAndValidated() = runBlocking {
        val id = repo.saveJob(job(distance = 12.5), null)
        assertEquals(12.5, repo.dao.getJob(id)!!.distance, 0.0)
        assertEquals(563L, FinancialCalculator.mileageAllowanceMinor(12.5, 45))
        expectError(AppError.INVALID_DISTANCE) { runBlocking { repo.saveJob(job(distance = -1.0), null) } }
    }

    @Test
    fun weeklyJob_createsPlannedCopiesTwoWeeksAheadOnly() = runBlocking {
        val id = repo.saveJob(job(status = JobStatus.SCHEDULED, repeat = RepeatRule.WEEKLY), null)
        val series = repo.dao.getJob(id)!!.seriesId!!
        val days = repo.dao.getJobsInSeries(series).map { it.jobDate }
        assertEquals(listOf(today, today + 7, today + 14), days)
        assertTrue(repo.dao.getJobsInSeries(series).drop(1).all { it.status == JobStatus.SCHEDULED.name })

        // Running again does not make duplicates; a later day adds only the new date.
        repo.ensureRepeats(today)
        assertEquals(3, repo.dao.getJobsInSeries(series).size)
        repo.ensureRepeats(today + 7)
        assertEquals(listOf(today, today + 7, today + 14, today + 21), repo.dao.getJobsInSeries(series).map { it.jobDate })
    }

    @Test
    fun repeats_skipMissedPastDates() = runBlocking {
        val id = repo.saveJob(job(day = today - 70, repeat = RepeatRule.WEEKLY), null)
        val series = repo.dao.getJob(id)!!.seriesId!!
        val days = repo.dao.getJobsInSeries(series).map { it.jobDate }
        assertEquals(today - 70, days.first())
        assertTrue("no copies in the past: $days", days.drop(1).all { it >= today })
        assertTrue(days.drop(1).isNotEmpty())
    }

    @Test
    fun monthlyRepeat_keepsTheDayOfMonth() {
        val jan31 = LocalDate.of(2027, 1, 31).toEpochDay()
        val feb = RepeatRule.MONTHLY.nextAfter(jan31, jan31)
        assertEquals(LocalDate.of(2027, 2, 28).toEpochDay(), feb)
        assertEquals(LocalDate.of(2027, 3, 31).toEpochDay(), RepeatRule.MONTHLY.nextAfter(feb, jan31))
        assertEquals(jan31 + 14, RepeatRule.BIWEEKLY.nextAfter(jan31))
    }

    @Test
    fun stopRepeating_removesOnlyUntouchedFutureCopies() = runBlocking {
        val id = repo.saveJob(job(status = JobStatus.SCHEDULED, repeat = RepeatRule.WEEKLY), null)
        val series = repo.dao.getJob(id)!!.seriesId!!
        val copies = repo.dao.getJobsInSeries(series)
        // The user finished and was paid for the second visit.
        repo.updateJobStatus(copies[1].id, JobStatus.COMPLETED)
        repo.savePayment(PaymentInput(copies[1].id, null, today, 4000, PaymentMethod.CASH))

        repo.stopRepeating(id)
        assertNull(repo.dao.getSeries(series))
        val left = repo.dao.getJobsInSeries(series).map { it.id }
        assertEquals(listOf(id, copies[1].id), left)
        repo.ensureRepeats(today + 30)
        assertEquals(2, repo.dao.getJobsInSeries(series).size)
    }

    @Test
    fun oneInvoiceForSeveralJobs_billsEachJobAndSharesOutPayments() = runBlocking {
        val a = repo.saveJob(job(day = today - 10, hours = "2", rate = 2000), null) // 40.00
        val b = repo.saveJob(job(day = today - 3, hours = "1", rate = 3000, expenses = 500, description = "Windows"), null) // 35.00
        repo.savePayment(PaymentInput(a, null, today - 9, 1000, PaymentMethod.CASH)) // paid before invoicing

        val invoiceId = repo.createClientInvoice(
            ClientInvoiceInput(client, listOf(b, a), today, today + 14, AppLanguage.ENGLISH),
        )
        val details = repo.dao.getInvoiceWithDetails(invoiceId)!!
        assertNull(details.invoice.jobId)
        assertEquals(7500L, details.invoice.totalMinor)
        assertEquals(1000L, details.invoice.paymentsAtIssueMinor)
        assertEquals(7500L, details.items.sumOf { it.totalMinor })
        assertEquals(setOf(a, b), details.items.mapNotNull { it.jobId }.toSet())
        assertEquals(listOf(a, a, b, b).distinct(), details.items.mapNotNull { it.jobId }.distinct()) // oldest job first
        assertEquals(1000L, details.payments.sumOf { it.amountMinor }) // earlier payment linked

        val items = repo.observeJobItems().first().associateBy { it.job.id }
        assertEquals(1, items[a]!!.invoiceCount)
        assertEquals(0L, items[a]!!.unbilledMinor)
        assertEquals(0L, items[b]!!.unbilledMinor)

        // One bank transfer of 65.00 pays the rest: 30.00 to the older job, 35.00 to the newer one.
        repo.recordInvoicePayment(InvoicePaymentInput(invoiceId, today, 6500, PaymentMethod.BANK_TRANSFER, "REF1"))
        assertEquals(4000L, repo.dao.getPaymentsForJobNow(a).sumOf { it.amountMinor })
        assertEquals(3500L, repo.dao.getPaymentsForJobNow(b).sumOf { it.amountMinor })
        val paid = repo.getInvoiceForPdf(invoiceId)
        assertEquals(0L, paid.financials.balanceMinor)

        // A job on an invoice can no longer go on another one, and cannot be deleted.
        expectError(AppError.INVOICE_JOBS_INVALID) {
            runBlocking { repo.createClientInvoice(ClientInvoiceInput(client, listOf(a), today, today, AppLanguage.ENGLISH)) }
        }
        expectError(AppError.JOB_HAS_FINANCIAL_RECORDS) { runBlocking { repo.deleteJob(b) } }
    }

    @Test
    fun clientInvoice_rejectsUnfinishedJobsAndEmptySelection() = runBlocking {
        val planned = repo.saveJob(job(status = JobStatus.SCHEDULED), null)
        expectError(AppError.NO_JOBS_SELECTED) {
            runBlocking { repo.createClientInvoice(ClientInvoiceInput(client, emptyList(), today, today, AppLanguage.ENGLISH)) }
        }
        expectError(AppError.INVOICE_JOBS_INVALID) {
            runBlocking { repo.createClientInvoice(ClientInvoiceInput(client, listOf(planned), today, today, AppLanguage.ENGLISH)) }
        }
    }

    @Test
    fun clientInvoice_withVatAddsTheVatOfEveryJob() = runBlocking {
        repo.saveSettings(repo.getSettingsOrDefault().copy(vatRegistered = true, vatRatePercent = 20.0))
        val a = repo.saveJob(job(hours = "1", rate = 1000, addVat = true), null) // 10.00 + 2.00
        val b = repo.saveJob(job(hours = "1", rate = 2500, addVat = true), null) // 25.00 + 5.00
        val invoiceId = repo.createClientInvoice(ClientInvoiceInput(client, listOf(a, b), today, today, AppLanguage.ENGLISH))
        val details = repo.dao.getInvoiceWithDetails(invoiceId)!!
        assertEquals(4200L, details.invoice.totalMinor)
        assertEquals(700L, details.invoice.vatMinor)
        assertEquals(3500L, details.items.sumOf { it.totalMinor })
    }

    @Test
    fun clientInsights_showOwedPaidUsualRateAndPayDays() = runBlocking {
        val a = repo.saveJob(job(day = today - 30, rate = 2000), null)
        val b = repo.saveJob(job(day = today - 20, rate = 2000), null)
        val c = repo.saveJob(job(day = today - 5, rate = 2500), null)
        repo.saveJob(job(day = today + 3, status = JobStatus.SCHEDULED), null)
        repo.savePayment(PaymentInput(a, null, today - 26, 4000, PaymentMethod.CASH)) // 4 days
        repo.savePayment(PaymentInput(b, null, today - 14, 4000, PaymentMethod.CASH)) // 6 days

        val insights = com.worklog.app.domain.usecase.ClientInsightsCalculator.of(repo.observeJobItems().first())
        assertEquals(5000L, insights.owedMinor)
        assertEquals(8000L, insights.paidMinor)
        assertEquals(3, insights.completedJobs)
        assertEquals(2000L, insights.usualRateMinor)
        assertEquals(4, insights.typicalPayDays)
        assertEquals(listOf(c), insights.invoiceableJobs.map { it.job.id })
    }

    @Test
    fun clientInvoice_withOneJobMakesANormalInvoice() = runBlocking {
        val a = repo.saveJob(job(), null)
        val invoiceId = repo.createClientInvoice(ClientInvoiceInput(client, listOf(a), today, today + 7, AppLanguage.ENGLISH))
        val invoice = repo.dao.getInvoiceWithDetails(invoiceId)!!.invoice
        assertEquals(a, invoice.jobId)
        assertEquals(4000L, invoice.totalMinor)
        repo.recordInvoicePayment(InvoicePaymentInput(invoiceId, today, 4000, PaymentMethod.CARD))
        assertEquals(0L, repo.getInvoiceForPdf(invoiceId).financials.balanceMinor)
    }

    @Test
    fun earningsReport_addsVatMileageAndAllowance() = runBlocking {
        repo.saveSettings(repo.getSettingsOrDefault().copy(vatRegistered = true, vatRatePercent = 20.0))
        repo.saveJob(job(addVat = true, distance = 12.5), null) // 40.00 + 8.00 VAT
        repo.saveJob(job(distance = 7.5), null)
        val report = com.worklog.app.domain.usecase.BuildEarningsReportUseCase.build(
            com.worklog.app.domain.model.DateRange(today - 1, today + 1),
            repo.observeJobItems().first(),
            "GBP",
            mileageRateMinor = 45,
        )
        assertEquals(800L, report.vatMinor)
        assertEquals(20.0, report.distance, 0.0001)
        assertEquals(900L, report.mileageAllowanceMinor)
        assertEquals(8000L, report.myEarningsMinor) // VAT is not part of anyone's share
    }

    @Test
    fun backupRoundTrip_keepsSeriesVatMileageAndMultiJobInvoices() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        repo.saveSettings(repo.getSettingsOrDefault().copy(vatRegistered = true, vatRatePercent = 20.0, distanceUnit = "KM", mileageRateMinor = 30))
        repo.saveJob(job(status = JobStatus.SCHEDULED, repeat = RepeatRule.BIWEEKLY, distance = 8.0), null)
        val a = repo.saveJob(job(addVat = true), null)
        val b = repo.saveJob(job(addVat = true, description = "Stairs"), null)
        val invoiceId = repo.createClientInvoice(ClientInvoiceInput(client, listOf(a, b), today, today, AppLanguage.ENGLISH))
        repo.recordInvoicePayment(InvoicePaymentInput(invoiceId, today, 2000, PaymentMethod.CASH))

        val prefs = PreferencesRepository(context)
        val json = com.worklog.app.backup.BackupService(database, prefs).exportBackupJson("1.2.0", 9)
        val target = Room.inMemoryDatabaseBuilder(context, WorkLogDatabase::class.java).allowMainThreadQueries().build()
        try {
            WorkLogRepository(target).initialize()
            com.worklog.app.backup.BackupService(target, prefs).restoreBackupJson(json)
            val dao = target.workLogDao()
            assertEquals(repo.dao.getAllJobs(), dao.getAllJobs())
            assertEquals(repo.dao.getAllInvoices(), dao.getAllInvoices())
            assertEquals(repo.dao.getAllInvoiceItems(), dao.getAllInvoiceItems())
            assertEquals(repo.dao.getAllPayments(), dao.getAllPayments())
            assertEquals(repo.dao.getAllSeries(), dao.getAllSeries())
            assertEquals("KM", dao.getSettings()!!.distanceUnit)
        } finally {
            target.close()
        }
    }

    @Test
    fun changingDistanceUnit_convertsSavedDistances() = runBlocking {
        val id = repo.saveJob(job(distance = 10.0), null)
        repo.saveSettings(repo.getSettingsOrDefault().copy(distanceUnit = "KM"))
        assertEquals(16.09344, repo.dao.getJob(id)!!.distance, 0.001)
        repo.saveSettings(repo.getSettingsOrDefault().copy(distanceUnit = "MI"))
        assertEquals(10.0, repo.dao.getJob(id)!!.distance, 0.001)
    }

    @Test
    fun clientInvoice_withDifferentVatRates_hasNoSingleRate() = runBlocking {
        repo.saveSettings(repo.getSettingsOrDefault().copy(vatRegistered = true, vatRatePercent = 20.0))
        val a = repo.saveJob(job(addVat = true), null) // 40.00 + 8.00 VAT
        repo.saveSettings(repo.getSettingsOrDefault().copy(vatRatePercent = 5.0))
        val b = repo.saveJob(job(addVat = true), null) // 40.00 + 2.00 VAT
        val invoiceId = repo.createClientInvoice(ClientInvoiceInput(client, listOf(a, b), today, today + 14, AppLanguage.ENGLISH))
        val invoice = repo.dao.getInvoice(invoiceId)!!
        assertEquals(1000L, invoice.vatMinor)
        assertEquals(0.0, invoice.vatRatePercent, 0.0)
        assertEquals(9000L, invoice.totalMinor)
    }
}
