package com.worklog.app.data.repository

import androidx.room.withTransaction
import com.worklog.app.data.database.BusinessSettingsEntity
import com.worklog.app.data.database.ClientEntity
import com.worklog.app.data.database.InvoiceEntity
import com.worklog.app.data.database.InvoiceItemEntity
import com.worklog.app.data.database.JobEntity
import com.worklog.app.data.database.JobInvoiceTotals
import com.worklog.app.data.database.JobPhotoEntity
import com.worklog.app.data.database.JobSeriesEntity
import com.worklog.app.data.database.JobWorkerEntity
import com.worklog.app.data.database.PaymentEntity
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.database.WorkerEntity
import com.worklog.app.domain.calculator.FinancialCalculator
import com.worklog.app.domain.calculator.PercentageError
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.AppException
import com.worklog.app.domain.model.AppLanguage
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.DateRangeFilter
import com.worklog.app.domain.model.InvoiceBaseStatus
import com.worklog.app.domain.model.InvoiceItem
import com.worklog.app.domain.model.JobItem
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.PaymentMethod
import com.worklog.app.domain.model.RepeatRule
import com.worklog.app.domain.model.SUPPORTED_CURRENCIES
import com.worklog.app.domain.model.WorkedWith
import com.worklog.app.domain.model.asInvoiceBaseStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.math.BigDecimal
import java.time.LocalDate

data class InvoicePaymentReminder(
    val invoice: InvoiceEntity,
    val balanceMinor: Long,
    val daysUntilDue: Long,
)

private const val REMINDER_DAYS_BEFORE = 3

/**
 * Single offline source of truth. All multi-row financial operations run in Room transactions
 * so a failure can never leave a job, invoice and payment in a half-written state.
 */
class WorkLogRepository(val database: WorkLogDatabase) {
    val dao = database.workLogDao()

    private val emailRegex = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    private val prefixRegex = Regex("^[A-Za-z0-9_-]{0,12}$")
    private val maxMoneyMinor = 9_000_000_000_000_000L

    private fun fail(error: AppError): Nothing = throw AppException(error)

    private fun validEpochDay(day: Long): Boolean = day in 0..DateRangeFilter.MAX_EPOCH_DAY

    // ---------------------------------------------------------------------
    // Initialisation and flows
    // ---------------------------------------------------------------------

    suspend fun initialize() = database.withTransaction {
        if (dao.getSettings() == null) dao.upsertSettings(BusinessSettingsEntity())
        if (dao.getOwnerWorker() == null) {
            val now = System.currentTimeMillis()
            dao.insertWorker(WorkerEntity(name = "Me", isOwner = true, createdAt = now, updatedAt = now))
        }
    }

    suspend fun getSettingsOrDefault(): BusinessSettingsEntity = dao.getSettings() ?: BusinessSettingsEntity()

    fun observeSettings(): Flow<BusinessSettingsEntity> = dao.observeSettings().map { it ?: BusinessSettingsEntity() }

    fun observeClients(): Flow<List<ClientEntity>> = dao.observeClients()

    fun observeClient(id: Long): Flow<ClientEntity?> = dao.observeClient(id)

    fun observeWorkers(): Flow<List<WorkerEntity>> = dao.observeWorkers()

    fun observeWorker(id: Long): Flow<WorkerEntity?> = dao.observeWorker(id)

    fun observePayments(): Flow<List<PaymentEntity>> = dao.observePayments()

    fun observeJobItems(): Flow<List<JobItem>> =
        combine(dao.observeJobs(), dao.observeClients(), dao.observeInvoices()) { jobs, clients, invoices ->
            val clientById = clients.associateBy { it.id }
            val jobTotals = jobs.associate { it.job.id to it.job.totalMinor }
            // One-job invoices bill their own amount. Invoices for several jobs bill each job in full.
            val billedRows = invoices.flatMap { details ->
                val single = details.invoice.jobId
                if (single != null) {
                    listOf(single to details.invoice.totalMinor)
                } else {
                    details.items.mapNotNull { it.jobId }.distinct().map { id -> id to (jobTotals[id] ?: 0L) }
                }
            }
            val invoiceTotals = billedRows
                .groupBy({ it.first }, { it.second })
                .map { (jobId, amounts) -> JobInvoiceTotals(jobId, amounts.size, amounts.sum()) }
                .associateBy { it.jobId }
            jobs.map { record ->
                val totals = invoiceTotals[record.job.id]
                val orderedWorkers = record.workers.sortedWith(compareBy<JobWorkerEntity> { it.sortOrder }.thenBy { it.id })
                val orderedPayments = record.payments.sortedWith(compareBy<PaymentEntity> { it.date }.thenBy { it.id })
                JobItem(
                    job = record.job,
                    client = record.job.clientId?.let { clientById[it] },
                    workers = orderedWorkers,
                    payments = orderedPayments,
                    paymentSummary = FinancialCalculator.paymentSummary(
                        record.job.totalMinor,
                        orderedPayments.sumOf { it.amountMinor },
                    ),
                    invoiceCount = totals?.invoiceCount ?: 0,
                    billedMinor = totals?.billedMinor ?: 0L,
                )
            }
        }

    fun observeInvoiceItems(): Flow<List<InvoiceItem>> = dao.observeInvoices().map { rows ->
        val today = LocalDate.now().toEpochDay()
        rows.map { details ->
            val inv = details.invoice
            val orderedItems = details.items.sortedWith(compareBy<InvoiceItemEntity> { it.sortOrder }.thenBy { it.id })
            val orderedPayments = details.payments.sortedWith(compareBy<PaymentEntity> { it.date }.thenBy { it.id })
            InvoiceItem(
                invoice = inv,
                items = orderedItems,
                payments = orderedPayments,
                financials = FinancialCalculator.invoiceFinancials(
                    totalMinor = inv.totalMinor,
                    paidMinor = orderedPayments.sumOf { it.amountMinor },
                    baseStatus = inv.baseStatus.asInvoiceBaseStatus(),
                    dueDateEpochDay = inv.dueDate,
                    todayEpochDay = today,
                ),
            )
        }
    }

    // ---------------------------------------------------------------------
    // Clients
    // ---------------------------------------------------------------------

    suspend fun saveClient(input: ClientInput, clientId: Long?): Long = database.withTransaction {
        val name = input.name.trim()
        if (name.isEmpty()) fail(AppError.NAME_REQUIRED)
        val email = input.email.trim()
        if (email.isNotEmpty() && !emailRegex.matches(email)) fail(AppError.INVALID_EMAIL)
        val defaultRate = input.defaultHourlyRateMinor
        if (defaultRate != null && (defaultRate < 0 || defaultRate > maxMoneyMinor)) fail(AppError.INVALID_RATE)
        val now = System.currentTimeMillis()
        if (clientId == null) {
            dao.insertClient(
                ClientEntity(
                    name = name,
                    companyName = input.companyName.trim(),
                    contactPerson = input.contactPerson.trim(),
                    email = email,
                    phone = input.phone.trim(),
                    billingAddress = input.billingAddress.trim(),
                    orgNumber = input.orgNumber.trim(),
                    defaultHourlyRateMinor = defaultRate,
                    notes = input.notes.trim(),
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        } else {
            val existing = dao.getClient(clientId) ?: fail(AppError.CLIENT_NOT_FOUND)
            dao.updateClient(
                existing.copy(
                    name = name,
                    companyName = input.companyName.trim(),
                    contactPerson = input.contactPerson.trim(),
                    email = email,
                    phone = input.phone.trim(),
                    billingAddress = input.billingAddress.trim(),
                    orgNumber = input.orgNumber.trim(),
                    defaultHourlyRateMinor = defaultRate,
                    notes = input.notes.trim(),
                    updatedAt = now,
                ),
            )
            clientId
        }
    }

    suspend fun setClientArchived(clientId: Long, archived: Boolean) = database.withTransaction {
        val existing = dao.getClient(clientId) ?: fail(AppError.CLIENT_NOT_FOUND)
        dao.updateClient(existing.copy(archived = archived, updatedAt = System.currentTimeMillis()))
    }

    suspend fun deleteClient(clientId: Long) = database.withTransaction {
        val existing = dao.getClient(clientId) ?: fail(AppError.CLIENT_NOT_FOUND)
        if (dao.countJobsForClient(clientId) > 0 || dao.countInvoicesForClient(clientId) > 0) {
            fail(AppError.CLIENT_HAS_RECORDS)
        }
        dao.deleteClient(existing)
    }

    // ---------------------------------------------------------------------
    // Workers
    // ---------------------------------------------------------------------

    suspend fun saveWorker(input: WorkerInput, workerId: Long?): Long = database.withTransaction {
        val name = input.name.trim()
        if (name.isEmpty()) fail(AppError.NAME_REQUIRED)
        val pct = input.defaultPercentage
        if (pct != null && (pct < BigDecimal.ZERO || pct > BigDecimal("100"))) {
            fail(AppError.INVALID_WORKER_DEFAULT_PERCENTAGE)
        }
        val now = System.currentTimeMillis()
        if (workerId == null) {
            dao.insertWorker(
                WorkerEntity(
                    name = name,
                    contact = input.contact.trim(),
                    defaultPercentage = pct?.toDouble(),
                    notes = input.notes.trim(),
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        } else {
            val existing = dao.getWorker(workerId) ?: fail(AppError.WORKER_NOT_FOUND)
            if (existing.isOwner) fail(AppError.WORKER_NOT_FOUND)
            dao.updateWorker(
                existing.copy(
                    name = name,
                    contact = input.contact.trim(),
                    defaultPercentage = pct?.toDouble(),
                    notes = input.notes.trim(),
                    updatedAt = now,
                ),
            )
            workerId
        }
    }

    suspend fun setWorkerArchived(workerId: Long, archived: Boolean) = database.withTransaction {
        val existing = dao.getWorker(workerId) ?: fail(AppError.WORKER_NOT_FOUND)
        if (existing.isOwner) fail(AppError.WORKER_NOT_FOUND)
        dao.updateWorker(existing.copy(archived = archived, updatedAt = System.currentTimeMillis()))
    }

    suspend fun deleteWorker(workerId: Long) = database.withTransaction {
        val existing = dao.getWorker(workerId) ?: fail(AppError.WORKER_NOT_FOUND)
        if (existing.isOwner || dao.countAllocationsForWorker(workerId) > 0) fail(AppError.WORKER_HAS_RECORDS)
        dao.deleteWorker(existing)
    }

    // ---------------------------------------------------------------------
    // Jobs and earnings split
    // ---------------------------------------------------------------------

    suspend fun saveJob(input: JobInput, jobId: Long?): Long = database.withTransaction {
        if (!validEpochDay(input.jobDate)) fail(AppError.INVALID_DATE)
        val clientId = input.clientId ?: fail(AppError.CLIENT_REQUIRED)
        dao.getClient(clientId) ?: fail(AppError.CLIENT_REQUIRED)
        val description = input.description.trim()
        if (description.isEmpty()) fail(AppError.DESCRIPTION_REQUIRED)
        if (input.hours <= BigDecimal.ZERO || input.hours > BigDecimal("100000")) fail(AppError.INVALID_HOURS)
        if (input.hourlyRateMinor < 0 || input.hourlyRateMinor > maxMoneyMinor) fail(AppError.INVALID_RATE)
        if (input.additionalExpensesMinor < 0 || input.additionalExpensesMinor > maxMoneyMinor) {
            fail(AppError.INVALID_EXPENSES)
        }
        if (!input.distance.isFinite() || input.distance < 0.0 || input.distance > 100_000.0) fail(AppError.INVALID_DISTANCE)
        val existing = jobId?.let { dao.getJob(it) ?: fail(AppError.JOB_NOT_FOUND) }
        if (existing != null && existing.status == JobStatus.COMPLETED.name && input.status != JobStatus.COMPLETED) {
            val hasPayments = dao.getPaymentsForJobNow(existing.id).isNotEmpty()
            val hasInvoices = dao.getInvoicesForJob(existing.id).isNotEmpty()
            if (hasPayments || hasInvoices) fail(AppError.JOB_HAS_FINANCIAL_RECORDS)
        }
        if (input.workers.isEmpty()) fail(AppError.NO_WORKERS)
        if (input.workers.map { it.workerId }.distinct().size != input.workers.size) fail(AppError.DUPLICATE_WORKER)
        val percentages = input.workers.map { it.percentage }
        when (FinancialCalculator.validatePercentages(percentages)) {
            PercentageError.NONE -> Unit
            PercentageError.EMPTY -> fail(AppError.NO_WORKERS)
            PercentageError.NEGATIVE, PercentageError.EXCEEDS_100 -> fail(AppError.INVALID_PERCENTAGE)
            PercentageError.NOT_100 -> fail(AppError.PERCENTAGES_NOT_100)
        }
        val net = FinancialCalculator.calculateJobTotalMinor(input.hours, input.hourlyRateMinor, input.additionalExpensesMinor)
        if (net <= 0) fail(AppError.JOB_TOTAL_ZERO)
        if (net > maxMoneyMinor / 2) fail(AppError.INVALID_RATE)
        val settings = getSettingsOrDefault()
        // VAT is added on top of the net value. It is never split between workers.
        val vatRate = when {
            !input.addVat -> 0.0
            existing != null && existing.vatRatePercent > 0.0 -> existing.vatRatePercent
            settings.vatRegistered -> settings.vatRatePercent
            else -> 0.0
        }
        val vat = FinancialCalculator.vatMinor(net, vatRate)
        val total = net + vat
        val splitBase = FinancialCalculator.splitBaseMinor(net, input.additionalExpensesMinor, input.includeExpensesInSplit)
        val shares = FinancialCalculator.allocateEarnings(splitBase, percentages)
        val now = System.currentTimeMillis()

        var newId: Long
        if (existing == null) {
            newId = dao.insertJob(
                JobEntity(
                    jobDate = input.jobDate,
                    clientId = clientId,
                    address = input.address.trim(),
                    description = description,
                    workedWith = input.workedWith.name,
                    hours = input.hours.toDouble(),
                    hourlyRateMinor = input.hourlyRateMinor,
                    additionalExpensesMinor = input.additionalExpensesMinor,
                    notes = input.notes.trim(),
                    status = input.status.name,
                    currency = settings.currency,
                    includeExpensesInSplit = input.includeExpensesInSplit,
                    totalMinor = total,
                    splitBaseMinor = splitBase,
                    createdAt = now,
                    updatedAt = now,
                    distance = input.distance,
                    vatRatePercent = vatRate,
                    vatMinor = vat,
                ),
            )
        } else {
            newId = existing.id
            dao.updateJob(
                existing.copy(
                    jobDate = input.jobDate,
                    clientId = clientId,
                    address = input.address.trim(),
                    description = description,
                    workedWith = input.workedWith.name,
                    hours = input.hours.toDouble(),
                    hourlyRateMinor = input.hourlyRateMinor,
                    additionalExpensesMinor = input.additionalExpensesMinor,
                    notes = input.notes.trim(),
                    status = input.status.name,
                    // Existing transactions keep their original currency.
                    currency = existing.currency,
                    includeExpensesInSplit = input.includeExpensesInSplit,
                    totalMinor = total,
                    splitBaseMinor = splitBase,
                    updatedAt = now,
                    distance = input.distance,
                    vatRatePercent = vatRate,
                    vatMinor = vat,
                ),
            )
            dao.deleteJobWorkers(existing.id)
        }

        val allocations = input.workers.mapIndexed { index, row ->
            val worker = dao.getWorker(row.workerId) ?: fail(AppError.WORKER_NOT_FOUND)
            val snapshotName = if (worker.isOwner) {
                settings.ownerName.trim().ifBlank { worker.name.trim() }
            } else {
                worker.name.trim()
            }
            if (snapshotName.isBlank()) fail(AppError.WORKER_NOT_SELECTED)
            JobWorkerEntity(
                jobId = newId,
                workerId = worker.id,
                workerName = snapshotName,
                percentage = row.percentage.toDouble(),
                earningsMinor = shares[index],
                isOwner = worker.isOwner,
                sortOrder = index,
            )
        }
        dao.insertJobWorkers(allocations)
        applyRepeat(newId, input.repeat)
        newId
    }

    // ---------------------------------------------------------------------
    // Repeating jobs
    // ---------------------------------------------------------------------

    /** How far ahead repeating jobs are created, in days. */
    private val repeatHorizonDays = 14L

    fun observeSeries(): Flow<List<JobSeriesEntity>> = dao.observeSeries()

    /**
     * Starts, changes or stops the repeat rule of the series that [jobId] belongs to.
     * Changing or stopping removes later planned copies that have no payments or invoices.
     */
    private suspend fun applyRepeat(jobId: Long, rule: RepeatRule) {
        val job = dao.getJob(jobId) ?: return
        val series = job.seriesId?.let { dao.getSeries(it) }
        val currentRule = series?.let { RepeatRule.fromName(it.rule) } ?: RepeatRule.NONE
        if (rule == currentRule) {
            ensureRepeats()
            return
        }
        if (series != null) {
            removePlannedCopiesAfter(series.id, job.jobDate)
            if (rule == RepeatRule.NONE) {
                dao.deleteSeries(series.id)
                return
            }
            dao.upsertSeries(
                series.copy(rule = rule.name, nextDay = rule.nextAfter(job.jobDate, job.jobDate), anchorDay = job.jobDate),
            )
        } else {
            if (rule == RepeatRule.NONE) return
            val id = java.util.UUID.randomUUID().toString()
            dao.updateJob(job.copy(seriesId = id))
            dao.upsertSeries(JobSeriesEntity(id = id, rule = rule.name, nextDay = rule.nextAfter(job.jobDate, job.jobDate), anchorDay = job.jobDate))
        }
        ensureRepeats()
    }

    private suspend fun removePlannedCopiesAfter(seriesId: String, day: Long) {
        for (other in dao.getJobsInSeries(seriesId)) {
            if (other.jobDate <= day || other.status != JobStatus.SCHEDULED.name) continue
            if (dao.getPaymentsForJobNow(other.id).isNotEmpty() || dao.getInvoicesForJob(other.id).isNotEmpty()) continue
            deletePhotoFilesFor(other.id)
            dao.deleteJob(other)
        }
    }

    /** Stops a repeating job. Planned copies after [jobId] that have no payments or invoices are removed. */
    suspend fun stopRepeating(jobId: Long) = database.withTransaction {
        applyRepeat(jobId, RepeatRule.NONE)
    }

    /**
     * Creates the planned copies of repeating jobs up to two weeks ahead. Missed dates in the
     * past are skipped, so a user who opens the app after a long break does not get old jobs.
     */
    suspend fun ensureRepeats(today: Long = LocalDate.now().toEpochDay()): Int = database.withTransaction {
        var created = 0
        val horizon = today + repeatHorizonDays
        for (series in dao.getAllSeries()) {
            val rule = RepeatRule.fromName(series.rule)
            val jobs = dao.getJobsInSeries(series.id)
            val template = jobs.maxWithOrNull(compareBy<JobEntity> { it.jobDate }.thenBy { it.id })
            if (rule == RepeatRule.NONE || template == null) {
                dao.deleteSeries(series.id)
                continue
            }
            val workers = dao.getJobWorkers(template.id)
            var next = series.nextDay
            var guard = 0
            while (next <= horizon && guard < 400) {
                guard += 1
                if (next >= today && jobs.none { it.jobDate == next }) {
                    val now = System.currentTimeMillis()
                    val copyId = dao.insertJob(
                        template.copy(id = 0, jobDate = next, status = JobStatus.SCHEDULED.name, createdAt = now, updatedAt = now, teamJobId = null),
                    )
                    val rows = workers.map { row ->
                        val stillExists = row.workerId?.let { dao.getWorker(it) } != null
                        row.copy(id = 0, jobId = copyId, workerId = if (stillExists) row.workerId else null)
                    }
                    if (rows.isNotEmpty()) dao.insertJobWorkers(rows)
                    created += 1
                }
                next = rule.nextAfter(next, series.anchorDay)
            }
            if (next != series.nextDay) dao.upsertSeries(series.copy(nextDay = next))
        }
        created
    }

    suspend fun updateJobStatus(jobId: Long, status: JobStatus) = database.withTransaction {
        val existing = dao.getJob(jobId) ?: fail(AppError.JOB_NOT_FOUND)
        if (existing.status == JobStatus.COMPLETED.name && status != JobStatus.COMPLETED) {
            if (dao.getInvoicesForJob(jobId).isNotEmpty() || dao.getPaymentsForJobNow(jobId).isNotEmpty()) {
                fail(AppError.JOB_HAS_FINANCIAL_RECORDS)
            }
        }
        dao.updateJob(existing.copy(status = status.name, updatedAt = System.currentTimeMillis()))
    }

    suspend fun duplicateJob(jobId: Long): Long = database.withTransaction {
        val source = dao.getJob(jobId) ?: fail(AppError.JOB_NOT_FOUND)
        val now = System.currentTimeMillis()
        val copy = source.copy(
            id = 0,
            jobDate = LocalDate.now().toEpochDay(),
            status = JobStatus.SCHEDULED.name,
            createdAt = now,
            updatedAt = now,
            seriesId = null,
            teamJobId = null,
        )
        val newId = dao.insertJob(copy)
        val workers = dao.getJobWorkers(jobId).map { row ->
            val stillExists = row.workerId?.let { dao.getWorker(it) } != null
            row.copy(id = 0, jobId = newId, workerId = if (stillExists) row.workerId else null)
        }
        if (workers.isNotEmpty()) dao.insertJobWorkers(workers)
        newId
    }

    suspend fun deleteJob(jobId: Long) = database.withTransaction {
        val existing = dao.getJob(jobId) ?: fail(AppError.JOB_NOT_FOUND)
        if (dao.getInvoicesForJob(jobId).isNotEmpty() || dao.getPaymentsForJobNow(jobId).isNotEmpty()) {
            fail(AppError.JOB_HAS_FINANCIAL_RECORDS)
        }
        deletePhotoFilesFor(existing.id)
        dao.deleteJob(existing)
        existing.seriesId?.let { seriesId ->
            if (dao.getJobsInSeries(seriesId).isEmpty()) dao.deleteSeries(seriesId)
        }
    }

    // ---------------------------------------------------------------------
    // Payments
    // ---------------------------------------------------------------------

    suspend fun savePayment(input: PaymentInput, paymentId: Long? = null, allowDuplicate: Boolean = false): Long =
        database.withTransaction {
            val existing = paymentId?.let { dao.getPayment(it) ?: fail(AppError.PAYMENT_NOT_FOUND) }
            if (existing != null && existing.jobId != input.jobId) fail(AppError.INVALID_PAYMENT_INVOICE)
            val jobId = existing?.jobId ?: input.jobId
            val job = dao.getJob(jobId) ?: fail(AppError.JOB_NOT_FOUND)
            if (job.status != JobStatus.COMPLETED.name) fail(AppError.JOB_NOT_COMPLETED)
            if (input.amountMinor <= 0 || input.amountMinor > maxMoneyMinor) fail(AppError.INVALID_PAYMENT_AMOUNT)
            if (!validEpochDay(input.date)) fail(AppError.INVALID_DATE)
            val invoiceId = input.invoiceId
            if (invoiceId != null) {
                val invoice = dao.getInvoice(invoiceId) ?: fail(AppError.INVALID_PAYMENT_INVOICE)
                if (invoice.jobId != jobId && jobId !in dao.getJobIdsForInvoice(invoiceId)) {
                    fail(AppError.INVALID_PAYMENT_INVOICE)
                }
            }
            val reference = input.reference.trim()
            val duplicate = dao.findDuplicatePayment(jobId, input.date, input.amountMinor, input.method.name, reference)
            if (!allowDuplicate && duplicate != null && duplicate.id != existing?.id) fail(AppError.DUPLICATE_PAYMENT)
            val now = System.currentTimeMillis()
            if (existing == null) {
                dao.insertPayment(
                    PaymentEntity(
                        jobId = jobId,
                        invoiceId = invoiceId,
                        date = input.date,
                        amountMinor = input.amountMinor,
                        currency = job.currency,
                        method = input.method.name,
                        reference = reference,
                        notes = input.notes.trim(),
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            } else {
                dao.updatePayment(
                    existing.copy(
                        jobId = jobId,
                        invoiceId = invoiceId,
                        date = input.date,
                        amountMinor = input.amountMinor,
                        currency = job.currency,
                        method = input.method.name,
                        reference = reference,
                        notes = input.notes.trim(),
                        updatedAt = now,
                    ),
                )
                existing.id
            }
        }

    suspend fun deletePayment(paymentId: Long) = database.withTransaction {
        val existing = dao.getPayment(paymentId) ?: fail(AppError.PAYMENT_NOT_FOUND)
        dao.deletePayment(existing)
    }

    // ---------------------------------------------------------------------
    // Invoices
    // ---------------------------------------------------------------------

    suspend fun createInvoice(input: InvoiceInput): Long = database.withTransaction {
        if (!validEpochDay(input.invoiceDate) || !validEpochDay(input.dueDate)) fail(AppError.INVALID_DATE)
        if (input.dueDate < input.invoiceDate) fail(AppError.INVALID_INVOICE_DATES)
        val job = dao.getJob(input.jobId) ?: fail(AppError.JOB_NOT_FOUND)
        if (job.status != JobStatus.COMPLETED.name) fail(AppError.JOB_NOT_COMPLETED)
        if (job.totalMinor <= 0) fail(AppError.JOB_TOTAL_ZERO)
        val client = job.clientId?.let { dao.getClient(it) } ?: fail(AppError.CLIENT_REQUIRED)
        if (client.name.isBlank()) fail(AppError.CLIENT_NAME_REQUIRED)
        val settings = getSettingsOrDefault()
        if (settings.businessName.isBlank()) fail(AppError.SELLER_NAME_REQUIRED)
        val existing = dao.getInvoicesForJob(job.id)
        if (existing.isNotEmpty() && !input.allowAdditionalInvoice) fail(AppError.INVOICE_ALREADY_EXISTS)
        val alreadyBilled = existing.sumOf { it.totalMinor }
        val remaining = job.totalMinor - alreadyBilled
        if (remaining <= 0) fail(AppError.INVOICE_FULLY_BILLED)
        if (input.billingAmountMinor <= 0) fail(AppError.INVALID_INVOICE_AMOUNT)
        if (input.billingAmountMinor > remaining) fail(AppError.AMOUNT_EXCEEDS_UNBILLED)

        val (number, sequence) = nextInvoiceNumber(settings)

        val now = System.currentTimeMillis()
        val baseStatus = if (input.saveAsDraft) InvoiceBaseStatus.DRAFT else InvoiceBaseStatus.READY
        // The VAT share of this invoice. A part invoice carries the same share of VAT as the job.
        val invoiceVat = when {
            job.vatMinor <= 0 -> 0L
            input.billingAmountMinor == job.totalMinor -> job.vatMinor
            else -> BigDecimal.valueOf(input.billingAmountMinor)
                .multiply(BigDecimal.valueOf(job.vatMinor))
                .divide(BigDecimal.valueOf(job.totalMinor), 0, java.math.RoundingMode.HALF_UP)
                .longValueExact()
        }
        val invoice = InvoiceEntity(
            vatRatePercent = if (invoiceVat > 0) job.vatRatePercent else 0.0,
            vatMinor = invoiceVat,
            sellerVatNumber = if (settings.vatRegistered || invoiceVat > 0) settings.vatNumber.trim() else "",
            jobId = job.id,
            clientId = client.id,
            invoiceNumber = number,
            invoiceDate = input.invoiceDate,
            dueDate = input.dueDate,
            language = input.language.tag,
            currency = job.currency,
            baseStatus = baseStatus.name,
            sellerName = settings.businessName.trim(),
            sellerOwnerName = settings.ownerName.trim(),
            sellerAddress = settings.address.trim(),
            sellerEmail = settings.email.trim(),
            sellerPhone = settings.phone.trim(),
            sellerOrgNumber = settings.orgNumber.trim(),
            sellerBankAccount = settings.bankAccount.trim(),
            clientName = client.name.trim(),
            clientCompanyName = client.companyName.trim(),
            clientContactPerson = client.contactPerson.trim(),
            clientEmail = client.email.trim(),
            clientPhone = client.phone.trim(),
            clientBillingAddress = client.billingAddress.trim(),
            clientOrgNumber = client.orgNumber.trim(),
            jobDescription = job.description,
            jobAddress = job.address,
            totalMinor = input.billingAmountMinor,
            paymentsAtIssueMinor = if (existing.isEmpty()) {
                dao.getPaymentsForJobNow(job.id).sumOf { it.amountMinor }
            } else {
                0L
            },
            notes = input.notes.trim(),
            paymentInstructions = input.paymentInstructions.trim(),
            createdAt = now,
            updatedAt = now,
        )
        val invoiceId = dao.insertInvoice(invoice)

        val items = mutableListOf<InvoiceItemEntity>()
        if (existing.isEmpty() && input.billingAmountMinor == job.totalMinor) {
            val labourTotal = job.netMinor - job.additionalExpensesMinor
            items += InvoiceItemEntity(
                invoiceId = invoiceId,
                kind = "LABOUR",
                description = job.description,
                quantity = job.hours,
                unitRateMinor = job.hourlyRateMinor,
                totalMinor = labourTotal,
                sortOrder = 0,
            )
            if (job.additionalExpensesMinor > 0) {
                items += InvoiceItemEntity(
                    invoiceId = invoiceId,
                    kind = "EXPENSES",
                    description = "",
                    quantity = 1.0,
                    unitRateMinor = job.additionalExpensesMinor,
                    totalMinor = job.additionalExpensesMinor,
                    sortOrder = 1,
                )
            }
        } else {
            items += InvoiceItemEntity(
                invoiceId = invoiceId,
                kind = "PARTIAL",
                description = job.description,
                quantity = 1.0,
                unitRateMinor = input.billingAmountMinor - invoiceVat,
                totalMinor = input.billingAmountMinor - invoiceVat,
                sortOrder = 0,
            )
        }
        dao.insertInvoiceItems(items)

        // The first invoice for a job absorbs payments that were recorded before invoicing.
        if (existing.isEmpty()) dao.attachUnlinkedPayments(job.id, invoiceId)

        dao.upsertSettings(settings.copy(nextInvoiceNumber = sequence + 1))
        invoiceId
    }

    private suspend fun nextInvoiceNumber(settings: BusinessSettingsEntity): Pair<String, Int> {
        val usedNumbers = dao.getAllInvoiceNumbers().toSet()
        var sequence = settings.nextInvoiceNumber.coerceAtLeast(1)
        fun formatNumber(n: Int) = settings.defaultInvoicePrefix + n.toString().padStart(3, '0')
        var number = formatNumber(sequence)
        var guard = 0
        while (number in usedNumbers) {
            sequence += 1
            number = formatNumber(sequence)
            guard += 1
            if (guard > 1_000_000) fail(AppError.INVALID_SEQUENCE)
        }
        if (sequence > 999_999_999) fail(AppError.INVALID_SEQUENCE)
        return number to sequence
    }

    /**
     * Makes one invoice for several finished jobs of one client. Each job is billed in full.
     * With one job this is the same as a normal job invoice.
     */
    suspend fun createClientInvoice(input: ClientInvoiceInput): Long = database.withTransaction {
        val jobIds = input.jobIds.distinct()
        if (jobIds.isEmpty()) fail(AppError.NO_JOBS_SELECTED)
        if (!validEpochDay(input.invoiceDate) || !validEpochDay(input.dueDate)) fail(AppError.INVALID_DATE)
        if (input.dueDate < input.invoiceDate) fail(AppError.INVALID_INVOICE_DATES)
        val client = dao.getClient(input.clientId) ?: fail(AppError.CLIENT_REQUIRED)
        if (client.name.isBlank()) fail(AppError.CLIENT_NAME_REQUIRED)
        val jobs = jobIds.map { dao.getJob(it) ?: fail(AppError.JOB_NOT_FOUND) }
            .sortedWith(compareBy<JobEntity> { it.jobDate }.thenBy { it.id })
        for (job in jobs) {
            if (job.clientId != client.id || job.status != JobStatus.COMPLETED.name || job.totalMinor <= 0) {
                fail(AppError.INVOICE_JOBS_INVALID)
            }
            if (dao.getInvoicesForJob(job.id).isNotEmpty()) fail(AppError.INVOICE_JOBS_INVALID)
        }
        if (jobs.map { it.currency }.distinct().size != 1) fail(AppError.INVOICE_JOBS_INVALID)
        if (jobs.size == 1) {
            val job = jobs.single()
            return@withTransaction createInvoice(
                InvoiceInput(
                    jobId = job.id,
                    invoiceDate = input.invoiceDate,
                    dueDate = input.dueDate,
                    language = input.language,
                    billingAmountMinor = job.totalMinor,
                    notes = input.notes,
                    paymentInstructions = input.paymentInstructions,
                ),
            )
        }
        val settings = getSettingsOrDefault()
        if (settings.businessName.isBlank()) fail(AppError.SELLER_NAME_REQUIRED)
        val total = jobs.sumOf { it.totalMinor }
        if (total > maxMoneyMinor) fail(AppError.INVALID_INVOICE_AMOUNT)
        val vat = jobs.sumOf { it.vatMinor }
        // One rate is stored only when every job with VAT uses the same rate.
        val vatRate = jobs.filter { it.vatMinor > 0 }.map { it.vatRatePercent }.distinct().singleOrNull() ?: 0.0
        val locale = java.util.Locale.forLanguageTag(input.language.tag)
        val dateFormat = DateFormatOption.fromName(settings.dateFormat)
        fun day(epochDay: Long) = com.worklog.app.localisation.formatDate(epochDay, dateFormat, locale)
        val summary = jobs.map { it.description.trim() }.distinct().joinToString(", ").let {
            if (it.length > 200) it.take(197).trimEnd() + "…" else it
        }
        val sharedAddress = jobs.map { it.address.trim() }.distinct().singleOrNull().orEmpty()
        val (number, sequence) = nextInvoiceNumber(settings)
        val now = System.currentTimeMillis()
        val invoiceId = dao.insertInvoice(
            InvoiceEntity(
                jobId = null,
                clientId = client.id,
                invoiceNumber = number,
                invoiceDate = input.invoiceDate,
                dueDate = input.dueDate,
                language = input.language.tag,
                currency = jobs.first().currency,
                baseStatus = InvoiceBaseStatus.READY.name,
                sellerName = settings.businessName.trim(),
                sellerOwnerName = settings.ownerName.trim(),
                sellerAddress = settings.address.trim(),
                sellerEmail = settings.email.trim(),
                sellerPhone = settings.phone.trim(),
                sellerOrgNumber = settings.orgNumber.trim(),
                sellerBankAccount = settings.bankAccount.trim(),
                clientName = client.name.trim(),
                clientCompanyName = client.companyName.trim(),
                clientContactPerson = client.contactPerson.trim(),
                clientEmail = client.email.trim(),
                clientPhone = client.phone.trim(),
                clientBillingAddress = client.billingAddress.trim(),
                clientOrgNumber = client.orgNumber.trim(),
                jobDescription = summary.ifBlank { client.name.trim() },
                jobAddress = sharedAddress,
                totalMinor = total,
                paymentsAtIssueMinor = jobs.sumOf { job -> dao.getPaymentsForJobNow(job.id).sumOf { it.amountMinor } },
                notes = input.notes.trim(),
                paymentInstructions = input.paymentInstructions.trim(),
                createdAt = now,
                updatedAt = now,
                vatRatePercent = vatRate,
                vatMinor = vat,
                sellerVatNumber = if (settings.vatRegistered || vat > 0) settings.vatNumber.trim() else "",
            ),
        )
        val items = mutableListOf<InvoiceItemEntity>()
        jobs.forEach { job ->
            val prefix = if (sharedAddress.isBlank() && job.address.isNotBlank()) " – ${job.address.trim()}" else ""
            items += InvoiceItemEntity(
                invoiceId = invoiceId,
                kind = "LABOUR",
                description = "${day(job.jobDate)} · ${job.description.trim()}$prefix",
                quantity = job.hours,
                unitRateMinor = job.hourlyRateMinor,
                totalMinor = job.netMinor - job.additionalExpensesMinor,
                sortOrder = items.size,
                jobId = job.id,
            )
            if (job.additionalExpensesMinor > 0) {
                items += InvoiceItemEntity(
                    invoiceId = invoiceId,
                    kind = "EXPENSES",
                    description = "${day(job.jobDate)} · ${job.description.trim()}",
                    quantity = 1.0,
                    unitRateMinor = job.additionalExpensesMinor,
                    totalMinor = job.additionalExpensesMinor,
                    sortOrder = items.size,
                    jobId = job.id,
                )
            }
        }
        dao.insertInvoiceItems(items)
        jobs.forEach { dao.attachUnlinkedPayments(it.id, invoiceId) }
        dao.upsertSettings(settings.copy(nextInvoiceNumber = sequence + 1))
        invoiceId
    }

    /**
     * Records one payment for a whole invoice. On an invoice for several jobs the amount fills
     * the oldest unpaid job first. Anything left over is kept on the last job as credit.
     */
    suspend fun recordInvoicePayment(input: InvoicePaymentInput): List<Long> = database.withTransaction {
        val invoice = dao.getInvoice(input.invoiceId) ?: fail(AppError.INVOICE_NOT_FOUND)
        if (input.amountMinor <= 0 || input.amountMinor > maxMoneyMinor) fail(AppError.INVALID_PAYMENT_AMOUNT)
        if (!validEpochDay(input.date)) fail(AppError.INVALID_DATE)
        val jobIds = invoice.jobId?.let { listOf(it) } ?: dao.getJobIdsForInvoice(invoice.id)
        val jobs = jobIds.mapNotNull { dao.getJob(it) }.sortedWith(compareBy<JobEntity> { it.jobDate }.thenBy { it.id })
        if (jobs.isEmpty()) fail(AppError.JOB_NOT_FOUND)
        var remaining = input.amountMinor
        val shares = mutableListOf<Pair<JobEntity, Long>>()
        jobs.forEachIndexed { index, job ->
            if (remaining <= 0) return@forEachIndexed
            val outstanding = (job.totalMinor - dao.getPaymentsForJobNow(job.id).sumOf { it.amountMinor }).coerceAtLeast(0L)
            val share = if (index == jobs.lastIndex) remaining else minOf(remaining, outstanding)
            if (share > 0) {
                shares += job to share
                remaining -= share
            }
        }
        shares.map { (job, amount) ->
            savePayment(
                PaymentInput(
                    jobId = job.id,
                    invoiceId = invoice.id,
                    date = input.date,
                    amountMinor = amount,
                    method = input.method,
                    reference = input.reference,
                ),
                allowDuplicate = true,
            )
        }
    }

    // ---------------------------------------------------------------------
    // Job photos
    // ---------------------------------------------------------------------

    /** Private folder for job photos. Set by the app container; null in plain unit tests. */
    var photosDir: java.io.File? = null

    fun observePhotos(jobId: Long): Flow<List<JobPhotoEntity>> = dao.observePhotos(jobId)

    fun photoFile(photo: JobPhotoEntity): java.io.File? = photosDir?.let { java.io.File(it, photo.fileName) }

    /** Adds a photo file that is already in [photosDir] to a job. */
    suspend fun addPhoto(jobId: Long, fileName: String): Long = database.withTransaction {
        dao.getJob(jobId) ?: fail(AppError.JOB_NOT_FOUND)
        if (!Regex("^[A-Za-z0-9_.-]{1,80}$").matches(fileName)) fail(AppError.PHOTO_FAILED)
        dao.insertPhoto(JobPhotoEntity(jobId = jobId, fileName = fileName))
    }

    suspend fun deletePhoto(photoId: Long) = database.withTransaction {
        val photo = dao.getPhoto(photoId) ?: return@withTransaction
        dao.deletePhoto(photo)
        photoFile(photo)?.delete()
    }

    private suspend fun deletePhotoFilesFor(jobId: Long) {
        dao.getPhotosForJob(jobId).forEach { photoFile(it)?.delete() }
    }

    /**
     * Edits an invoice before it is sent. Rebuilds the line items, VAT, totals and the seller,
     * client and job snapshots from the current records, so the preview, PDF, email, invoice list
     * and the job's billed amount all match the edited invoice. Linked payments stay linked and
     * balances are recalculated from the new total.
     */
    suspend fun updateInvoice(invoiceId: Long, input: InvoiceEditInput): Unit = database.withTransaction {
        val existing = dao.getInvoice(invoiceId) ?: fail(AppError.INVOICE_NOT_FOUND)
        if (existing.baseStatus.asInvoiceBaseStatus() == InvoiceBaseStatus.SENT) fail(AppError.INVOICE_NOT_EDITABLE)
        if (!validEpochDay(input.invoiceDate) || !validEpochDay(input.dueDate)) fail(AppError.INVALID_DATE)
        if (input.dueDate < input.invoiceDate) fail(AppError.INVALID_INVOICE_DATES)
        val settings = getSettingsOrDefault()
        if (settings.businessName.isBlank()) fail(AppError.SELLER_NAME_REQUIRED)
        val client = existing.clientId?.let { dao.getClient(it) }
        val now = System.currentTimeMillis()
        val sellerVatNumber = { vat: Long -> if (settings.vatRegistered || vat > 0) settings.vatNumber.trim() else "" }
        val job = existing.jobId?.let { dao.getJob(it) }

        if (job != null) {
            // One-job invoice: the amount can change, and the items and VAT are rebuilt.
            if (job.status != JobStatus.COMPLETED.name) fail(AppError.JOB_NOT_COMPLETED)
            if (job.totalMinor <= 0) fail(AppError.JOB_TOTAL_ZERO)
            val otherInvoices = dao.getInvoicesForJob(job.id).filter { it.id != existing.id }
            val remaining = job.totalMinor - otherInvoices.sumOf { it.totalMinor }
            val amount = input.billingAmountMinor ?: existing.totalMinor
            if (amount <= 0) fail(AppError.INVALID_INVOICE_AMOUNT)
            if (amount > remaining) fail(AppError.AMOUNT_EXCEEDS_UNBILLED)
            val vat = when {
                job.vatMinor <= 0 -> 0L
                amount == job.totalMinor -> job.vatMinor
                else -> BigDecimal.valueOf(amount)
                    .multiply(BigDecimal.valueOf(job.vatMinor))
                    .divide(BigDecimal.valueOf(job.totalMinor), 0, java.math.RoundingMode.HALF_UP)
                    .longValueExact()
            }
            dao.updateInvoice(
                existing.copy(
                    invoiceDate = input.invoiceDate,
                    dueDate = input.dueDate,
                    language = input.language.tag,
                    currency = job.currency,
                    sellerName = settings.businessName.trim(),
                    sellerOwnerName = settings.ownerName.trim(),
                    sellerAddress = settings.address.trim(),
                    sellerEmail = settings.email.trim(),
                    sellerPhone = settings.phone.trim(),
                    sellerOrgNumber = settings.orgNumber.trim(),
                    sellerBankAccount = settings.bankAccount.trim(),
                    sellerVatNumber = sellerVatNumber(vat),
                    clientName = client?.name?.trim() ?: existing.clientName,
                    clientCompanyName = client?.companyName?.trim() ?: existing.clientCompanyName,
                    clientContactPerson = client?.contactPerson?.trim() ?: existing.clientContactPerson,
                    clientEmail = client?.email?.trim() ?: existing.clientEmail,
                    clientPhone = client?.phone?.trim() ?: existing.clientPhone,
                    clientBillingAddress = client?.billingAddress?.trim() ?: existing.clientBillingAddress,
                    clientOrgNumber = client?.orgNumber?.trim() ?: existing.clientOrgNumber,
                    jobDescription = job.description,
                    jobAddress = job.address,
                    totalMinor = amount,
                    vatMinor = vat,
                    vatRatePercent = if (vat > 0) job.vatRatePercent else 0.0,
                    notes = input.notes.trim(),
                    paymentInstructions = input.paymentInstructions.trim(),
                    updatedAt = now,
                ),
            )
            dao.deleteInvoiceItemsFor(existing.id)
            val items = mutableListOf<InvoiceItemEntity>()
            if (otherInvoices.isEmpty() && amount == job.totalMinor) {
                val labourTotal = job.netMinor - job.additionalExpensesMinor
                items += InvoiceItemEntity(
                    invoiceId = existing.id,
                    kind = "LABOUR",
                    description = job.description,
                    quantity = job.hours,
                    unitRateMinor = job.hourlyRateMinor,
                    totalMinor = labourTotal,
                    sortOrder = 0,
                )
                if (job.additionalExpensesMinor > 0) {
                    items += InvoiceItemEntity(
                        invoiceId = existing.id,
                        kind = "EXPENSES",
                        description = "",
                        quantity = 1.0,
                        unitRateMinor = job.additionalExpensesMinor,
                        totalMinor = job.additionalExpensesMinor,
                        sortOrder = 1,
                    )
                }
            } else {
                items += InvoiceItemEntity(
                    invoiceId = existing.id,
                    kind = "PARTIAL",
                    description = job.description,
                    quantity = 1.0,
                    unitRateMinor = amount - vat,
                    totalMinor = amount - vat,
                    sortOrder = 0,
                )
            }
            dao.insertInvoiceItems(items)
        } else {
            // Combined invoice for several jobs: totals, VAT and lines follow the current jobs.
            val jobs = dao.getJobIdsForInvoice(existing.id)
                .mapNotNull { dao.getJob(it) }
                .sortedWith(compareBy<JobEntity> { it.jobDate }.thenBy { it.id })
            if (jobs.isEmpty()) fail(AppError.JOB_NOT_FOUND)
            if (jobs.map { it.currency }.distinct().size != 1) fail(AppError.INVOICE_JOBS_INVALID)
            if (jobs.any { it.status != JobStatus.COMPLETED.name || it.totalMinor <= 0 }) fail(AppError.INVOICE_JOBS_INVALID)
            val total = jobs.sumOf { it.totalMinor }
            if (total > maxMoneyMinor) fail(AppError.INVALID_INVOICE_AMOUNT)
            val vat = jobs.sumOf { it.vatMinor }
            val vatRate = jobs.filter { it.vatMinor > 0 }.map { it.vatRatePercent }.distinct().singleOrNull() ?: 0.0
            val locale = java.util.Locale.forLanguageTag(input.language.tag)
            val dateFormat = DateFormatOption.fromName(settings.dateFormat)
            fun day(epochDay: Long) = com.worklog.app.localisation.formatDate(epochDay, dateFormat, locale)
            val summary = jobs.map { it.description.trim() }.distinct().joinToString(", ").let {
                if (it.length > 200) it.take(197).trimEnd() + "…" else it
            }
            val sharedAddress = jobs.map { it.address.trim() }.distinct().singleOrNull().orEmpty()
            dao.updateInvoice(
                existing.copy(
                    invoiceDate = input.invoiceDate,
                    dueDate = input.dueDate,
                    language = input.language.tag,
                    currency = jobs.first().currency,
                    sellerName = settings.businessName.trim(),
                    sellerOwnerName = settings.ownerName.trim(),
                    sellerAddress = settings.address.trim(),
                    sellerEmail = settings.email.trim(),
                    sellerPhone = settings.phone.trim(),
                    sellerOrgNumber = settings.orgNumber.trim(),
                    sellerBankAccount = settings.bankAccount.trim(),
                    sellerVatNumber = sellerVatNumber(vat),
                    clientName = client?.name?.trim() ?: existing.clientName,
                    clientCompanyName = client?.companyName?.trim() ?: existing.clientCompanyName,
                    clientContactPerson = client?.contactPerson?.trim() ?: existing.clientContactPerson,
                    clientEmail = client?.email?.trim() ?: existing.clientEmail,
                    clientPhone = client?.phone?.trim() ?: existing.clientPhone,
                    clientBillingAddress = client?.billingAddress?.trim() ?: existing.clientBillingAddress,
                    clientOrgNumber = client?.orgNumber?.trim() ?: existing.clientOrgNumber,
                    jobDescription = summary.ifBlank { client?.name?.trim() ?: existing.jobDescription },
                    jobAddress = sharedAddress,
                    totalMinor = total,
                    vatMinor = vat,
                    vatRatePercent = vatRate,
                    notes = input.notes.trim(),
                    paymentInstructions = input.paymentInstructions.trim(),
                    updatedAt = now,
                ),
            )
            dao.deleteInvoiceItemsFor(existing.id)
            val items = mutableListOf<InvoiceItemEntity>()
            jobs.forEach { job ->
                val prefix = if (sharedAddress.isBlank() && job.address.isNotBlank()) " – ${job.address.trim()}" else ""
                items += InvoiceItemEntity(
                    invoiceId = existing.id,
                    kind = "LABOUR",
                    description = "${day(job.jobDate)} · ${job.description.trim()}$prefix",
                    quantity = job.hours,
                    unitRateMinor = job.hourlyRateMinor,
                    totalMinor = job.netMinor - job.additionalExpensesMinor,
                    sortOrder = items.size,
                    jobId = job.id,
                )
                if (job.additionalExpensesMinor > 0) {
                    items += InvoiceItemEntity(
                        invoiceId = existing.id,
                        kind = "EXPENSES",
                        description = "${day(job.jobDate)} · ${job.description.trim()}",
                        quantity = 1.0,
                        unitRateMinor = job.additionalExpensesMinor,
                        totalMinor = job.additionalExpensesMinor,
                        sortOrder = items.size,
                        jobId = job.id,
                    )
                }
            }
            dao.insertInvoiceItems(items)
        }
    }

    suspend fun updateInvoiceStatus(invoiceId: Long, newStatus: InvoiceBaseStatus) = database.withTransaction {
        val existing = dao.getInvoice(invoiceId) ?: fail(AppError.INVOICE_NOT_FOUND)
        val current = existing.baseStatus.asInvoiceBaseStatus()
        val allowed = when (current) {
            InvoiceBaseStatus.DRAFT -> newStatus == InvoiceBaseStatus.READY
            InvoiceBaseStatus.READY -> newStatus == InvoiceBaseStatus.SENT
            InvoiceBaseStatus.SENT -> false
        }
        if (!allowed) fail(AppError.INVALID_INVOICE_STATUS_CHANGE)
        val now = System.currentTimeMillis()
        dao.updateInvoice(
            existing.copy(
                baseStatus = newStatus.name,
                sentAt = if (newStatus == InvoiceBaseStatus.SENT) now else existing.sentAt,
                updatedAt = now,
            ),
        )
    }

    suspend fun deleteInvoice(invoiceId: Long) = database.withTransaction {
        val existing = dao.getInvoice(invoiceId) ?: fail(AppError.INVOICE_NOT_FOUND)
        if (existing.baseStatus.asInvoiceBaseStatus() != InvoiceBaseStatus.DRAFT) fail(AppError.INVOICE_NOT_DELETABLE)
        dao.deleteInvoice(existing)
    }

    suspend fun getInvoiceForPdf(invoiceId: Long): InvoiceItem {
        val details = dao.getInvoiceWithDetails(invoiceId) ?: fail(AppError.INVOICE_NOT_FOUND)
        val items = details.items.sortedWith(compareBy<InvoiceItemEntity> { it.sortOrder }.thenBy { it.id })
        val payments = details.payments.sortedWith(compareBy<PaymentEntity> { it.date }.thenBy { it.id })
        val inv = details.invoice
        return InvoiceItem(
            invoice = inv,
            items = items,
            payments = payments,
            financials = FinancialCalculator.invoiceFinancials(
                totalMinor = inv.totalMinor,
                paidMinor = payments.sumOf { it.amountMinor },
                baseStatus = inv.baseStatus.asInvoiceBaseStatus(),
                dueDateEpochDay = inv.dueDate,
                todayEpochDay = LocalDate.now().toEpochDay(),
            ),
        )
    }

    /**
     * Unpaid, issued invoices that are overdue or due within [daysBefore] days.
     * Drafts and fully paid invoices are skipped.
     */
    suspend fun invoicesNeedingPaymentReminder(
        todayEpochDay: Long,
        daysBefore: Int = REMINDER_DAYS_BEFORE,
    ): List<InvoicePaymentReminder> {
        val invoices = dao.getAllInvoices()
        val paidByInvoice = dao.getAllPayments()
            .filter { it.invoiceId != null }
            .groupBy { it.invoiceId!! }
            .mapValues { (_, rows) -> rows.sumOf { it.amountMinor } }
        return invoices.mapNotNull { invoice ->
            if (invoice.baseStatus == InvoiceBaseStatus.DRAFT.name) return@mapNotNull null
            val balance = (invoice.totalMinor - (paidByInvoice[invoice.id] ?: 0L)).coerceAtLeast(0L)
            if (balance <= 0L) return@mapNotNull null
            val daysUntilDue = invoice.dueDate - todayEpochDay
            if (daysUntilDue > daysBefore) return@mapNotNull null
            InvoicePaymentReminder(invoice = invoice, balanceMinor = balance, daysUntilDue = daysUntilDue)
        }.sortedWith(compareBy<InvoicePaymentReminder> { it.daysUntilDue }.thenBy { it.invoice.id })
    }

    // ---------------------------------------------------------------------
    // Demo data removal
    // ---------------------------------------------------------------------

    /**
     * Deletes only records whose IDs are stored as demo keys. Real records are preserved.
     * Invoices and payments attached to a demo job are removed with that job. If the user
     * attached a demo colleague or client to a real job, that demo record is kept so the
     * real job stays valid. Business fields filled from demo defaults are cleared only when
     * they still contain the exact demo value.
     */
    suspend fun removeDemoData(keys: Set<String>): DemoDataRemoval = database.withTransaction {
        fun ids(prefix: String): Set<Long> = keys.asSequence()
            .filter { it.startsWith(prefix) }
            .mapNotNull { it.removePrefix(prefix).toLongOrNull() }
            .toSet()

        val clientIds = ids("client:")
        val workerIds = ids("worker:")
        val jobIds = ids("job:")
        val paymentIds = ids("payment:")
        val invoiceIds = ids("invoice:")

        var paymentsRemoved = 0
        var invoicesRemoved = 0
        var jobsRemoved = 0
        var workersRemoved = 0
        var clientsRemoved = 0

        val invoiceIdsToDelete = invoiceIds.toMutableSet()
        jobIds.forEach { jobId ->
            dao.getInvoicesForJob(jobId).forEach { invoice -> invoiceIdsToDelete += invoice.id }
        }

        val paymentIdsToDelete = paymentIds.filter { dao.getPayment(it) != null }.toMutableSet()
        jobIds.forEach { jobId ->
            dao.getPaymentsForJobNow(jobId).forEach { payment -> paymentIdsToDelete += payment.id }
        }
        paymentIdsToDelete.forEach { id ->
            dao.getPayment(id)?.let { payment ->
                dao.deletePayment(payment)
                paymentsRemoved += 1
            }
        }

        invoiceIdsToDelete.forEach { id ->
            dao.getInvoice(id)?.let { invoice ->
                dao.deleteInvoice(invoice)
                invoicesRemoved += 1
            }
        }

        jobIds.forEach { id ->
            dao.getJob(id)?.let { job ->
                deletePhotoFilesFor(job.id)
                dao.deleteJob(job)
                jobsRemoved += 1
            }
        }

        workerIds.forEach { id ->
            dao.getWorker(id)?.let { worker ->
                if (!worker.isOwner && dao.countAllocationsForWorker(id) == 0) {
                    dao.deleteWorker(worker)
                    workersRemoved += 1
                }
            }
        }

        clientIds.forEach { id ->
            dao.getClient(id)?.let { client ->
                if (dao.countJobsForClient(id) == 0 && dao.countInvoicesForClient(id) == 0) {
                    dao.deleteClient(client)
                    clientsRemoved += 1
                }
            }
        }

        val settingFields = keys.asSequence()
            .filter { it.startsWith("setting:") }
            .map { it.removePrefix("setting:") }
            .toSet()
        if (settingFields.isNotEmpty()) {
            val current = getSettingsOrDefault()
            var next = current
            if ("businessName" in settingFields && current.businessName == DemoDataDefaults.BUSINESS_NAME) {
                next = next.copy(businessName = "")
            }
            if ("address" in settingFields && current.address == DemoDataDefaults.ADDRESS) {
                next = next.copy(address = "")
            }
            if ("email" in settingFields && current.email == DemoDataDefaults.EMAIL) {
                next = next.copy(email = "")
            }
            if ("phone" in settingFields && current.phone == DemoDataDefaults.PHONE) {
                next = next.copy(phone = "")
            }
            if ("orgNumber" in settingFields && current.orgNumber == DemoDataDefaults.ORG_NUMBER) {
                next = next.copy(orgNumber = "")
            }
            if ("bankAccount" in settingFields && current.bankAccount == DemoDataDefaults.BANK_ACCOUNT) {
                next = next.copy(bankAccount = "")
            }
            if (next != current) dao.upsertSettings(next)
        }

        DemoDataRemoval(
            clients = clientsRemoved,
            workers = workersRemoved,
            jobs = jobsRemoved,
            payments = paymentsRemoved,
            invoices = invoicesRemoved,
        )
    }

    // ---------------------------------------------------------------------
    // Settings
    // ---------------------------------------------------------------------

    suspend fun saveSettings(candidate: BusinessSettingsEntity) = database.withTransaction {
        val current = getSettingsOrDefault()
        val next = candidate.copy(
            id = 1,
            businessName = candidate.businessName.trim(),
            ownerName = candidate.ownerName.trim(),
            address = candidate.address.trim(),
            email = candidate.email.trim(),
            phone = candidate.phone.trim(),
            orgNumber = candidate.orgNumber.trim(),
            bankAccount = candidate.bankAccount.trim(),
            currency = candidate.currency.trim().uppercase(),
            defaultInvoicePrefix = candidate.defaultInvoicePrefix.trim(),
            paymentInstructions = candidate.paymentInstructions.trim(),
            vatNumber = candidate.vatNumber.trim(),
        )
        if (next.currency !in SUPPORTED_CURRENCIES) fail(AppError.UNSUPPORTED_CURRENCY)
        if (!next.vatRatePercent.isFinite() || next.vatRatePercent < 0.0 || next.vatRatePercent > 100.0) {
            fail(AppError.INVALID_VAT_RATE)
        }
        if (next.mileageRateMinor < 0 || next.mileageRateMinor > 100_000) fail(AppError.INVALID_MILEAGE_RATE)
        if (next.distanceUnit !in setOf("MI", "KM")) fail(AppError.INVALID_SETTINGS)
        if (next.currency != current.currency &&
            (dao.countJobs() + dao.countInvoices() + dao.countPayments()) > 0
        ) {
            fail(AppError.CURRENCY_LOCKED)
        }
        if (next.email.isNotEmpty() && !emailRegex.matches(next.email)) fail(AppError.INVALID_EMAIL)
        if (next.defaultPaymentTermsDays !in 0..365) fail(AppError.INVALID_TERMS)
        if (next.defaultHourlyRateMinor < 0 || next.defaultHourlyRateMinor > maxMoneyMinor) fail(AppError.INVALID_RATE)
        if (!prefixRegex.matches(next.defaultInvoicePrefix)) fail(AppError.INVALID_INVOICE_PREFIX)
        if (next.nextInvoiceNumber !in 1..999_999_999) fail(AppError.INVALID_SEQUENCE)
        if (PaymentMethod.entries.none { it.name == next.defaultPaymentMethod }) fail(AppError.INVALID_SETTINGS)
        if (DateFormatOption.entries.none { it.name == next.dateFormat }) fail(AppError.INVALID_SETTINGS)

        if (next.distanceUnit != current.distanceUnit) {
            // Keep saved jobs in the chosen unit, so old jobs keep their meaning when the unit changes.
            val milesToKm = 1.609344
            dao.convertJobDistances(if (next.distanceUnit == "KM") milesToKm else 1.0 / milesToKm)
        }
        dao.upsertSettings(next)
        val owner = dao.getOwnerWorker()
        if (owner != null) {
            val ownerName = next.ownerName.ifBlank { owner.name.ifBlank { "Me" } }
            if (owner.name != ownerName) {
                dao.updateWorker(owner.copy(name = ownerName, updatedAt = System.currentTimeMillis()))
            }
        }
    }
}
