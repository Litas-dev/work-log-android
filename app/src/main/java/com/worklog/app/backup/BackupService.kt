package com.worklog.app.backup

import androidx.room.Database
import androidx.room.withTransaction
import com.worklog.app.data.database.BusinessSettingsEntity
import com.worklog.app.data.database.ClientEntity
import com.worklog.app.data.database.InvoiceEntity
import com.worklog.app.data.database.InvoiceItemEntity
import com.worklog.app.data.database.JobEntity
import com.worklog.app.data.database.JobSeriesEntity
import com.worklog.app.data.database.JobWorkerEntity
import com.worklog.app.data.database.PaymentEntity
import com.worklog.app.data.database.WORKLOG_DATABASE_VERSION
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.database.WorkerEntity
import com.worklog.app.data.repository.AppPreferences
import com.worklog.app.data.repository.PreferencesRepository
import com.worklog.app.domain.calculator.FinancialCalculator
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.AppException
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.DateRangeFilter
import com.worklog.app.domain.model.InvoiceBaseStatus
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.PaymentMethod
import com.worklog.app.domain.model.SUPPORTED_CURRENCIES
import com.worklog.app.domain.model.WorkedWith
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.math.BigDecimal
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Creates and restores complete, versioned JSON backups.
 *
 * Restore is all-or-nothing for the database: decode and validation finish before the first write,
 * then every table is replaced inside one Room transaction. Application preferences are written
 * only after that transaction commits.
 */
class BackupService(
    private val database: WorkLogDatabase,
    private val preferences: PreferencesRepository,
) {
    private val dao = database.workLogDao()

    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = false
        explicitNulls = true
    }

    private fun fail(error: AppError, cause: Throwable? = null, detail: String? = null): Nothing =
        throw AppException(error, cause, detail)

    private val currentDbVersion: Int
        get() = WORKLOG_DATABASE_VERSION

    // ---------------------------------------------------------------------
    // Export
    // ---------------------------------------------------------------------

    suspend fun exportBackupJson(appVersionName: String, appVersionCode: Int): String {
        val snapshot = database.withTransaction {
            DatabaseSnapshot(
                settings = dao.getSettings(),
                clients = dao.getAllClients(),
                workers = dao.getAllWorkers(),
                jobs = dao.getAllJobs(),
                jobWorkers = dao.getAllJobWorkers(),
                payments = dao.getAllPayments(),
                invoices = dao.getAllInvoices(),
                invoiceItems = dao.getAllInvoiceItems(),
                jobSeries = dao.getAllSeries(),
            )
        }
        val prefs = preferences.snapshot()
        val counts = BackupCounts(
            clients = snapshot.clients.size,
            workers = snapshot.workers.size,
            jobs = snapshot.jobs.size,
            jobWorkers = snapshot.jobWorkers.size,
            payments = snapshot.payments.size,
            invoices = snapshot.invoices.size,
            invoiceItems = snapshot.invoiceItems.size,
            jobSeries = snapshot.jobSeries.size,
        )
        val backup = BackupFile(
            formatVersion = BACKUP_FORMAT_VERSION,
            appVersion = appVersionName,
            appVersionCode = appVersionCode,
            createdAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(),
            databaseSchemaVersion = currentDbVersion,
            settings = (snapshot.settings ?: BusinessSettingsEntity()).toDto(),
            preferences = PreferencesDto(
                languageTag = prefs.languageTag,
                themeKey = prefs.themeKey,
                onboardingComplete = prefs.onboardingComplete,
            ),
            clients = snapshot.clients.map { it.toDto() },
            workers = snapshot.workers.map { it.toDto() },
            jobs = snapshot.jobs.map { it.toDto() },
            jobWorkers = snapshot.jobWorkers.map { it.toDto() },
            payments = snapshot.payments.map { it.toDto() },
            invoices = snapshot.invoices.map { it.toDto() },
            invoiceItems = snapshot.invoiceItems.map { it.toDto() },
            counts = counts,
            jobSeries = snapshot.jobSeries.map { JobSeriesDto(it.id, it.rule, it.nextDay, it.anchorDay) },
        )
        return json.encodeToString(BackupFile.serializer(), backup)
    }

    // ---------------------------------------------------------------------
    // Restore
    // ---------------------------------------------------------------------

    suspend fun restoreBackupJson(jsonText: String): RestoredBackup {
        val backup = decodeAndValidate(jsonText)

        try {
            database.withTransaction {
                // Photo files stay on this phone. Keep the photo rows of jobs that still exist after restore.
                val keptPhotos = dao.getAllPhotos()
                // Foreign-key-safe delete order: children before parents.
                dao.clearSeries()
                dao.clearInvoiceItems()
                dao.clearPayments()
                dao.clearInvoices()
                dao.clearJobWorkers()
                dao.clearJobs()
                dao.clearWorkers()
                dao.clearClients()

                // Parent tables before child tables.
                dao.restoreClients(backup.clients.map { it.toEntity() })
                dao.restoreWorkers(backup.workers.map { it.toEntity() })
                dao.restoreJobs(backup.jobs.map { it.toEntity() })
                dao.restoreJobWorkers(backup.jobWorkers.map { it.toEntity() })
                dao.restoreInvoices(backup.invoices.map { it.toEntity() })
                dao.restoreInvoiceItems(backup.invoiceItems.map { it.toEntity() })
                dao.restorePayments(backup.payments.map { it.toEntity() })
                dao.restoreSeries(backup.jobSeries.map { JobSeriesEntity(it.id, it.rule, it.nextDay, it.anchorDay) })
                val restoredJobIds = backup.jobs.map { it.id }.toSet()
                dao.restorePhotos(keptPhotos.filter { it.jobId in restoredJobIds })
                dao.upsertSettings(backup.settings.toEntity())
            }
        } catch (error: AppException) {
            throw error
        } catch (error: Exception) {
            fail(AppError.IO_ERROR, error, "Database restore failed")
        }

        // Preferences are intentionally outside the database transaction. A preferences failure
        // is reported, but it cannot roll back or corrupt the restored business records.
        try {
            preferences.replace(
                AppPreferences(
                    languageTag = backup.preferences.languageTag,
                    themeKey = backup.preferences.themeKey,
                    onboardingComplete = backup.preferences.onboardingComplete,
                ),
            )
        } catch (error: Exception) {
            fail(AppError.IO_ERROR, error, "Preferences restore failed")
        }

        return RestoredBackup(
            backupCreatedAt = backup.createdAt,
            appVersion = backup.appVersion,
            clients = backup.clients.size,
            workers = backup.workers.size,
            jobs = backup.jobs.size,
            payments = backup.payments.size,
            invoices = backup.invoices.size,
        )
    }

    private fun decodeAndValidate(jsonText: String): BackupFile {
        if (jsonText.isBlank()) fail(AppError.BACKUP_INVALID, detail = "Empty backup")
        val rootElement = try {
            json.parseToJsonElement(jsonText)
        } catch (error: Exception) {
            fail(AppError.BACKUP_INVALID, error, "Not valid JSON")
        }
        val root = rootElement as? JsonObject ?: fail(AppError.BACKUP_INVALID, detail = "Root must be an object")

        val formatElement = root["formatVersion"]
            ?: fail(AppError.BACKUP_VERSION_UNSUPPORTED, detail = "formatVersion is missing")
        val formatPrimitive = formatElement as? JsonPrimitive
            ?: fail(AppError.BACKUP_VERSION_UNSUPPORTED, detail = "formatVersion must be an integer")
        // JsonPrimitive.intOrNull also parses quoted strings such as "1". A string is not a
        // format version, so reject it explicitly and accept only a JSON number.
        val formatVersion = if (formatPrimitive.isString) null else formatPrimitive.intOrNull
            ?: fail(AppError.BACKUP_VERSION_UNSUPPORTED, detail = "formatVersion must be an integer")
        if (formatVersion !in SUPPORTED_BACKUP_FORMAT_VERSIONS) {
            fail(AppError.BACKUP_VERSION_UNSUPPORTED, detail = "Unsupported formatVersion $formatVersion")
        }

        val backup = try {
            json.decodeFromString(BackupFile.serializer(), jsonText)
        } catch (error: SerializationException) {
            fail(AppError.BACKUP_INVALID, error, "Backup does not match its format version")
        } catch (error: IllegalArgumentException) {
            fail(AppError.BACKUP_INVALID, error, "Backup does not match its format version")
        }

        if (backup.databaseSchemaVersion > currentDbVersion) {
            fail(
                AppError.BACKUP_VERSION_UNSUPPORTED,
                detail = "Backup schema ${backup.databaseSchemaVersion} is newer than supported schema $currentDbVersion",
            )
        }
        validate(backup)
        return backup
    }

    // ---------------------------------------------------------------------
    // Validation (no database writes)
    // ---------------------------------------------------------------------

    private fun validate(backup: BackupFile) {
        fun requireThat(condition: Boolean, message: String) {
            if (!condition) fail(AppError.BACKUP_VALIDATION_FAILED, detail = message)
        }

        fun validDay(day: Long) = day in 0..DateRangeFilter.MAX_EPOCH_DAY
        fun validMoney(value: Long, allowZero: Boolean = true) = value >= 0 && (allowZero || value > 0)
        fun safeSum(values: List<Long>): Long? {
            var total = 0L
            for (value in values) {
                if (value < 0) return null
                total = try {
                    Math.addExact(total, value)
                } catch (_: ArithmeticException) {
                    return null
                }
            }
            return total
        }

        requireThat(backup.formatVersion in SUPPORTED_BACKUP_FORMAT_VERSIONS, "Unsupported formatVersion")
        requireThat(backup.counts.jobSeries == backup.jobSeries.size, "Job series count mismatch")
        requireThat(backup.settings.vatRatePercent.isFinite() && backup.settings.vatRatePercent in 0.0..100.0, "Invalid VAT rate")
        requireThat(backup.settings.distanceUnit in setOf("MI", "KM"), "Invalid distance unit")
        requireThat(backup.settings.mileageRateMinor in 0..100_000, "Invalid mileage rate")
        val seriesIds = HashSet<String>()
        for (series in backup.jobSeries) {
            requireThat(series.id.isNotBlank() && seriesIds.add(series.id), "Invalid or duplicate job series id")
            requireThat(series.rule in setOf("WEEKLY", "BIWEEKLY", "MONTHLY"), "Job series ${series.id} has an invalid rule")
            requireThat(validDay(series.nextDay) && validDay(series.anchorDay), "Job series ${series.id} has an invalid date")
        }
        requireThat(backup.appVersion.isNotBlank(), "appVersion is blank")
        requireThat(backup.appVersionCode >= 0, "appVersionCode is negative")
        requireThat(backup.createdAt.isNotBlank(), "createdAt is blank")
        requireThat(backup.databaseSchemaVersion in 1..currentDbVersion, "databaseSchemaVersion is invalid")

        requireThat(backup.counts.clients == backup.clients.size, "Client count mismatch")
        requireThat(backup.counts.workers == backup.workers.size, "Worker count mismatch")
        requireThat(backup.counts.jobs == backup.jobs.size, "Job count mismatch")
        requireThat(backup.counts.jobWorkers == backup.jobWorkers.size, "Job worker count mismatch")
        requireThat(backup.counts.payments == backup.payments.size, "Payment count mismatch")
        requireThat(backup.counts.invoices == backup.invoices.size, "Invoice count mismatch")
        requireThat(backup.counts.invoiceItems == backup.invoiceItems.size, "Invoice item count mismatch")
        requireThat(
            backup.counts.clients >= 0 && backup.counts.workers >= 0 && backup.counts.jobs >= 0 &&
                backup.counts.jobWorkers >= 0 && backup.counts.payments >= 0 &&
                backup.counts.invoices >= 0 && backup.counts.invoiceItems >= 0,
            "Negative count",
        )

        // Preferences
        requireThat(backup.preferences.languageTag in setOf("en", "lt", "ru"), "Unsupported preference language")
        requireThat(backup.preferences.themeKey in setOf("system", "light", "dark"), "Unsupported preference theme")

        // Business settings
        val settings = backup.settings
        requireThat(settings.id == 1, "Settings id must be 1")
        requireThat(settings.currency in SUPPORTED_CURRENCIES, "Unsupported settings currency")
        requireThat(validMoney(settings.defaultHourlyRateMinor), "Negative default hourly rate")
        requireThat(settings.defaultPaymentTermsDays in 0..365, "Invalid default payment terms")
        requireThat(settings.nextInvoiceNumber in 1..999_999_999, "Invalid next invoice number")
        requireThat(
            settings.defaultPaymentMethod in PaymentMethod.entries.map { it.name },
            "Unsupported default payment method",
        )
        requireThat(
            settings.dateFormat in DateFormatOption.entries.map { it.name },
            "Unsupported date format",
        )
        requireThat(Regex("^[A-Za-z0-9_-]{0,12}$").matches(settings.defaultInvoicePrefix), "Invalid invoice prefix")

        // Clients
        val clientIds = HashSet<Long>()
        for (client in backup.clients) {
            requireThat(client.id > 0 && clientIds.add(client.id), "Invalid or duplicate client id ${client.id}")
            requireThat(client.name.isNotBlank(), "Client ${client.id} has a blank name")
            client.defaultHourlyRateMinor?.let { requireThat(validMoney(it), "Client ${client.id} has a negative rate") }
            requireThat(client.createdAt >= 0 && client.updatedAt >= 0, "Client ${client.id} has a negative timestamp")
        }

        // Workers
        val workerIds = HashSet<Long>()
        var ownerCount = 0
        for (worker in backup.workers) {
            requireThat(worker.id > 0 && workerIds.add(worker.id), "Invalid or duplicate worker id ${worker.id}")
            requireThat(worker.name.isNotBlank(), "Worker ${worker.id} has a blank name")
            worker.defaultPercentage?.let {
                requireThat(it.isFinite() && it >= 0.0 && it <= 100.0, "Worker ${worker.id} has an invalid default percentage")
            }
            requireThat(worker.createdAt >= 0 && worker.updatedAt >= 0, "Worker ${worker.id} has a negative timestamp")
            if (worker.isOwner) ownerCount += 1
        }
        requireThat(ownerCount == 1, "Backup must contain exactly one owner worker (found $ownerCount)")

        // Jobs
        val jobsById = HashMap<Long, JobDto>()
        for (job in backup.jobs) {
            requireThat(job.id > 0 && jobsById.put(job.id, job) == null, "Invalid or duplicate job id ${job.id}")
        }

        // Job worker allocations
        val allocationsByJob = backup.jobWorkers.groupBy { it.jobId }
        val jobWorkerIds = HashSet<Long>()
        for (row in backup.jobWorkers) {
            requireThat(row.id > 0 && jobWorkerIds.add(row.id), "Invalid or duplicate job worker id ${row.id}")
            requireThat(row.jobId > 0 && jobsById.containsKey(row.jobId), "Job worker ${row.id} references a missing job")
            requireThat(
                row.workerId != null && row.workerId > 0 && workerIds.contains(row.workerId),
                "Job worker ${row.id} references a missing worker",
            )
            requireThat(row.workerName.isNotBlank(), "Job worker ${row.id} has a blank name")
            requireThat(
                row.percentage.isFinite() && row.percentage >= 0.0 && row.percentage <= 100.0,
                "Job worker ${row.id} has an invalid percentage",
            )
            requireThat(row.earningsMinor >= 0, "Job worker ${row.id} has negative earnings")
            requireThat(row.sortOrder >= 0, "Job worker ${row.id} has a negative sort order")
        }

        for (job in backup.jobs) {
            val id = job.id
            requireThat(validDay(job.jobDate), "Job $id has an invalid date")
            requireThat(job.clientId != null && clientIds.contains(job.clientId), "Job $id references a missing client")
            requireThat(job.description.isNotBlank(), "Job $id has a blank description")
            requireThat(JobStatus.entries.any { it.name == job.status }, "Job $id has an invalid status")
            requireThat(WorkedWith.entries.any { it.name == job.workedWith }, "Job $id has an invalid workedWith value")
            requireThat(job.hours.isFinite() && job.hours > 0.0, "Job $id has invalid hours")
            requireThat(validMoney(job.hourlyRateMinor), "Job $id has a negative hourly rate")
            requireThat(validMoney(job.additionalExpensesMinor), "Job $id has negative expenses")
            requireThat(job.currency in SUPPORTED_CURRENCIES, "Job $id has an unsupported currency")
            requireThat(validMoney(job.totalMinor, allowZero = false), "Job $id has a non-positive total")
            requireThat(job.createdAt >= 0 && job.updatedAt >= 0, "Job $id has a negative timestamp")

            val calculatedTotal = try {
                FinancialCalculator.calculateJobTotalMinor(
                    BigDecimal.valueOf(job.hours),
                    job.hourlyRateMinor,
                    job.additionalExpensesMinor,
                )
            } catch (error: Exception) {
                fail(AppError.BACKUP_VALIDATION_FAILED, error, "Job $id total cannot be calculated")
            }
            requireThat(job.vatMinor >= 0 && job.vatMinor < job.totalMinor, "Job $id has an invalid VAT amount")
            requireThat(job.vatRatePercent.isFinite() && job.vatRatePercent in 0.0..100.0, "Job $id has an invalid VAT rate")
            requireThat(job.distance.isFinite() && job.distance in 0.0..100_000.0, "Job $id has an invalid distance")
            job.seriesId?.let { requireThat(it.isNotBlank(), "Job $id has a blank series id") }
            val jobNet = job.totalMinor - job.vatMinor
            requireThat(
                kotlin.math.abs(jobNet - calculatedTotal) <= 1L,
                "Job $id total does not match hours, rate and expenses",
            )
            requireThat(
                kotlin.math.abs(job.vatMinor - FinancialCalculator.vatMinor(jobNet.coerceAtLeast(0L), job.vatRatePercent)) <= 1L,
                "Job $id VAT does not match its rate",
            )
            val expectedSplitBase = FinancialCalculator.splitBaseMinor(
                jobNet,
                job.additionalExpensesMinor,
                job.includeExpensesInSplit,
            )
            requireThat(job.splitBaseMinor == expectedSplitBase, "Job $id split base is inconsistent")

            val rows = allocationsByJob[id].orEmpty()
            requireThat(rows.isNotEmpty(), "Job $id has no worker allocations")
            requireThat(rows.mapNotNull { it.workerId }.distinct().size == rows.size, "Job $id has a duplicate worker")
            val percentageSum = rows.fold(BigDecimal.ZERO) { acc, row -> acc.add(BigDecimal.valueOf(row.percentage)) }
            requireThat(
                (percentageSum.subtract(BigDecimal("100")).abs() <= BigDecimal("0.0001")),
                "Job $id worker percentages do not sum to 100",
            )
            val earningsSum = safeSum(rows.map { it.earningsMinor })
                ?: fail(AppError.BACKUP_VALIDATION_FAILED, detail = "Job $id earnings overflow")
            requireThat(earningsSum == job.splitBaseMinor, "Job $id worker earnings do not equal the split base")
        }

        // Invoices
        val invoicesById = HashMap<Long, InvoiceDto>()
        val invoiceNumbers = HashSet<String>()
        for (invoice in backup.invoices) {
            requireThat(
                invoice.id > 0 && invoicesById.put(invoice.id, invoice) == null,
                "Invalid or duplicate invoice id ${invoice.id}",
            )
        }
        for (invoice in backup.invoices) {
            val id = invoice.id
            requireThat(invoice.invoiceNumber.isNotBlank(), "Invoice $id has a blank number")
            requireThat(invoiceNumbers.add(invoice.invoiceNumber), "Duplicate invoice number ${invoice.invoiceNumber}")
            requireThat(validDay(invoice.invoiceDate) && validDay(invoice.dueDate), "Invoice $id has an invalid date")
            requireThat(invoice.dueDate >= invoice.invoiceDate, "Invoice $id is due before its invoice date")
            requireThat(invoice.language in setOf("en", "lt", "ru"), "Invoice $id has an unsupported language")
            requireThat(invoice.currency in SUPPORTED_CURRENCIES, "Invoice $id has an unsupported currency")
            requireThat(
                InvoiceBaseStatus.entries.any { it.name == invoice.baseStatus },
                "Invoice $id has an invalid status",
            )
            requireThat(invoice.sellerName.isNotBlank(), "Invoice $id has a blank seller name")
            requireThat(invoice.clientName.isNotBlank(), "Invoice $id has a blank client name")
            requireThat(invoice.jobDescription.isNotBlank(), "Invoice $id has a blank job description")
            requireThat(validMoney(invoice.totalMinor, allowZero = false), "Invoice $id has a non-positive total")
            requireThat(validMoney(invoice.paymentsAtIssueMinor), "Invoice $id has a negative payments-at-issue amount")
            requireThat(invoice.vatMinor >= 0 && invoice.vatMinor < invoice.totalMinor, "Invoice $id has an invalid VAT amount")
            requireThat(invoice.vatRatePercent.isFinite() && invoice.vatRatePercent in 0.0..100.0, "Invoice $id has an invalid VAT rate")
            requireThat(invoice.createdAt >= 0 && invoice.updatedAt >= 0, "Invoice $id has a negative timestamp")
            invoice.sentAt?.let { requireThat(it >= 0, "Invoice $id has a negative sent timestamp") }
            invoice.clientId?.let { requireThat(clientIds.contains(it), "Invoice $id references a missing client") }
            invoice.jobId?.let { jobId ->
                val job = jobsById[jobId] ?: fail(AppError.BACKUP_VALIDATION_FAILED, detail = "Invoice $id references a missing job")
                requireThat(invoice.currency == job.currency, "Invoice $id currency differs from its job")
            }
        }

        // Invoice items
        val itemsByInvoice = backup.invoiceItems.groupBy { it.invoiceId }
        val invoiceItemIds = HashSet<Long>()
        for (item in backup.invoiceItems) {
            requireThat(item.id > 0 && invoiceItemIds.add(item.id), "Invalid or duplicate invoice item id ${item.id}")
            requireThat(invoicesById.containsKey(item.invoiceId), "Invoice item ${item.id} references a missing invoice")
            requireThat(item.kind in setOf("LABOUR", "EXPENSES", "PARTIAL"), "Invoice item ${item.id} has an invalid kind")
            requireThat(item.totalMinor >= 0, "Invoice item ${item.id} has a negative total")
            requireThat(item.sortOrder >= 0, "Invoice item ${item.id} has a negative sort order")
            item.quantity?.let {
                requireThat(it.isFinite() && it >= 0.0, "Invoice item ${item.id} has an invalid quantity")
            }
            item.unitRateMinor?.let {
                requireThat(it >= 0, "Invoice item ${item.id} has a negative unit rate")
            }
            item.jobId?.let { requireThat(jobsById.containsKey(it), "Invoice item ${item.id} references a missing job") }
        }
        for (invoice in backup.invoices) {
            val rows = itemsByInvoice[invoice.id].orEmpty()
            requireThat(rows.isNotEmpty(), "Invoice ${invoice.id} has no line items")
            val itemSum = safeSum(rows.map { it.totalMinor })
                ?: fail(AppError.BACKUP_VALIDATION_FAILED, detail = "Invoice ${invoice.id} item total overflow")
            requireThat(
                itemSum + invoice.vatMinor == invoice.totalMinor,
                "Invoice ${invoice.id} item totals and VAT do not equal the invoice total",
            )
        }

        // Payments
        val paymentIds = HashSet<Long>()
        for (payment in backup.payments) {
            val id = payment.id
            requireThat(id > 0 && paymentIds.add(id), "Invalid or duplicate payment id $id")
            val job = jobsById[payment.jobId]
                ?: fail(AppError.BACKUP_VALIDATION_FAILED, detail = "Payment $id references a missing job")
            requireThat(validDay(payment.date), "Payment $id has an invalid date")
            requireThat(validMoney(payment.amountMinor, allowZero = false), "Payment $id has a non-positive amount")
            requireThat(payment.currency in SUPPORTED_CURRENCIES, "Payment $id has an unsupported currency")
            requireThat(payment.currency == job.currency, "Payment $id currency differs from its job")
            requireThat(
                PaymentMethod.entries.any { it.name == payment.method },
                "Payment $id has an invalid method",
            )
            requireThat(payment.createdAt >= 0 && payment.updatedAt >= 0, "Payment $id has a negative timestamp")
            payment.invoiceId?.let { invoiceId ->
                val invoice = invoicesById[invoiceId]
                    ?: fail(AppError.BACKUP_VALIDATION_FAILED, detail = "Payment $id references a missing invoice")
                val coversJob = if (invoice.jobId != null) {
                    invoice.jobId == payment.jobId
                } else {
                    itemsByInvoice[invoiceId].orEmpty().any { it.jobId == payment.jobId }
                }
                requireThat(coversJob, "Payment $id invoice belongs to a different job")
            }
        }
    }

    // ---------------------------------------------------------------------
    // DTO mapping
    // ---------------------------------------------------------------------

    private data class DatabaseSnapshot(
        val settings: BusinessSettingsEntity?,
        val clients: List<ClientEntity>,
        val workers: List<WorkerEntity>,
        val jobs: List<JobEntity>,
        val jobWorkers: List<JobWorkerEntity>,
        val payments: List<PaymentEntity>,
        val invoices: List<InvoiceEntity>,
        val invoiceItems: List<InvoiceItemEntity>,
        val jobSeries: List<JobSeriesEntity>,
    )

    private fun BusinessSettingsEntity.toDto() = SettingsDto(
        id = id,
        businessName = businessName,
        ownerName = ownerName,
        address = address,
        email = email,
        phone = phone,
        orgNumber = orgNumber,
        bankAccount = bankAccount,
        currency = currency,
        defaultPaymentTermsDays = defaultPaymentTermsDays,
        defaultHourlyRateMinor = defaultHourlyRateMinor,
        defaultInvoicePrefix = defaultInvoicePrefix,
        nextInvoiceNumber = nextInvoiceNumber,
        dateFormat = dateFormat,
        defaultPaymentMethod = defaultPaymentMethod,
        includeExpensesInSplit = includeExpensesInSplit,
        autoCheckUpdates = autoCheckUpdates,
        includePrereleases = includePrereleases,
        paymentInstructions = paymentInstructions,
        vatRegistered = vatRegistered,
        vatNumber = vatNumber,
        vatRatePercent = vatRatePercent,
        distanceUnit = distanceUnit,
        mileageRateMinor = mileageRateMinor,
    )

    private fun SettingsDto.toEntity() = BusinessSettingsEntity(
        id = id,
        businessName = businessName,
        ownerName = ownerName,
        address = address,
        email = email,
        phone = phone,
        orgNumber = orgNumber,
        bankAccount = bankAccount,
        currency = currency,
        defaultPaymentTermsDays = defaultPaymentTermsDays,
        defaultHourlyRateMinor = defaultHourlyRateMinor,
        defaultInvoicePrefix = defaultInvoicePrefix,
        nextInvoiceNumber = nextInvoiceNumber,
        dateFormat = dateFormat,
        defaultPaymentMethod = defaultPaymentMethod,
        includeExpensesInSplit = includeExpensesInSplit,
        autoCheckUpdates = autoCheckUpdates,
        includePrereleases = includePrereleases,
        paymentInstructions = paymentInstructions,
        vatRegistered = vatRegistered,
        vatNumber = vatNumber,
        vatRatePercent = vatRatePercent,
        distanceUnit = distanceUnit,
        mileageRateMinor = mileageRateMinor,
    )

    private fun ClientEntity.toDto() = ClientDto(
        id = id,
        name = name,
        companyName = companyName,
        contactPerson = contactPerson,
        email = email,
        phone = phone,
        billingAddress = billingAddress,
        orgNumber = orgNumber,
        defaultHourlyRateMinor = defaultHourlyRateMinor,
        notes = notes,
        archived = archived,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    private fun ClientDto.toEntity() = ClientEntity(
        id = id,
        name = name,
        companyName = companyName,
        contactPerson = contactPerson,
        email = email,
        phone = phone,
        billingAddress = billingAddress,
        orgNumber = orgNumber,
        defaultHourlyRateMinor = defaultHourlyRateMinor,
        notes = notes,
        archived = archived,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    private fun WorkerEntity.toDto() = WorkerDto(
        id = id,
        name = name,
        contact = contact,
        defaultPercentage = defaultPercentage,
        notes = notes,
        archived = archived,
        isOwner = isOwner,
        createdAt = createdAt,
        updatedAt = updatedAt,
        teamUid = teamUid,
    )

    private fun WorkerDto.toEntity() = WorkerEntity(
        id = id,
        name = name,
        contact = contact,
        defaultPercentage = defaultPercentage,
        notes = notes,
        archived = archived,
        isOwner = isOwner,
        createdAt = createdAt,
        updatedAt = updatedAt,
        teamUid = teamUid,
    )

    private fun JobEntity.toDto() = JobDto(
        id = id,
        jobDate = jobDate,
        clientId = clientId,
        address = address,
        description = description,
        workedWith = workedWith,
        hours = hours,
        hourlyRateMinor = hourlyRateMinor,
        additionalExpensesMinor = additionalExpensesMinor,
        notes = notes,
        status = status,
        currency = currency,
        includeExpensesInSplit = includeExpensesInSplit,
        totalMinor = totalMinor,
        splitBaseMinor = splitBaseMinor,
        createdAt = createdAt,
        updatedAt = updatedAt,
        seriesId = seriesId,
        distance = distance,
        vatRatePercent = vatRatePercent,
        vatMinor = vatMinor,
        teamJobId = teamJobId,
    )

    private fun JobDto.toEntity() = JobEntity(
        id = id,
        jobDate = jobDate,
        clientId = clientId,
        address = address,
        description = description,
        workedWith = workedWith,
        hours = hours,
        hourlyRateMinor = hourlyRateMinor,
        additionalExpensesMinor = additionalExpensesMinor,
        notes = notes,
        status = status,
        currency = currency,
        includeExpensesInSplit = includeExpensesInSplit,
        totalMinor = totalMinor,
        splitBaseMinor = splitBaseMinor,
        createdAt = createdAt,
        updatedAt = updatedAt,
        seriesId = seriesId,
        distance = distance,
        vatRatePercent = vatRatePercent,
        vatMinor = vatMinor,
        teamJobId = teamJobId,
    )

    private fun JobWorkerEntity.toDto() = JobWorkerDto(
        id = id,
        jobId = jobId,
        workerId = workerId,
        workerName = workerName,
        percentage = percentage,
        earningsMinor = earningsMinor,
        isOwner = isOwner,
        sortOrder = sortOrder,
    )

    private fun JobWorkerDto.toEntity() = JobWorkerEntity(
        id = id,
        jobId = jobId,
        workerId = workerId,
        workerName = workerName,
        percentage = percentage,
        earningsMinor = earningsMinor,
        isOwner = isOwner,
        sortOrder = sortOrder,
    )

    private fun PaymentEntity.toDto() = PaymentDto(
        id = id,
        jobId = jobId,
        invoiceId = invoiceId,
        date = date,
        amountMinor = amountMinor,
        currency = currency,
        method = method,
        reference = reference,
        notes = notes,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    private fun PaymentDto.toEntity() = PaymentEntity(
        id = id,
        jobId = jobId,
        invoiceId = invoiceId,
        date = date,
        amountMinor = amountMinor,
        currency = currency,
        method = method,
        reference = reference,
        notes = notes,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    private fun InvoiceEntity.toDto() = InvoiceDto(
        id = id,
        jobId = jobId,
        clientId = clientId,
        invoiceNumber = invoiceNumber,
        invoiceDate = invoiceDate,
        dueDate = dueDate,
        language = language,
        currency = currency,
        baseStatus = baseStatus,
        sellerName = sellerName,
        sellerOwnerName = sellerOwnerName,
        sellerAddress = sellerAddress,
        sellerEmail = sellerEmail,
        sellerPhone = sellerPhone,
        sellerOrgNumber = sellerOrgNumber,
        sellerBankAccount = sellerBankAccount,
        clientName = clientName,
        clientCompanyName = clientCompanyName,
        clientContactPerson = clientContactPerson,
        clientEmail = clientEmail,
        clientPhone = clientPhone,
        clientBillingAddress = clientBillingAddress,
        clientOrgNumber = clientOrgNumber,
        jobDescription = jobDescription,
        jobAddress = jobAddress,
        totalMinor = totalMinor,
        paymentsAtIssueMinor = paymentsAtIssueMinor,
        notes = notes,
        paymentInstructions = paymentInstructions,
        createdAt = createdAt,
        updatedAt = updatedAt,
        sentAt = sentAt,
        vatRatePercent = vatRatePercent,
        vatMinor = vatMinor,
        sellerVatNumber = sellerVatNumber,
    )

    private fun InvoiceDto.toEntity() = InvoiceEntity(
        id = id,
        jobId = jobId,
        clientId = clientId,
        invoiceNumber = invoiceNumber,
        invoiceDate = invoiceDate,
        dueDate = dueDate,
        language = language,
        currency = currency,
        baseStatus = baseStatus,
        sellerName = sellerName,
        sellerOwnerName = sellerOwnerName,
        sellerAddress = sellerAddress,
        sellerEmail = sellerEmail,
        sellerPhone = sellerPhone,
        sellerOrgNumber = sellerOrgNumber,
        sellerBankAccount = sellerBankAccount,
        clientName = clientName,
        clientCompanyName = clientCompanyName,
        clientContactPerson = clientContactPerson,
        clientEmail = clientEmail,
        clientPhone = clientPhone,
        clientBillingAddress = clientBillingAddress,
        clientOrgNumber = clientOrgNumber,
        jobDescription = jobDescription,
        jobAddress = jobAddress,
        totalMinor = totalMinor,
        paymentsAtIssueMinor = paymentsAtIssueMinor,
        notes = notes,
        paymentInstructions = paymentInstructions,
        createdAt = createdAt,
        updatedAt = updatedAt,
        sentAt = sentAt,
        vatRatePercent = vatRatePercent,
        vatMinor = vatMinor,
        sellerVatNumber = sellerVatNumber,
    )

    private fun InvoiceItemEntity.toDto() = InvoiceItemDto(
        id = id,
        invoiceId = invoiceId,
        kind = kind,
        description = description,
        quantity = quantity,
        unitRateMinor = unitRateMinor,
        totalMinor = totalMinor,
        sortOrder = sortOrder,
        jobId = jobId,
    )

    private fun InvoiceItemDto.toEntity() = InvoiceItemEntity(
        id = id,
        invoiceId = invoiceId,
        kind = kind,
        description = description,
        quantity = quantity,
        unitRateMinor = unitRateMinor,
        totalMinor = totalMinor,
        sortOrder = sortOrder,
        jobId = jobId,
    )
}
