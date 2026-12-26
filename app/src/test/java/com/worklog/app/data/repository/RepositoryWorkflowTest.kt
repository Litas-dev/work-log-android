package com.worklog.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.worklog.app.data.database.BusinessSettingsEntity
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.AppException
import com.worklog.app.domain.model.AppLanguage
import com.worklog.app.domain.model.InvoiceBaseStatus
import com.worklog.app.domain.model.InvoiceDisplayStatus
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.PaymentMethod
import com.worklog.app.domain.model.PaymentStatus
import com.worklog.app.domain.model.WorkedWith
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RepositoryWorkflowTest {

    private lateinit var database: WorkLogDatabase
    private lateinit var repo: WorkLogRepository

    private val day = LocalDate.of(2026, 12, 19).toEpochDay()
    private val day2 = LocalDate.of(2026, 12, 20).toEpochDay()
    private val day3 = LocalDate.of(2026, 12, 22).toEpochDay()

    @Before
    fun setUp() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, WorkLogDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = WorkLogRepository(database)
        repo.initialize()
        repo.saveSettings(
            repo.getSettingsOrDefault().copy(
                businessName = "Example Cleaning Ltd",
                ownerName = "Jonas Jonaitis",
                address = "1 Market Street, Leeds",
                email = "billing@example.test",
                bankAccount = "GB12 TEST 1234",
                defaultPaymentTermsDays = 14,
                defaultInvoicePrefix = "INV-",
                nextInvoiceNumber = 1,
            ),
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun expectError(expected: AppError, block: suspend () -> Unit) {
        try {
            block()
            fail("Expected $expected")
        } catch (e: AppException) {
            assertEquals(expected, e.error)
        }
    }

    private suspend fun newClient(name: String = "Acme Ltd"): Long =
        repo.saveClient(ClientInput(name = name, email = "jane@acme.test"), null)

    private suspend fun newWorker(name: String = "Ruth", percent: String? = "50"): Long =
        repo.saveWorker(
            WorkerInput(
                name = name,
                defaultPercentage = percent?.let { BigDecimal(it) },
            ),
            null,
        )

    private suspend fun ownerId(): Long = repo.dao.getOwnerWorker()!!.id

    private suspend fun saveJob(
        clientId: Long,
        status: JobStatus = JobStatus.COMPLETED,
        hours: String = "4",
        rateMinor: Long = 3000,
        expensesMinor: Long = 1000,
        includeExpenses: Boolean = false,
        workers: List<JobWorkerInput>? = null,
        description: String = "Deep clean, kitchen and stairs",
        jobId: Long? = null,
        addVat: Boolean = false,
    ): Long {
        val rows = workers ?: listOf(
            JobWorkerInput(ownerId(), BigDecimal("50")),
            JobWorkerInput(newWorker(), BigDecimal("50")),
        )
        return repo.saveJob(
            JobInput(
                jobDate = day,
                clientId = clientId,
                address = "10 Job Street",
                description = description,
                workedWith = if (rows.size > 1) WorkedWith.WITH_COLLEAGUE else WorkedWith.ALONE,
                hours = BigDecimal(hours),
                hourlyRateMinor = rateMinor,
                additionalExpensesMinor = expensesMinor,
                notes = "Bring supplies",
                status = status,
                includeExpensesInSplit = includeExpenses,
                workers = rows,
                addVat = addVat,
            ),
            jobId,
        )
    }

    // ------------------------------------------------------------------
    // Jobs and earnings
    // ------------------------------------------------------------------

    @Test
    fun jobTotalsAndEarningsSplit_calculateCorrectlyAndUpdateImmediately() = runBlocking {
        val client = newClient()
        val owner = ownerId()
        val ruth = newWorker("Ruth")
        val jobId = saveJob(client, expensesMinor = 1000, includeExpenses = true)

        var job = repo.dao.getJob(jobId)!!
        assertEquals(13_000L, job.totalMinor) // 4 * 3000 + 1000
        assertEquals(13_000L, job.splitBaseMinor)
        assertEquals("GBP", job.currency)
        var shares = repo.dao.getJobWorkers(jobId)
        assertEquals(listOf(6500L, 6500L), shares.map { it.earningsMinor })
        assertEquals(13_000L, shares.sumOf { it.earningsMinor })

        // Expenses excluded from the split keep the job total but split only the labour value.
        saveJob(client, expensesMinor = 1000, includeExpenses = false, jobId = jobId)
        job = repo.dao.getJob(jobId)!!
        assertEquals(13_000L, job.totalMinor)
        assertEquals(12_000L, job.splitBaseMinor)
        shares = repo.dao.getJobWorkers(jobId)
        assertEquals(listOf(6000L, 6000L), shares.map { it.earningsMinor })

        // Editing hours/rate and a decimal 33.33 / 66.67 split updates snapshots and keeps the total exact.
        saveJob(
            client,
            hours = "5",
            rateMinor = 3000,
            expensesMinor = 500,
            includeExpenses = true,
            workers = listOf(
                JobWorkerInput(owner, BigDecimal("33.33")),
                JobWorkerInput(ruth, BigDecimal("66.67")),
            ),
            jobId = jobId,
        )
        job = repo.dao.getJob(jobId)!!
        assertEquals(15_500L, job.totalMinor)
        shares = repo.dao.getJobWorkers(jobId)
        assertEquals(15_500L, shares.sumOf { it.earningsMinor })
        assertEquals(listOf(5166L, 10334L), shares.map { it.earningsMinor })

        // One worker at 100% receives the full base.
        val secondJob = saveJob(
            client,
            workers = listOf(JobWorkerInput(owner, BigDecimal("100"))),
            hours = "2",
            rateMinor = 2500,
            expensesMinor = 0,
        )
        assertEquals(5000L, repo.dao.getJob(secondJob)!!.totalMinor)
        assertEquals(5000L, repo.dao.getJobWorkers(secondJob).single().earningsMinor)
    }

    @Test
    fun invalidJobInput_isRejectedWithoutSavingPartialRows() = runBlocking {
        val client = newClient()
        val owner = ownerId()
        val ruth = newWorker("Ruth")
        val jobId = saveJob(client)

        expectError(AppError.PERCENTAGES_NOT_100) {
            saveJob(
                client,
                workers = listOf(
                    JobWorkerInput(owner, BigDecimal("50")),
                    JobWorkerInput(ruth, BigDecimal("40")),
                ),
            )
        }
        expectError(AppError.INVALID_PERCENTAGE) {
            saveJob(
                client,
                workers = listOf(
                    JobWorkerInput(owner, BigDecimal("-10")),
                    JobWorkerInput(ruth, BigDecimal("110")),
                ),
            )
        }
        expectError(AppError.DUPLICATE_WORKER) {
            saveJob(
                client,
                workers = listOf(
                    JobWorkerInput(owner, BigDecimal("50")),
                    JobWorkerInput(owner, BigDecimal("50")),
                ),
            )
        }
        expectError(AppError.NO_WORKERS) { saveJob(client, workers = emptyList()) }
        expectError(AppError.CLIENT_REQUIRED) {
            repo.saveJob(
                JobInput(
                    jobDate = day,
                    clientId = null,
                    description = "No client",
                    workedWith = WorkedWith.ALONE,
                    hours = BigDecimal("1"),
                    hourlyRateMinor = 1000,
                    status = JobStatus.COMPLETED,
                    workers = listOf(JobWorkerInput(owner, BigDecimal("100"))),
                ),
                null,
            )
        }
        expectError(AppError.DESCRIPTION_REQUIRED) { saveJob(client, description = "   ") }
        expectError(AppError.INVALID_HOURS) { saveJob(client, hours = "0") }
        expectError(AppError.INVALID_EXPENSES) { saveJob(client, expensesMinor = -1) }
        expectError(AppError.JOB_TOTAL_ZERO) { saveJob(client, hours = "1", rateMinor = 0, expensesMinor = 0) }
        expectError(AppError.INVALID_RATE) { saveJob(client, hours = "1", rateMinor = -1, expensesMinor = 0) }

        // The original job and its two worker rows are untouched by every failed attempt.
        assertEquals(1, repo.dao.getAllJobs().size)
        assertEquals(jobId, repo.dao.getAllJobs().single().id)
        assertEquals(2, repo.dao.getJobWorkers(jobId).size)
        expectError(AppError.JOB_NOT_FOUND) { repo.updateJobStatus(9999, JobStatus.COMPLETED) }
    }

    @Test
    fun duplicateDeleteAndWorkerHistorySnapshot_keepFinancialIntegrity() = runBlocking {
        val client = newClient()
        val owner = ownerId()
        val ruth = newWorker("Ruth")
        val scheduled = saveJob(
            client,
            status = JobStatus.SCHEDULED,
            workers = listOf(
                JobWorkerInput(owner, BigDecimal("50")),
                JobWorkerInput(ruth, BigDecimal("50")),
            ),
        )

        // Scheduled jobs cannot enter payment or invoice workflows.
        expectError(AppError.JOB_NOT_COMPLETED) {
            repo.savePayment(PaymentInput(scheduled, date = day, amountMinor = 1000, method = PaymentMethod.CASH))
        }
        expectError(AppError.JOB_NOT_COMPLETED) {
            repo.createInvoice(
                InvoiceInput(
                    jobId = scheduled,
                    invoiceDate = day,
                    dueDate = day2,
                    language = AppLanguage.ENGLISH,
                    billingAmountMinor = 10_000,
                ),
            )
        }

        val duplicateId = repo.duplicateJob(scheduled)
        val duplicate = repo.dao.getJob(duplicateId)!!
        assertEquals(JobStatus.SCHEDULED.name, duplicate.status)
        assertEquals(LocalDate.now().toEpochDay(), duplicate.jobDate)
        assertNotEquals(scheduled, duplicateId)
        assertEquals(
            repo.dao.getJobWorkers(scheduled).map { it.earningsMinor to it.workerName },
            repo.dao.getJobWorkers(duplicateId).map { it.earningsMinor to it.workerName },
        )
        repo.deleteJob(duplicateId)

        // Completing the job enables payments. Once a payment exists, the job cannot be deleted.
        repo.updateJobStatus(scheduled, JobStatus.COMPLETED)
        assertEquals(JobStatus.COMPLETED.name, repo.dao.getJob(scheduled)!!.status)
        val paymentId = repo.savePayment(
            PaymentInput(scheduled, date = day, amountMinor = 3000, method = PaymentMethod.BANK_TRANSFER),
        )
        expectError(AppError.JOB_HAS_FINANCIAL_RECORDS) { repo.deleteJob(scheduled) }
        expectError(AppError.JOB_HAS_FINANCIAL_RECORDS) { repo.updateJobStatus(scheduled, JobStatus.IN_PROGRESS) }

        // Client with jobs cannot be deleted, but can be archived.
        expectError(AppError.CLIENT_HAS_RECORDS) { repo.deleteClient(client) }
        repo.setClientArchived(client, true)
        assertTrue(repo.dao.getClient(client)!!.archived)
        repo.setClientArchived(client, false)

        // Changing a colleague's default percentage later does not change saved job earnings.
        val beforeEdit = repo.dao.getJobWorkers(scheduled).first { it.workerId == ruth }
        repo.saveWorker(WorkerInput(name = "Ruth Renamed", defaultPercentage = BigDecimal("20")), ruth)
        val afterEdit = repo.dao.getJobWorkers(scheduled).first { it.workerId == ruth }
        assertEquals(beforeEdit.earningsMinor, afterEdit.earningsMinor)
        assertEquals(beforeEdit.percentage, afterEdit.percentage, 0.0)
        assertEquals("Ruth", afterEdit.workerName)
        assertFalse(repo.dao.getWorker(ruth)!!.name == beforeEdit.workerName)
        expectError(AppError.WORKER_HAS_RECORDS) { repo.deleteWorker(ruth) }
        repo.setWorkerArchived(ruth, true)
        assertTrue(repo.dao.getWorker(ruth)!!.archived)

        // Removing the only payment makes the job deletable again.
        repo.deletePayment(paymentId)
        repo.deleteJob(scheduled)
        expectError(AppError.JOB_NOT_FOUND) { repo.deleteJob(scheduled) }
    }

    // ------------------------------------------------------------------
    // Payments
    // ------------------------------------------------------------------

    @Test
    fun paymentLifecycle_handlesPartialFullOverpaidEditAndDelete() = runBlocking {
        val client = newClient()
        val jobId = saveJob(client, hours = "4", rateMinor = 3000, expensesMinor = 0)

        suspend fun summary() = com.worklog.app.domain.calculator.FinancialCalculator.paymentSummary(
            repo.dao.getJob(jobId)!!.totalMinor,
            repo.dao.getPaymentsForJobNow(jobId).sumOf { it.amountMinor },
        )

        assertEquals(PaymentStatus.UNPAID, summary().status)
        assertEquals(12_000L, summary().outstandingMinor)

        val first = repo.savePayment(
            PaymentInput(jobId, date = day, amountMinor = 3000, method = PaymentMethod.BANK_TRANSFER, reference = "TX-1"),
        )
        assertEquals(PaymentStatus.PARTIALLY_PAID, summary().status)
        assertEquals(9000L, summary().outstandingMinor)

        // Same job/date/amount/method/reference is rejected as a likely duplicate.
        expectError(AppError.DUPLICATE_PAYMENT) {
            repo.savePayment(
                PaymentInput(jobId, date = day, amountMinor = 3000, method = PaymentMethod.BANK_TRANSFER, reference = "TX-1"),
            )
        }
        // Explicit confirmation allows recording a genuinely separate identical transaction.
        val second = repo.savePayment(
            PaymentInput(jobId, date = day2, amountMinor = 5000, method = PaymentMethod.CASH),
        )
        // The same cash payment on the same date without a reference is a duplicate.
        expectError(AppError.DUPLICATE_PAYMENT) {
            repo.savePayment(PaymentInput(jobId, date = day2, amountMinor = 5000, method = PaymentMethod.CASH))
        }
        assertEquals(2, repo.dao.getPaymentsForJobNow(jobId).size)
        assertEquals(PaymentStatus.PARTIALLY_PAID, summary().status)
        assertEquals(4000L, summary().outstandingMinor)

        // Editing a payment changes only that row and never overwrites the others.
        repo.savePayment(
            PaymentInput(jobId, date = day2, amountMinor = 4000, method = PaymentMethod.CARD, reference = "CARD-9"),
            paymentId = second,
        )
        assertEquals(2, repo.dao.getPaymentsForJobNow(jobId).size)
        assertEquals(7000L, summary().paidMinor)
        assertEquals(5000L, summary().outstandingMinor)
        assertEquals(PaymentMethod.CARD.name, repo.dao.getPayment(second)!!.method)

        // Remaining balance makes the job fully paid.
        val third = repo.savePayment(
            PaymentInput(jobId, date = day3, amountMinor = 5000, method = PaymentMethod.OTHER, reference = "OTHER-1"),
        )
        assertEquals(PaymentStatus.FULLY_PAID, summary().status)
        assertEquals(0L, summary().outstandingMinor)
        assertEquals(0L, summary().creditMinor)

        // Overpayment is allowed and shown as credit.
        val over = repo.savePayment(
            PaymentInput(jobId, date = day3, amountMinor = 1500, method = PaymentMethod.CASH, reference = "TIP"),
        )
        assertEquals(PaymentStatus.OVERPAID, summary().status)
        assertEquals(1500L, summary().creditMinor)
        assertEquals(13_500L, summary().paidMinor)

        // Editing the overpayment reduces the credit; deleting restores the exact status.
        repo.savePayment(
            PaymentInput(jobId, date = day3, amountMinor = 500, method = PaymentMethod.CASH, reference = "TIP"),
            paymentId = over,
        )
        assertEquals(PaymentStatus.OVERPAID, summary().status)
        assertEquals(500L, summary().creditMinor)
        repo.deletePayment(over)
        assertEquals(PaymentStatus.FULLY_PAID, summary().status)
        repo.deletePayment(third)
        assertEquals(PaymentStatus.PARTIALLY_PAID, summary().status)
        assertEquals(5000L, summary().outstandingMinor)

        // Each payment keeps its own date, method, reference and currency.
        val rows = repo.dao.getPaymentsForJobNow(jobId)
        assertEquals(listOf(day, day2), rows.map { it.date })
        assertEquals(listOf("BANK_TRANSFER", "CARD"), rows.map { it.method })
        assertTrue(rows.all { it.currency == "GBP" })
        assertEquals(first, rows.first().id)

        expectError(AppError.INVALID_PAYMENT_AMOUNT) {
            repo.savePayment(PaymentInput(jobId, date = day3, amountMinor = 0, method = PaymentMethod.CASH))
        }
        expectError(AppError.INVALID_DATE) {
            repo.savePayment(PaymentInput(jobId, date = -5, amountMinor = 100, method = PaymentMethod.CASH))
        }
        expectError(AppError.PAYMENT_NOT_FOUND) { repo.deletePayment(99_999) }
    }

    // ------------------------------------------------------------------
    // Invoices
    // ------------------------------------------------------------------

    @Test
    fun invoiceWorkflow_numbersItemsPaymentsAndPreventsAccidentalDuplicates() = runBlocking {
        val client = newClient("Acme Ltd")
        val jobId = saveJob(client, hours = "4", rateMinor = 3000, expensesMinor = 1000, includeExpenses = true)

        // Payment recorded before the first invoice is absorbed by that invoice and shown as history.
        repo.savePayment(
            PaymentInput(jobId, date = day, amountMinor = 3000, method = PaymentMethod.BANK_TRANSFER, reference = "PRE-1"),
        )

        val invoiceId = repo.createInvoice(
            InvoiceInput(
                jobId = jobId,
                invoiceDate = day,
                dueDate = (day + 14),
                language = AppLanguage.RUSSIAN,
                billingAmountMinor = 13_000,
                notes = "Ačiū",
                paymentInstructions = "Mokėti pavedimu",
            ),
        )
        val invoice = repo.dao.getInvoice(invoiceId)!!
        assertEquals("INV-001", invoice.invoiceNumber)
        assertEquals("ru", invoice.language)
        assertEquals("GBP", invoice.currency)
        assertEquals(InvoiceBaseStatus.READY.name, invoice.baseStatus)
        assertEquals(13_000L, invoice.totalMinor)
        assertEquals(3000L, invoice.paymentsAtIssueMinor)
        assertEquals("Example Cleaning Ltd", invoice.sellerName)
        assertEquals("Acme Ltd", invoice.clientName)
        assertEquals("Deep clean, kitchen and stairs", invoice.jobDescription)
        assertEquals(2, repo.dao.getSettings()!!.nextInvoiceNumber)

        val items = repo.dao.getInvoiceItems(invoiceId)
        assertEquals(listOf("LABOUR", "EXPENSES"), items.map { it.kind })
        assertEquals(12_000L, items[0].totalMinor)
        assertEquals(4.0, items[0].quantity!!, 0.0)
        assertEquals(3000L, items[0].unitRateMinor)
        assertEquals(1000L, items[1].totalMinor)
        assertEquals(1.0, items[1].quantity!!, 0.0)
        assertEquals(1000L, items[1].unitRateMinor)
        assertEquals(13_000L, items.sumOf { it.totalMinor })

        // The pre-invoice payment is now attached to the invoice and reflected in its balance.
        val linked = repo.dao.getPaymentsForJobNow(jobId).single()
        assertEquals(invoiceId, linked.invoiceId)
        var pdfModel = repo.getInvoiceForPdf(invoiceId)
        assertEquals(3000L, pdfModel.financials.paidMinor)
        assertEquals(10_000L, pdfModel.financials.balanceMinor)
        assertEquals(InvoiceDisplayStatus.PARTIALLY_PAID, pdfModel.financials.displayStatus)

        // A second payment on the invoice settles it and automatically marks it paid.
        val secondPayment = repo.savePayment(
            PaymentInput(
                jobId,
                invoiceId = invoiceId,
                date = day2,
                amountMinor = 10_000,
                method = PaymentMethod.BANK_TRANSFER,
                reference = "TX-2",
            ),
        )
        pdfModel = repo.getInvoiceForPdf(invoiceId)
        assertEquals(0L, pdfModel.financials.balanceMinor)
        assertEquals(InvoiceDisplayStatus.PAID, pdfModel.financials.displayStatus)
        assertEquals(2, pdfModel.payments.size)

        // Ready -> sent only; sent invoices never go backwards or return to draft.
        expectError(AppError.INVALID_INVOICE_STATUS_CHANGE) { repo.updateInvoiceStatus(invoiceId, InvoiceBaseStatus.DRAFT) }
        repo.updateInvoiceStatus(invoiceId, InvoiceBaseStatus.SENT)
        assertEquals(InvoiceBaseStatus.SENT.name, repo.dao.getInvoice(invoiceId)!!.baseStatus)
        assertTrue(repo.dao.getInvoice(invoiceId)!!.sentAt != null)
        expectError(AppError.INVALID_INVOICE_STATUS_CHANGE) { repo.updateInvoiceStatus(invoiceId, InvoiceBaseStatus.READY) }
        expectError(AppError.INVALID_INVOICE_STATUS_CHANGE) { repo.updateInvoiceStatus(invoiceId, InvoiceBaseStatus.DRAFT) }
        expectError(AppError.INVOICE_NOT_DELETABLE) { repo.deleteInvoice(invoiceId) }

        // The job is now fully billed: no accidental duplicate or additional invoice is allowed.
        expectError(AppError.INVOICE_ALREADY_EXISTS) {
            repo.createInvoice(
                InvoiceInput(jobId, day, day2, AppLanguage.ENGLISH, 1000, allowAdditionalInvoice = false),
            )
        }
        expectError(AppError.INVOICE_FULLY_BILLED) {
            repo.createInvoice(
                InvoiceInput(jobId, day, day2, AppLanguage.ENGLISH, 1000, allowAdditionalInvoice = true),
            )
        }
        assertEquals(1, repo.dao.getInvoicesForJob(jobId).size)
        assertEquals(13_000L, repo.dao.getInvoicesForJob(jobId).sumOf { it.totalMinor })

        // Deleting the second payment lowers the invoice back to partially paid.
        repo.deletePayment(secondPayment)
        assertEquals(InvoiceDisplayStatus.PARTIALLY_PAID, repo.getInvoiceForPdf(invoiceId).financials.displayStatus)
    }

    @Test
    fun partialInvoices_draftsAndSnapshotImmutability_workAsSpecified() = runBlocking {
        val client = newClient("Original Client")
        val owner = ownerId()
        val ruth = newWorker("Ruth")
        val jobId = saveJob(
            client,
            hours = "5",
            rateMinor = 4000,
            expensesMinor = 0,
            workers = listOf(
                JobWorkerInput(owner, BigDecimal("50")),
                JobWorkerInput(ruth, BigDecimal("50")),
            ),
        )

        // A draft can be deleted and does not block a later invoice.
        val draftId = repo.createInvoice(
            InvoiceInput(
                jobId = jobId,
                invoiceDate = day,
                dueDate = (day + 14),
                language = AppLanguage.ENGLISH,
                billingAmountMinor = 5000,
                saveAsDraft = true,
            ),
        )
        assertEquals(InvoiceBaseStatus.DRAFT.name, repo.dao.getInvoice(draftId)!!.baseStatus)
        assertEquals(InvoiceDisplayStatus.DRAFT, repo.getInvoiceForPdf(draftId).financials.displayStatus)
        repo.deleteInvoice(draftId)
        assertEquals(2, repo.dao.getSettings()!!.nextInvoiceNumber) // numbers are never reused

        // First staged invoice: 8000 of the 20000 job.
        val first = repo.createInvoice(
            InvoiceInput(
                jobId = jobId,
                invoiceDate = day,
                dueDate = (day + 14),
                language = AppLanguage.RUSSIAN,
                billingAmountMinor = 8000,
            ),
        )
        assertEquals("INV-002", repo.dao.getInvoice(first)!!.invoiceNumber)
        assertEquals(listOf("PARTIAL"), repo.dao.getInvoiceItems(first).map { it.kind })
        assertEquals(8000L, repo.dao.getInvoiceItems(first).single().totalMinor)
        expectError(AppError.INVOICE_ALREADY_EXISTS) {
            repo.createInvoice(
                InvoiceInput(jobId, day, (day + 14), AppLanguage.ENGLISH, 5000, allowAdditionalInvoice = false),
            )
        }
        // Over-billing the remaining 12000 is rejected even with explicit confirmation.
        expectError(AppError.AMOUNT_EXCEEDS_UNBILLED) {
            repo.createInvoice(
                InvoiceInput(jobId, day, (day + 14), AppLanguage.ENGLISH, 12_001, allowAdditionalInvoice = true),
            )
        }
        // Second staged invoice with explicit confirmation: 7000. Total billed 15000.
        val second = repo.createInvoice(
            InvoiceInput(jobId, day, (day + 14), AppLanguage.ENGLISH, 7000, allowAdditionalInvoice = true),
        )
        assertEquals("INV-003", repo.dao.getInvoice(second)!!.invoiceNumber)
        assertEquals(0L, repo.dao.getInvoice(second)!!.paymentsAtIssueMinor)
        assertEquals(15_000L, repo.dao.getInvoiceItems(first).sumOf { it.totalMinor } + repo.dao.getInvoiceItems(second).sumOf { it.totalMinor })

        // A third invoice for the remaining 5000 is allowed, then the job is fully billed.
        val third = repo.createInvoice(
            InvoiceInput(jobId, day, (day + 14), AppLanguage.ENGLISH, 5000, allowAdditionalInvoice = true),
        )
        assertEquals(20_000L, listOf(first, second, third).sumOf { repo.dao.getInvoice(it)!!.totalMinor })
        expectError(AppError.INVOICE_FULLY_BILLED) {
            repo.createInvoice(
                InvoiceInput(jobId, day, (day + 14), AppLanguage.ENGLISH, 1, allowAdditionalInvoice = true),
            )
        }

        // Editing the client and job later must not change an invoice that was already issued.
        repo.saveClient(ClientInput(name = "Renamed Client", email = "new@acme.test"), client)
        saveJob(
            client,
            hours = "5",
            rateMinor = 4000,
            expensesMinor = 0,
            description = "Changed description",
            workers = listOf(
                JobWorkerInput(owner, BigDecimal("50")),
                JobWorkerInput(ruth, BigDecimal("50")),
            ),
            jobId = jobId,
        )
        val frozen = repo.getInvoiceForPdf(first)
        assertEquals("Original Client", frozen.invoice.clientName)
        assertEquals("Deep clean, kitchen and stairs", frozen.invoice.jobDescription)
        assertEquals("ru", frozen.invoice.language)
        assertEquals(8000L, frozen.invoice.totalMinor)
        assertEquals(InvoiceDisplayStatus.READY, frozen.financials.displayStatus)

        // Privacy: the invoice snapshot and items carry no colleague names or earnings split.
        val snapshotText = listOf(
            frozen.invoice.toString(),
            frozen.items.joinToString(),
        ).joinToString(" ")
        assertFalse(snapshotText.contains("Ruth"))
        assertFalse(snapshotText.contains("earnings", ignoreCase = true))
        assertEquals(2, repo.dao.getJobWorkers(jobId).size)

        // The job itself still reflects the edit and keeps the invoice count/billed total through the flow.
        assertEquals("Changed description", repo.dao.getJob(jobId)!!.description)
        assertEquals(20_000L, repo.dao.getJob(jobId)!!.totalMinor)
        expectError(AppError.INVOICE_NOT_FOUND) { repo.getInvoiceForPdf(99_999) }
    }

    @Test
    fun invoicePrefixSequenceLanguageAndCurrencyRules_areRespected() = runBlocking {
        val settings = repo.getSettingsOrDefault().copy(currency = "EUR", defaultInvoicePrefix = "SASK-", nextInvoiceNumber = 7)
        repo.saveSettings(settings)
        val client = newClient()
        val jobId = saveJob(client, workers = listOf(JobWorkerInput(ownerId(), BigDecimal("100"))))
        assertEquals("EUR", repo.dao.getJob(jobId)!!.currency)

        val paymentId = repo.savePayment(
            PaymentInput(jobId, date = day, amountMinor = 1000, method = PaymentMethod.CARD),
        )
        assertEquals("EUR", repo.dao.getPayment(paymentId)!!.currency)

        // Currency is locked once financial data exists; existing rows keep their original currency.
        expectError(AppError.CURRENCY_LOCKED) { repo.saveSettings(repo.getSettingsOrDefault().copy(currency = "NOK")) }
        assertEquals("EUR", repo.dao.getSettings()!!.currency)
        expectError(AppError.UNSUPPORTED_CURRENCY) { repo.saveSettings(repo.getSettingsOrDefault().copy(currency = "USD")) }
        expectError(AppError.INVALID_INVOICE_PREFIX) { repo.saveSettings(repo.getSettingsOrDefault().copy(defaultInvoicePrefix = "bad prefix!")) }
        expectError(AppError.INVALID_SEQUENCE) { repo.saveSettings(repo.getSettingsOrDefault().copy(nextInvoiceNumber = 0)) }
        expectError(AppError.INVALID_TERMS) { repo.saveSettings(repo.getSettingsOrDefault().copy(defaultPaymentTermsDays = 400)) }

        val first = repo.createInvoice(
            InvoiceInput(jobId, day, (day + 14), AppLanguage.ENGLISH, 10_000),
        )
        assertEquals("SASK-007", repo.dao.getInvoice(first)!!.invoiceNumber)
        assertEquals("EUR", repo.dao.getInvoice(first)!!.currency)
        assertEquals(8, repo.dao.getSettings()!!.nextInvoiceNumber)

        // Language of the invoice is independent of the settings/app language and can differ per invoice.
        val ltInvoice = repo.createInvoice(
            InvoiceInput(jobId, day, (day + 14), AppLanguage.RUSSIAN, 1000, allowAdditionalInvoice = true),
        )
        assertEquals("SASK-008", repo.dao.getInvoice(ltInvoice)!!.invoiceNumber)
        assertEquals("ru", repo.dao.getInvoice(ltInvoice)!!.language)
        assertEquals("en", repo.dao.getInvoice(first)!!.language)

        expectError(AppError.INVALID_INVOICE_DATES) {
            repo.createInvoice(InvoiceInput(jobId, day2, day, AppLanguage.ENGLISH, 100, allowAdditionalInvoice = true))
        }
        expectError(AppError.INVALID_INVOICE_AMOUNT) {
            repo.createInvoice(InvoiceInput(jobId, day, day2, AppLanguage.ENGLISH, 0, allowAdditionalInvoice = true))
        }
        expectError(AppError.INVALID_PAYMENT_INVOICE) {
            repo.savePayment(
                PaymentInput(jobId, invoiceId = 9999, date = day, amountMinor = 100, method = PaymentMethod.CASH),
            )
        }
    }

    @Test
    fun invoiceRequiresSellerAndClient_andRejectsInvalidStatusInput() = runBlocking {
        val client = newClient()
        val jobId = saveJob(client, workers = listOf(JobWorkerInput(ownerId(), BigDecimal("100"))))
        repo.saveSettings(repo.getSettingsOrDefault().copy(businessName = "   "))
        expectError(AppError.SELLER_NAME_REQUIRED) {
            repo.createInvoice(InvoiceInput(jobId, day, day2, AppLanguage.ENGLISH, 1000))
        }
        repo.saveSettings(repo.getSettingsOrDefault().copy(businessName = "Example Cleaning Ltd"))

        // A draft can be deleted; a ready invoice cannot.
        val draft = repo.createInvoice(InvoiceInput(jobId, day, day2, AppLanguage.ENGLISH, 1000, saveAsDraft = true))
        repo.deleteInvoice(draft)
        assertEquals(0, repo.dao.getInvoicesForJob(jobId).size)
        expectError(AppError.INVOICE_NOT_FOUND) { repo.deleteInvoice(draft) }

        val id = repo.createInvoice(InvoiceInput(jobId, day, day2, AppLanguage.ENGLISH, 1000))
        assertEquals(InvoiceBaseStatus.READY.name, repo.dao.getInvoice(id)!!.baseStatus)
        expectError(AppError.INVALID_INVOICE_STATUS_CHANGE) { repo.updateInvoiceStatus(id, InvoiceBaseStatus.READY) }
        expectError(AppError.INVALID_INVOICE_STATUS_CHANGE) { repo.updateInvoiceStatus(id, InvoiceBaseStatus.DRAFT) }
        expectError(AppError.INVOICE_NOT_DELETABLE) { repo.deleteInvoice(id) }
        repo.updateInvoiceStatus(id, InvoiceBaseStatus.SENT)
        expectError(AppError.INVALID_INVOICE_STATUS_CHANGE) { repo.updateInvoiceStatus(id, InvoiceBaseStatus.SENT) }
    }

    @Test
    fun editingInvoiceBeforeSending_refreshesItemsSnapshotsPaymentsAndJobBilling() = runBlocking {
        val client = newClient("Original Client")
        val owner = ownerId()
        val ownerOnly = listOf(JobWorkerInput(owner, BigDecimal("100")))
        val jobId = saveJob(client, hours = "4", rateMinor = 3000, expensesMinor = 1000, includeExpenses = true, workers = ownerOnly)
        // Payment recorded before the invoice stays linked after the edit.
        repo.savePayment(PaymentInput(jobId, date = day, amountMinor = 3000, method = PaymentMethod.BANK_TRANSFER, reference = "PRE-1"))
        val invoiceId = repo.createInvoice(
            InvoiceInput(
                jobId = jobId,
                invoiceDate = day,
                dueDate = day + 14,
                language = AppLanguage.ENGLISH,
                billingAmountMinor = 13_000,
                notes = "Old note",
                paymentInstructions = "Old instructions",
            ),
        )
        assertEquals(listOf("LABOUR", "EXPENSES"), repo.dao.getInvoiceItems(invoiceId).map { it.kind })

        // Business, client and job change after the invoice was made. Editing the invoice refreshes them.
        repo.saveSettings(repo.getSettingsOrDefault().copy(businessName = "New Business Ltd", ownerName = "New Owner", address = "2 New Road"))
        repo.saveClient(ClientInput(name = "Renamed Client", email = "new@acme.test"), client)
        saveJob(client, hours = "4", rateMinor = 3000, expensesMinor = 1000, includeExpenses = true, description = "Updated description", workers = ownerOnly, jobId = jobId)

        repo.updateInvoice(
            invoiceId,
            InvoiceEditInput(
                invoiceDate = day2,
                dueDate = day3,
                language = AppLanguage.RUSSIAN,
                billingAmountMinor = 8000,
                notes = "Fixed note",
                paymentInstructions = "Pay by card",
            ),
        )
        val updated = repo.dao.getInvoice(invoiceId)!!
        assertEquals("INV-001", updated.invoiceNumber)
        assertEquals(InvoiceBaseStatus.READY.name, updated.baseStatus)
        assertEquals(day2, updated.invoiceDate)
        assertEquals(day3, updated.dueDate)
        assertEquals("ru", updated.language)
        assertEquals(8000L, updated.totalMinor)
        assertEquals("Fixed note", updated.notes)
        assertEquals("Pay by card", updated.paymentInstructions)
        assertEquals("New Business Ltd", updated.sellerName)
        assertEquals("New Owner", updated.sellerOwnerName)
        assertEquals("2 New Road", updated.sellerAddress)
        assertEquals("Renamed Client", updated.clientName)
        assertEquals("new@acme.test", updated.clientEmail)
        assertEquals("Updated description", updated.jobDescription)
        assertEquals(listOf("PARTIAL"), repo.dao.getInvoiceItems(invoiceId).map { it.kind })
        assertEquals(8000L, repo.dao.getInvoiceItems(invoiceId).single().totalMinor)

        // The linked payment stays on the invoice and the balance uses the new total.
        val model = repo.getInvoiceForPdf(invoiceId)
        assertEquals(invoiceId, model.payments.single().invoiceId)
        assertEquals(3000L, model.financials.paidMinor)
        assertEquals(5000L, model.financials.balanceMinor)
        // The job's invoiced and unbilled figures follow the edited invoice at once.
        val jobItem = repo.observeJobItems().first().single { it.job.id == jobId }
        assertEquals(8000L, jobItem.billedMinor)
        assertEquals(5000L, jobItem.unbilledMinor)

        // Raising the amount to the full job value rebuilds the labour and expense lines.
        repo.updateInvoice(invoiceId, InvoiceEditInput(day, day + 14, AppLanguage.ENGLISH, 13_000))
        val fullItems = repo.dao.getInvoiceItems(invoiceId)
        assertEquals(listOf("LABOUR", "EXPENSES"), fullItems.map { it.kind })
        assertEquals(13_000L, fullItems.sumOf { it.totalMinor })
        assertEquals(10_000L, repo.getInvoiceForPdf(invoiceId).financials.balanceMinor)

        // After the invoice is sent it can no longer change.
        repo.updateInvoiceStatus(invoiceId, InvoiceBaseStatus.SENT)
        expectError(AppError.INVOICE_NOT_EDITABLE) {
            repo.updateInvoice(invoiceId, InvoiceEditInput(day, day + 14, AppLanguage.ENGLISH, 1000))
        }
        assertEquals(13_000L, repo.dao.getInvoice(invoiceId)!!.totalMinor)
    }

    @Test
    fun editingVatInvoice_recalculatesVatAndKeepsLinesConsistent() = runBlocking {
        repo.saveSettings(repo.getSettingsOrDefault().copy(vatRegistered = true, vatNumber = "GB123456789", vatRatePercent = 20.0))
        val client = newClient()
        val jobId = saveJob(client, hours = "10", rateMinor = 2000, expensesMinor = 0, addVat = true, workers = listOf(JobWorkerInput(ownerId(), BigDecimal("100"))))
        val job = repo.dao.getJob(jobId)!!
        assertEquals(24_000L, job.totalMinor)
        assertEquals(4000L, job.vatMinor)

        val invoiceId = repo.createInvoice(InvoiceInput(jobId, day, day + 14, AppLanguage.ENGLISH, 24_000))
        assertEquals(4000L, repo.dao.getInvoice(invoiceId)!!.vatMinor)
        assertEquals("GB123456789", repo.dao.getInvoice(invoiceId)!!.sellerVatNumber)

        // A part amount keeps the same VAT share as the job.
        repo.updateInvoice(invoiceId, InvoiceEditInput(day, day + 14, AppLanguage.LITHUANIAN, 12_000))
        val part = repo.dao.getInvoice(invoiceId)!!
        assertEquals(12_000L, part.totalMinor)
        assertEquals(2000L, part.vatMinor)
        assertEquals(20.0, part.vatRatePercent, 0.0)
        assertEquals("lt", part.language)
        val partItem = repo.dao.getInvoiceItems(invoiceId).single()
        assertEquals("PARTIAL", partItem.kind)
        assertEquals(10_000L, partItem.totalMinor)

        // Back to the full amount: VAT returns to the job VAT and the labour line is rebuilt.
        repo.updateInvoice(invoiceId, InvoiceEditInput(day, day + 14, AppLanguage.ENGLISH, 24_000))
        val full = repo.dao.getInvoice(invoiceId)!!
        assertEquals(4000L, full.vatMinor)
        assertEquals(20_000L, repo.dao.getInvoiceItems(invoiceId).single().totalMinor)
    }

    @Test
    fun editingCombinedAndDraftInvoices_validatesAmountsAndRebuildsLines() = runBlocking {
        val client = newClient()
        val ownerOnly = listOf(JobWorkerInput(ownerId(), BigDecimal("100")))
        val jobA = saveJob(client, hours = "4", rateMinor = 3000, expensesMinor = 0, description = "Cleaning", workers = ownerOnly)
        val jobB = saveJob(client, hours = "2", rateMinor = 3000, expensesMinor = 0, description = "Ironing", workers = ownerOnly)
        val combined = repo.createClientInvoice(
            ClientInvoiceInput(
                clientId = client,
                jobIds = listOf(jobA, jobB),
                invoiceDate = day,
                dueDate = day + 14,
                language = AppLanguage.ENGLISH,
                notes = "First",
            ),
        )
        assertEquals(18_000L, repo.dao.getInvoice(combined)!!.totalMinor)

        // A job change after the invoice is picked up when the combined invoice is edited.
        saveJob(client, hours = "4", rateMinor = 3000, expensesMinor = 0, description = "Kitchen cleaning", workers = ownerOnly, jobId = jobA)
        repo.updateInvoice(
            combined,
            InvoiceEditInput(
                invoiceDate = day2,
                dueDate = day3,
                language = AppLanguage.RUSSIAN,
                // Combined invoice amounts follow the jobs; this value is ignored.
                billingAmountMinor = 999,
                notes = "Fixed combined",
                paymentInstructions = "Pay cash",
            ),
        )
        val edited = repo.dao.getInvoice(combined)!!
        assertEquals(18_000L, edited.totalMinor)
        assertEquals("ru", edited.language)
        assertEquals(day2, edited.invoiceDate)
        assertEquals(day3, edited.dueDate)
        assertEquals("Fixed combined", edited.notes)
        assertEquals("Pay cash", edited.paymentInstructions)
        assertTrue(edited.jobDescription.contains("Kitchen cleaning"))
        val lines = repo.dao.getInvoiceItems(combined)
        assertEquals(listOf(jobA, jobB), lines.map { it.jobId })
        assertTrue(lines.first().description.contains("Kitchen cleaning"))
        assertEquals(18_000L, lines.sumOf { it.totalMinor })

        // Staged invoices on one job cannot overlap their amounts and validate input.
        val jobC = saveJob(client, hours = "4", rateMinor = 3000, expensesMinor = 0, workers = ownerOnly)
        val draft = repo.createInvoice(InvoiceInput(jobC, day, day + 14, AppLanguage.ENGLISH, 5000, saveAsDraft = true))
        repo.updateInvoice(draft, InvoiceEditInput(day, day + 14, AppLanguage.ENGLISH, 4000, notes = "Draft fixed"))
        assertEquals(4000L, repo.dao.getInvoice(draft)!!.totalMinor)
        assertEquals(InvoiceBaseStatus.DRAFT.name, repo.dao.getInvoice(draft)!!.baseStatus)
        assertEquals("Draft fixed", repo.dao.getInvoice(draft)!!.notes)

        val second = repo.createInvoice(InvoiceInput(jobC, day, day + 14, AppLanguage.ENGLISH, 5000, allowAdditionalInvoice = true))
        // Remaining for the draft: 12000 - 5000 = 7000.
        expectError(AppError.AMOUNT_EXCEEDS_UNBILLED) {
            repo.updateInvoice(draft, InvoiceEditInput(day, day + 14, AppLanguage.ENGLISH, 7001))
        }
        expectError(AppError.INVALID_INVOICE_AMOUNT) {
            repo.updateInvoice(draft, InvoiceEditInput(day, day + 14, AppLanguage.ENGLISH, 0))
        }
        expectError(AppError.INVALID_INVOICE_DATES) {
            repo.updateInvoice(draft, InvoiceEditInput(day3, day2, AppLanguage.ENGLISH, 4000))
        }
        expectError(AppError.INVOICE_NOT_FOUND) {
            repo.updateInvoice(99_999, InvoiceEditInput(day, day + 14, AppLanguage.ENGLISH, 1000))
        }
        repo.updateInvoice(draft, InvoiceEditInput(day, day + 14, AppLanguage.ENGLISH, 7000))
        assertEquals(7000L, repo.dao.getInvoice(draft)!!.totalMinor)
        assertEquals(5000L, repo.dao.getInvoice(second)!!.totalMinor)
        expectError(AppError.AMOUNT_EXCEEDS_UNBILLED) {
            repo.updateInvoice(second, InvoiceEditInput(day, day + 14, AppLanguage.ENGLISH, 5001))
        }
    }

    @Test
    fun settingsChanges_currencyLockedOnlyWhenRecordsExist_andResetRules() = runBlocking {
        // With no financial records, currency can still be changed before the first job.
        repo.saveSettings(repo.getSettingsOrDefault().copy(currency = "NOK"))
        assertEquals("NOK", repo.dao.getSettings()!!.currency)
        val client = newClient()
        val jobId = saveJob(client, workers = listOf(JobWorkerInput(ownerId(), BigDecimal("100"))))
        assertEquals("NOK", repo.dao.getJob(jobId)!!.currency)
        expectError(AppError.CURRENCY_LOCKED) { repo.saveSettings(repo.getSettingsOrDefault().copy(currency = "GBP")) }

        // Business defaults validate input.
        expectError(AppError.INVALID_EMAIL) { repo.saveSettings(repo.getSettingsOrDefault().copy(email = "not-an-email")) }
        expectError(AppError.INVALID_SETTINGS) { repo.saveSettings(repo.getSettingsOrDefault().copy(defaultPaymentMethod = "CRYPTO")) }
        expectError(AppError.INVALID_SETTINGS) { repo.saveSettings(repo.getSettingsOrDefault().copy(dateFormat = "NOPE")) }
        expectError(AppError.INVALID_WORKER_DEFAULT_PERCENTAGE) {
            repo.saveWorker(WorkerInput(name = "X", defaultPercentage = BigDecimal("101")), null)
        }
        expectError(AppError.INVALID_WORKER_DEFAULT_PERCENTAGE) {
            repo.saveWorker(WorkerInput(name = "X", defaultPercentage = BigDecimal("-1")), null)
        }
        expectError(AppError.NAME_REQUIRED) { repo.saveClient(ClientInput(name = " "), null) }
        expectError(AppError.INVALID_EMAIL) { repo.saveClient(ClientInput(name = "A", email = "bad"), null) }
    }
}
