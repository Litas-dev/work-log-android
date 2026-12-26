package com.worklog.app.domain.model

data class WorkerEarningTotal(
    val key: String,
    val workerName: String,
    val isOwner: Boolean,
    val totalMinor: Long,
    val jobCount: Int,
)

data class ClientEarningTotal(
    val clientId: Long?,
    val clientName: String,
    val totalMinor: Long,
)

data class MonthEarningTotal(
    val year: Int,
    val month: Int,
    val totalMinor: Long,
)

data class JobEarningTotal(
    val jobId: Long,
    val jobDateEpochDay: Long,
    val clientName: String,
    val description: String,
    val totalMinor: Long,
    val myEarningsMinor: Long,
)

data class EarningsReport(
    val range: DateRange,
    val currency: String,
    val jobsCount: Int,
    val totalGeneratedMinor: Long,
    val myEarningsMinor: Long,
    val colleagueEarningsMinor: Long,
    val workers: List<WorkerEarningTotal>,
    val byClient: List<ClientEarningTotal>,
    val byMonth: List<MonthEarningTotal>,
    val byJob: List<JobEarningTotal>,
    /** VAT included in the totals above. It belongs to the tax office, not to the workers. */
    val vatMinor: Long = 0L,
    /** Distance driven for the jobs in the report, in [distanceUnit]. */
    val distance: Double = 0.0,
    val distanceUnit: String = "MI",
    /** Tax-free mileage allowance: distance × rate per mile or km. */
    val mileageAllowanceMinor: Long = 0L,
)

data class JobItem(
    val job: com.worklog.app.data.database.JobEntity,
    val client: com.worklog.app.data.database.ClientEntity?,
    val workers: List<com.worklog.app.data.database.JobWorkerEntity>,
    val payments: List<com.worklog.app.data.database.PaymentEntity>,
    val paymentSummary: PaymentSummary,
    val invoiceCount: Int,
    val billedMinor: Long,
) {
    val unbilledMinor: Long get() = (job.totalMinor - billedMinor).coerceAtLeast(0L)
    val currency: String get() = job.currency
}

data class InvoiceItem(
    val invoice: com.worklog.app.data.database.InvoiceEntity,
    val items: List<com.worklog.app.data.database.InvoiceItemEntity>,
    val payments: List<com.worklog.app.data.database.PaymentEntity>,
    val financials: InvoiceFinancials,
) {
    val currency: String get() = invoice.currency

    /** True if this invoice is for [jobId], also when it covers several jobs. */
    fun coversJob(jobId: Long): Boolean = invoice.jobId == jobId || items.any { it.jobId == jobId }

    /** Jobs on this invoice (one job, or several for a combined invoice). */
    val jobIds: List<Long> get() = invoice.jobId?.let { listOf(it) } ?: items.mapNotNull { it.jobId }.distinct()
}
