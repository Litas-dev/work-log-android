package com.worklog.app.domain

import com.worklog.app.data.database.ClientEntity
import com.worklog.app.data.database.InvoiceEntity
import com.worklog.app.data.database.JobEntity
import com.worklog.app.domain.model.InvoiceBaseStatus
import com.worklog.app.domain.model.InvoiceDisplayStatus
import com.worklog.app.domain.model.InvoiceFinancials
import com.worklog.app.domain.model.InvoiceItem
import com.worklog.app.domain.model.JobItem
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.PaymentStatus
import com.worklog.app.domain.model.PaymentSummary
import com.worklog.app.domain.usecase.JobSuggestions
import com.worklog.app.domain.usecase.NextStepKind
import com.worklog.app.domain.usecase.NextSteps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartHelpersTest {
    private val today = 20_000L

    private fun job(
        id: Long,
        owed: Long = 0,
        status: JobStatus = JobStatus.COMPLETED,
        day: Long = today,
        clientId: Long = 1,
        description: String = "Job $id",
        rate: Long = 3000,
    ) = JobItem(
        job = JobEntity(
            id = id, jobDate = day, clientId = clientId, description = description, workedWith = "ALONE", hours = 1.0,
            hourlyRateMinor = rate, status = status.name, currency = "GBP", totalMinor = 10_000, splitBaseMinor = 10_000,
        ),
        client = ClientEntity(id = clientId, name = "Client $clientId"),
        workers = emptyList(),
        payments = emptyList(),
        paymentSummary = PaymentSummary(10_000, 10_000 - owed, owed, 0, if (owed > 0) PaymentStatus.UNPAID else PaymentStatus.FULLY_PAID),
        invoiceCount = 0,
        billedMinor = 0,
    )

    private fun invoice(id: Long, jobId: Long, base: InvoiceBaseStatus, balance: Long, due: Long) = InvoiceItem(
        invoice = InvoiceEntity(
            id = id, jobId = jobId, clientId = 1, invoiceNumber = "INV-$id", invoiceDate = today - 30, dueDate = due,
            language = "en", currency = "GBP", baseStatus = base.name, sellerName = "Me", clientName = "Client 1",
            jobDescription = "Job", totalMinor = 10_000,
        ),
        items = emptyList(),
        payments = emptyList(),
        financials = InvoiceFinancials(
            10_000, 10_000 - balance, balance, 0, PaymentStatus.UNPAID, InvoiceDisplayStatus.READY, due < today,
        ),
    )

    @Test
    fun mostUrgentStepComesFirstAndEachJobAppearsOnce() {
        val steps = NextSteps.build(
            jobs = listOf(
                job(1, owed = 10_000), job(2, owed = 10_000), job(3, owed = 4_000), job(4, owed = 0),
                job(5, status = JobStatus.SCHEDULED, day = today - 1), job(6, status = JobStatus.SCHEDULED, day = today + 1),
            ),
            invoices = listOf(
                invoice(11, jobId = 1, base = InvoiceBaseStatus.READY, balance = 10_000, due = today + 5),
                invoice(12, jobId = 2, base = InvoiceBaseStatus.SENT, balance = 10_000, due = today - 1),
            ),
            businessName = "",
            today = today,
        )
        assertEquals(
            listOf(
                NextStepKind.INVOICE_OVERDUE to 12L, NextStepKind.SEND_INVOICE to 11L, NextStepKind.JOB_UNPAID to 3L,
                NextStepKind.FINISH_JOB to 5L, NextStepKind.BUSINESS_DETAILS to 0L,
            ),
            steps.map { it.kind to it.targetId },
        )
        assertEquals(4_000L, steps[2].amountMinor)
        assertEquals(steps.size, steps.map { it.key }.toSet().size)
    }

    @Test
    fun nothingToDoWhenEverythingIsPaidOrWaiting() {
        val sentAndNotDue = invoice(1, jobId = 1, base = InvoiceBaseStatus.SENT, balance = 10_000, due = today)
        val paidButOld = invoice(2, jobId = 2, base = InvoiceBaseStatus.SENT, balance = 0, due = today - 9)
        assertTrue(NextSteps.build(listOf(job(1, owed = 10_000), job(2)), listOf(sentAndNotDue, paidButOld), "Me", today).isEmpty())
        assertTrue(NextSteps.build(emptyList(), emptyList(), "", today).isEmpty())
    }

    @Test
    fun overdueDraftIsStillAnInvoiceToSend() {
        val draft = invoice(1, jobId = 1, base = InvoiceBaseStatus.DRAFT, balance = 10_000, due = today - 3)
        assertEquals(listOf(NextStepKind.SEND_INVOICE), NextSteps.build(listOf(job(1, owed = 10_000)), listOf(draft), "Me", today).map { it.kind })
    }

    @Test
    fun suggestionsUseOnlyThisClientNewestFirstWithoutRepeats() {
        val jobs = listOf(
            job(1, day = today - 3, description = "Clean kitchen", rate = 2000),
            job(2, day = today - 1, description = "clean kitchen ", rate = 2500),
            job(3, day = today - 2, description = "Windows"),
            job(4, clientId = 2, description = "Secret work"),
        )
        val result = JobSuggestions.forClient(jobs, 1)
        assertEquals(listOf("clean kitchen", "Windows"), result.map { it.description })
        assertEquals(2500L, result.first().hourlyRateMinor)
        assertTrue(JobSuggestions.forClient(jobs, null).isEmpty())
    }

    @Test
    fun rateComesFromClientThenLatestJobThenDefault() {
        val jobs = listOf(job(1, day = today - 1, rate = 2500), job(2, day = today - 5, rate = 1000))
        assertEquals(4000L, JobSuggestions.rateFor(jobs, 1, 4000, 1500))
        assertEquals(2500L, JobSuggestions.rateFor(jobs, 1, null, 1500))
        assertEquals(1500L, JobSuggestions.rateFor(jobs, 9, null, 1500))
        assertNull(JobSuggestions.rateFor(jobs, null, null, 0))
    }
}
