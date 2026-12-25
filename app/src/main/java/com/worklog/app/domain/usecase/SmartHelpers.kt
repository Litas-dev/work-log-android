package com.worklog.app.domain.usecase

import com.worklog.app.domain.model.InvoiceBaseStatus
import com.worklog.app.domain.model.InvoiceItem
import com.worklog.app.domain.model.JobItem
import com.worklog.app.domain.model.JobStatus

enum class NextStepKind { INVOICE_OVERDUE, SEND_INVOICE, JOB_UNPAID, FINISH_JOB, BUSINESS_DETAILS }

/** One thing the user should do next. [targetId] is an invoice id or a job id, depending on [kind]. */
data class NextStep(
    val kind: NextStepKind,
    val targetId: Long = 0,
    val clientName: String = "",
    val detail: String = "",
    val amountMinor: Long = 0,
    val currency: String = "",
    val day: Long = 0,
) {
    val key: String get() = "$kind:$targetId"
}

/**
 * Finds what needs attention, most urgent first. It only reads local records.
 * A job appears at most once: its overdue or unsent invoice replaces the plain "not paid" step.
 */
object NextSteps {
    fun build(jobs: List<JobItem>, invoices: List<InvoiceItem>, businessName: String, today: Long): List<NextStep> {
        val open = invoices.filter { it.financials.balanceMinor > 0 }
        val (drafts, issued) = open.partition { it.invoice.baseStatus == InvoiceBaseStatus.DRAFT.name }
        val overdue = issued.filter { it.invoice.dueDate < today }
        val unsent = (issued - overdue.toSet()).filter { it.invoice.baseStatus == InvoiceBaseStatus.READY.name } + drafts
        val steps = mutableListOf<NextStep>()
        overdue.sortedBy { it.invoice.dueDate }.mapTo(steps) { it.toStep(NextStepKind.INVOICE_OVERDUE) }
        unsent.sortedBy { it.invoice.invoiceDate }.mapTo(steps) { it.toStep(NextStepKind.SEND_INVOICE) }

        val invoicedJobs = open.mapNotNull { it.invoice.jobId }.toSet()
        jobs.filter {
            it.job.status == JobStatus.COMPLETED.name &&
                it.paymentSummary.outstandingMinor > 0 &&
                it.job.id !in invoicedJobs
        }.sortedBy { it.job.jobDate }.mapTo(steps) {
            it.toStep(NextStepKind.JOB_UNPAID, it.paymentSummary.outstandingMinor)
        }
        jobs.filter {
            (it.job.status == JobStatus.SCHEDULED.name || it.job.status == JobStatus.IN_PROGRESS.name) &&
                it.job.jobDate < today
        }.sortedBy { it.job.jobDate }.mapTo(steps) { it.toStep(NextStepKind.FINISH_JOB, it.job.totalMinor) }

        if (businessName.isBlank() && jobs.isNotEmpty()) steps += NextStep(NextStepKind.BUSINESS_DETAILS)
        return steps
    }

    private fun InvoiceItem.toStep(kind: NextStepKind) = NextStep(
        kind = kind,
        targetId = invoice.id,
        clientName = invoice.clientName.ifBlank { invoice.clientCompanyName },
        detail = invoice.invoiceNumber,
        amountMinor = financials.balanceMinor,
        currency = invoice.currency,
        day = invoice.dueDate,
    )

    private fun JobItem.toStep(kind: NextStepKind, amount: Long) = NextStep(
        kind = kind,
        targetId = job.id,
        clientName = client?.name.orEmpty(),
        detail = job.description,
        amountMinor = amount,
        currency = job.currency,
        day = job.jobDate,
    )
}

/** Values from an earlier job that can fill a new job form with one tap. */
data class JobSuggestion(val description: String, val hourlyRateMinor: Long, val address: String)

object JobSuggestions {
    /** Newest different descriptions for this client. Other clients are never mixed in. */
    fun forClient(jobs: List<JobItem>, clientId: Long?, limit: Int = 4): List<JobSuggestion> {
        if (clientId == null) return emptyList()
        return newestFirst(jobs, clientId)
            .distinctBy { it.job.description.trim().lowercase() }
            .take(limit)
            .map { JobSuggestion(it.job.description.trim(), it.job.hourlyRateMinor, it.job.address) }
    }

    /** The client's own rate, then the rate of their latest job, then the general default rate. */
    fun rateFor(jobs: List<JobItem>, clientId: Long?, clientRateMinor: Long?, defaultRateMinor: Long): Long? =
        clientRateMinor
            ?: clientId?.let { newestFirst(jobs, it).firstOrNull()?.job?.hourlyRateMinor?.takeIf { rate -> rate > 0 } }
            ?: defaultRateMinor.takeIf { it > 0 }

    private fun newestFirst(jobs: List<JobItem>, clientId: Long): List<JobItem> = jobs
        .filter { it.job.clientId == clientId && it.job.description.isNotBlank() }
        .sortedWith(compareByDescending<JobItem> { it.job.jobDate }.thenByDescending { it.job.id })
}
