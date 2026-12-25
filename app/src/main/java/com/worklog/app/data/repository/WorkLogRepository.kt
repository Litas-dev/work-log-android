package com.worklog.app.data.repository

import androidx.room.withTransaction
import com.worklog.app.data.database.BusinessSettingsEntity
import com.worklog.app.data.database.ClientEntity
import com.worklog.app.data.database.InvoiceEntity
import com.worklog.app.data.database.InvoiceItemEntity
import com.worklog.app.data.database.JobEntity
import com.worklog.app.data.database.JobInvoiceTotals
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
            val invoiceTotals = invoices
                .filter { it.invoice.jobId != null }
                .groupBy { it.invoice.jobId!! }
                .map { (jobId, rows) ->
                    JobInvoiceTotals(jobId, rows.size, rows.sumOf { it.invoice.totalMinor })
                }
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
        val total = FinancialCalculator.calculateJobTotalMinor(input.hours, input.hourlyRateMinor, input.additionalExpensesMinor)
        if (total <= 0) fail(AppError.JOB_TOTAL_ZERO)
        if (total > maxMoneyMinor) fail(AppError.INVALID_RATE)
        val splitBase = FinancialCalculator.splitBaseMinor(total, input.additionalExpensesMinor, input.includeExpensesInSplit)
        val shares = FinancialCalculator.allocateEarnings(splitBase, percentages)
        val settings = getSettingsOrDefault()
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
        newId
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
        dao.deleteJob(existing)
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
                if (invoice.jobId != jobId) fail(AppError.INVALID_PAYMENT_INVOICE)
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

        val now = System.currentTimeMillis()
        val baseStatus = if (input.saveAsDraft) InvoiceBaseStatus.DRAFT else InvoiceBaseStatus.READY
        val invoice = InvoiceEntity(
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
            val labourTotal = job.totalMinor - job.additionalExpensesMinor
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
                unitRateMinor = input.billingAmountMinor,
                totalMinor = input.billingAmountMinor,
                sortOrder = 0,
            )
        }
        dao.insertInvoiceItems(items)

        // The first invoice for a job absorbs payments that were recorded before invoicing.
        if (existing.isEmpty()) dao.attachUnlinkedPayments(job.id, invoiceId)

        dao.upsertSettings(settings.copy(nextInvoiceNumber = sequence + 1))
        invoiceId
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
        )
        if (next.currency !in SUPPORTED_CURRENCIES) fail(AppError.UNSUPPORTED_CURRENCY)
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
