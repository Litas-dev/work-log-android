package com.worklog.app.backup

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.repository.AppPreferences
import com.worklog.app.data.repository.ClientInput
import com.worklog.app.data.repository.InvoiceInput
import com.worklog.app.data.repository.JobInput
import com.worklog.app.data.repository.JobWorkerInput
import com.worklog.app.data.repository.PaymentInput
import com.worklog.app.data.repository.PreferencesRepository
import com.worklog.app.data.repository.WorkLogRepository
import com.worklog.app.data.repository.WorkerInput
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.AppException
import com.worklog.app.domain.model.AppLanguage
import com.worklog.app.domain.model.InvoiceBaseStatus
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.PaymentMethod
import com.worklog.app.domain.model.WorkedWith
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.math.BigDecimal
import java.nio.file.Files
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupServiceTest {

    private lateinit var context: Context
    private lateinit var database: WorkLogDatabase
    private lateinit var repository: WorkLogRepository

    private val preferences: PreferencesRepository get() = TestPreferences.repository

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        database = newDatabase()
        repository = WorkLogRepository(database)
        repository.initialize()
        preferences.replace(AppPreferences(languageTag = "en", themeKey = "system", onboardingComplete = true))
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun newDatabase(): WorkLogDatabase =
        Room.inMemoryDatabaseBuilder(context, WorkLogDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    private suspend fun populateSampleData(repo: WorkLogRepository): SampleIds {
        val base = repo.getSettingsOrDefault()
        repo.saveSettings(
            base.copy(
                businessName = "Example Cleaning Ltd",
                ownerName = "Jonas Jonaitis",
                address = "1 Market Street, Leeds, LS1 1AA",
                email = "billing@example.test",
                phone = "+44 20 0000 0000",
                orgNumber = "12345678",
                bankAccount = "GB12 TEST 1234 5678",
                currency = "GBP",
                defaultPaymentTermsDays = 14,
                defaultHourlyRateMinor = 3000,
                defaultInvoicePrefix = "INV-",
                nextInvoiceNumber = 1,
                dateFormat = "YMD",
                defaultPaymentMethod = "BANK_TRANSFER",
                includeExpensesInSplit = false,
                paymentInstructions = "Please pay by bank transfer.",
            ),
        )

        val clientId = repo.saveClient(
            ClientInput(
                name = "Acme, Ltd",
                companyName = "Acme Holdings",
                contactPerson = "Jane Smith",
                email = "jane@acme.test",
                phone = "0113 000 0000",
                billingAddress = "2 River Road, York",
                orgNumber = "87654321",
                defaultHourlyRateMinor = 3500,
                notes = "Prefers email",
            ),
            null,
        )
        val archivedClientId = repo.saveClient(ClientInput(name = "Old Client", notes = "Archived client"), null)
        repo.setClientArchived(archivedClientId, true)

        val workerId = repo.saveWorker(
            WorkerInput(
                name = "Ruth \"R\" O'Connor",
                contact = "ruth@example.test",
                defaultPercentage = BigDecimal("50"),
                notes = "Trusted colleague",
            ),
            null,
        )
        val ownerId = repo.dao.getOwnerWorker()!!.id

        val jobId = repo.saveJob(
            JobInput(
                jobDate = LocalDate.of(2026, 12, 19).toEpochDay(),
                clientId = clientId,
                address = "10 Job Street, Leeds",
                description = "Deep clean, kitchen and stairs",
                workedWith = WorkedWith.WITH_COLLEAGUE,
                hours = BigDecimal("4"),
                hourlyRateMinor = 3000,
                additionalExpensesMinor = 1000,
                notes = "Bring own supplies",
                status = JobStatus.COMPLETED,
                includeExpensesInSplit = false,
                workers = listOf(
                    JobWorkerInput(ownerId, BigDecimal("50")),
                    JobWorkerInput(workerId, BigDecimal("50")),
                ),
            ),
            null,
        )

        repo.savePayment(
            PaymentInput(
                jobId = jobId,
                date = LocalDate.of(2026, 12, 19).toEpochDay(),
                amountMinor = 3000,
                method = PaymentMethod.BANK_TRANSFER,
                reference = "TX-001",
                notes = "First part",
            ),
        )
        repo.savePayment(
            PaymentInput(
                jobId = jobId,
                date = LocalDate.of(2026, 12, 20).toEpochDay(),
                amountMinor = 5000,
                method = PaymentMethod.CASH,
                reference = "",
                notes = "",
            ),
        )

        val invoice1 = repo.createInvoice(
            InvoiceInput(
                jobId = jobId,
                invoiceDate = LocalDate.of(2026, 12, 20).toEpochDay(),
                dueDate = LocalDate.of(2027, 1, 3).toEpochDay(),
                language = AppLanguage.LITHUANIAN,
                billingAmountMinor = 8000,
                notes = "Stage one",
                paymentInstructions = "Bank transfer only",
                saveAsDraft = true,
                allowAdditionalInvoice = false,
            ),
        )
        val invoice2 = repo.createInvoice(
            InvoiceInput(
                jobId = jobId,
                invoiceDate = LocalDate.of(2026, 12, 21).toEpochDay(),
                dueDate = LocalDate.of(2027, 1, 4).toEpochDay(),
                language = AppLanguage.ENGLISH,
                billingAmountMinor = 5000,
                notes = "Stage two",
                paymentInstructions = "Bank transfer only",
                saveAsDraft = false,
                allowAdditionalInvoice = true,
            ),
        )
        repo.updateInvoiceStatus(invoice2, InvoiceBaseStatus.SENT)
        repo.savePayment(
            PaymentInput(
                jobId = jobId,
                invoiceId = invoice2,
                date = LocalDate.of(2026, 12, 22).toEpochDay(),
                amountMinor = 2000,
                method = PaymentMethod.CARD,
                reference = "CARD-77",
                notes = "Card terminal",
            ),
        )

        // Archive the colleague after the job was recorded. The job snapshot must keep her link.
        repo.setWorkerArchived(workerId, true)

        return SampleIds(clientId, archivedClientId, ownerId, workerId, jobId, invoice1, invoice2)
    }

    @Test
    fun exportThenRestore_roundTripsAllRowsExactlyAndReplacesExistingData() = runBlocking {
        val sourceRepo = repository
        populateSampleData(sourceRepo)
        preferences.replace(AppPreferences(languageTag = "lt", themeKey = "dark", onboardingComplete = true))

        val service = BackupService(database, preferences)
        val json = service.exportBackupJson("1.0.0", 1)

        val root = JSONObject(json)
        assertEquals(2, root.getInt("formatVersion"))
        assertEquals("1.0.0", root.getString("appVersion"))
        assertEquals(1, root.getInt("appVersionCode"))
        assertEquals(4, root.getInt("databaseSchemaVersion"))
        assertTrue(root.getString("createdAt").endsWith("Z"))
        assertEquals(2, root.getJSONObject("counts").getInt("clients"))
        assertEquals(2, root.getJSONObject("counts").getInt("workers"))
        assertEquals(1, root.getJSONObject("counts").getInt("jobs"))
        assertEquals(2, root.getJSONObject("counts").getInt("jobWorkers"))
        assertEquals(3, root.getJSONObject("counts").getInt("payments"))
        assertEquals(2, root.getJSONObject("counts").getInt("invoices"))
        assertEquals(2, root.getJSONObject("counts").getInt("invoiceItems"))

        val targetDatabase = newDatabase()
        try {
            val targetRepo = WorkLogRepository(targetDatabase)
            targetRepo.initialize()
            // Pre-existing rows in the target must be replaced, not merged.
            targetRepo.saveClient(ClientInput(name = "Should disappear"), null)
            targetRepo.saveClient(ClientInput(name = "Extra before restore"), null)
            targetRepo.saveWorker(WorkerInput(name = "Extra worker", defaultPercentage = BigDecimal("10")), null)

            val targetService = BackupService(targetDatabase, preferences)
            val summary = targetService.restoreBackupJson(json)

            assertEquals("1.0.0", summary.appVersion)
            assertEquals(2, summary.clients)
            assertEquals(2, summary.workers)
            assertEquals(1, summary.jobs)
            assertEquals(3, summary.payments)
            assertEquals(2, summary.invoices)
            assertTrue(summary.backupCreatedAt.endsWith("Z"))

            // Every table must equal the source, including IDs, snapshots, links and timestamps.
            assertEquals(sourceRepo.dao.getAllClients(), targetRepo.dao.getAllClients())
            assertEquals(sourceRepo.dao.getAllWorkers(), targetRepo.dao.getAllWorkers())
            assertEquals(sourceRepo.dao.getAllJobs(), targetRepo.dao.getAllJobs())
            assertEquals(sourceRepo.dao.getAllJobWorkers(), targetRepo.dao.getAllJobWorkers())
            assertEquals(sourceRepo.dao.getAllPayments(), targetRepo.dao.getAllPayments())
            assertEquals(sourceRepo.dao.getAllInvoices(), targetRepo.dao.getAllInvoices())
            assertEquals(sourceRepo.dao.getAllInvoiceItems(), targetRepo.dao.getAllInvoiceItems())
            assertEquals(sourceRepo.dao.getSettings(), targetRepo.dao.getSettings())

            // IDs from the backup are reused, so check replacement by names, not by fresh IDs.
            assertTrue(
                targetRepo.dao.getAllClients().none {
                    it.name == "Should disappear" || it.name == "Extra before restore"
                },
            )
            assertTrue(targetRepo.dao.getAllWorkers().none { it.name == "Extra worker" })
            assertEquals(1, targetRepo.dao.getAllJobs().single().let { it.id })
            assertEquals(10_000L, targetRepo.dao.getAllPayments().sumOf { it.amountMinor })
            // Two pre-invoice payments were linked to invoice 1 and the third to invoice 2.
            assertEquals(3, targetRepo.dao.getAllPayments().count { it.invoiceId != null })
            val restoredInvoices = targetRepo.dao.getAllInvoices().associateBy { it.id }
            assertEquals(
                8_000L,
                targetRepo.dao.getAllPayments().filter { it.invoiceId != null }.sumOf { pay ->
                    if (restoredInvoices[pay.invoiceId]!!.id == restoredInvoices.values.first { it.language == "lt" }.id) pay.amountMinor else 0L
                },
            )
            assertEquals(
                AppPreferences(languageTag = "lt", themeKey = "dark", onboardingComplete = true),
                preferences.snapshot(),
            )
        } finally {
            targetDatabase.close()
        }
    }

    @Test
    fun malformedJson_isRejectedWithoutChangingExistingData() = runBlocking {
        populateSampleData(repository)
        val before = snapshotCounts(database)
        val json = BackupService(database, preferences).exportBackupJson("1.0.0", 1)

        assertRestoreFails(json.dropLast(5), AppError.BACKUP_INVALID)
        assertRestoreFails("", AppError.BACKUP_INVALID)
        assertRestoreFails("[]", AppError.BACKUP_INVALID)
        assertRestoreFails("{\"formatVersion\":1}", AppError.BACKUP_INVALID)

        assertEquals(before, snapshotCounts(database))
        assertEquals("Example Cleaning Ltd", repository.dao.getSettings()!!.businessName)
    }

    @Test
    fun missingOrUnsupportedFormatVersion_isRejectedWithoutChangingExistingData() = runBlocking {
        populateSampleData(repository)
        val before = snapshotCounts(database)
        val json = BackupService(database, preferences).exportBackupJson("1.0.0", 1)

        assertRestoreFails(mutate(json) { it.remove("formatVersion") }, AppError.BACKUP_VERSION_UNSUPPORTED)
        assertRestoreFails(mutate(json) { it.put("formatVersion", 3) }, AppError.BACKUP_VERSION_UNSUPPORTED)
        assertRestoreFails(mutate(json) { it.put("formatVersion", "1") }, AppError.BACKUP_VERSION_UNSUPPORTED)
        assertRestoreFails(mutate(json) { it.put("databaseSchemaVersion", 999) }, AppError.BACKUP_VERSION_UNSUPPORTED)

        assertEquals(before, snapshotCounts(database))
    }

    @Test
    fun versionOneBackupWithoutNewFields_stillRestores() = runBlocking {
        populateSampleData(repository)
        val json = BackupService(database, preferences).exportBackupJson("1.1.1", 8)
        // Rebuild the file the way app 1.1.x wrote it: format 1, without the fields added in format 2.
        val v1 = mutate(json) { root ->
            root.put("formatVersion", 1)
            root.put("databaseSchemaVersion", 3)
            root.remove("jobSeries")
            root.getJSONObject("counts").remove("jobSeries")
            val settings = root.getJSONObject("settings")
            listOf("vatRegistered", "vatNumber", "vatRatePercent", "distanceUnit", "mileageRateMinor").forEach { settings.remove(it) }
            val jobs = root.getJSONArray("jobs")
            for (i in 0 until jobs.length()) {
                listOf("seriesId", "distance", "vatRatePercent", "vatMinor").forEach { jobs.getJSONObject(i).remove(it) }
            }
            val invoices = root.getJSONArray("invoices")
            for (i in 0 until invoices.length()) {
                listOf("vatRatePercent", "vatMinor", "sellerVatNumber").forEach { invoices.getJSONObject(i).remove(it) }
            }
            val items = root.getJSONArray("invoiceItems")
            for (i in 0 until items.length()) items.getJSONObject(i).remove("jobId")
        }
        val before = snapshotCounts(database)
        BackupService(database, preferences).restoreBackupJson(v1)
        assertEquals(before, snapshotCounts(database))
        val settings = repository.dao.getSettings()!!
        assertEquals(false, settings.vatRegistered)
        assertEquals("MI", settings.distanceUnit)
        assertEquals(0L, repository.dao.getAllJobs().sumOf { it.vatMinor })
    }

    @Test
    fun invalidPercentages_areRejectedWithoutChangingExistingData() = runBlocking {
        populateSampleData(repository)
        val before = snapshotCounts(database)
        val json = BackupService(database, preferences).exportBackupJson("1.0.0", 1)

        val badSum = mutate(json) { root ->
            val workers = root.getJSONArray("jobWorkers")
            workers.getJSONObject(0).put("percentage", 49.0)
        }
        assertRestoreFails(badSum, AppError.BACKUP_VALIDATION_FAILED)

        val negative = mutate(json) { root ->
            root.getJSONArray("jobWorkers").getJSONObject(0).put("percentage", -1.0)
        }
        assertRestoreFails(negative, AppError.BACKUP_VALIDATION_FAILED)

        val wrongEarnings = mutate(json) { root ->
            root.getJSONArray("jobWorkers").getJSONObject(0).put("earningsMinor", 5999)
        }
        assertRestoreFails(wrongEarnings, AppError.BACKUP_VALIDATION_FAILED)

        assertEquals(before, snapshotCounts(database))
    }

    @Test
    fun brokenForeignKeys_areRejectedWithoutChangingExistingData() = runBlocking {
        populateSampleData(repository)
        val before = snapshotCounts(database)
        val json = BackupService(database, preferences).exportBackupJson("1.0.0", 1)

        assertRestoreFails(
            mutate(json) { it.getJSONArray("payments").getJSONObject(0).put("jobId", 999_999) },
            AppError.BACKUP_VALIDATION_FAILED,
        )
        assertRestoreFails(
            mutate(json) { it.getJSONArray("jobs").getJSONObject(0).put("clientId", 999_999) },
            AppError.BACKUP_VALIDATION_FAILED,
        )
        assertRestoreFails(
            mutate(json) { it.getJSONArray("jobWorkers").getJSONObject(0).put("workerId", 999_999) },
            AppError.BACKUP_VALIDATION_FAILED,
        )
        assertRestoreFails(
            mutate(json) { it.getJSONArray("payments").getJSONObject(0).put("invoiceId", 999_999) },
            AppError.BACKUP_VALIDATION_FAILED,
        )
        assertRestoreFails(
            mutate(json) { it.getJSONArray("invoiceItems").getJSONObject(0).put("invoiceId", 999_999) },
            AppError.BACKUP_VALIDATION_FAILED,
        )

        // A payment may only point to an invoice of its own job. Invoice 1 belongs to the job and
        // invoice 2 as well, so point the payment at a non-existent job/invoice pair via a changed job.
        val wrongInvoiceJob = mutate(json) { root ->
            root.getJSONArray("payments").getJSONObject(0).put("invoiceId", root.getJSONArray("invoices").getJSONObject(1).getInt("id"))
            root.getJSONArray("payments").getJSONObject(0).put("jobId", 999_999)
        }
        assertRestoreFails(wrongInvoiceJob, AppError.BACKUP_VALIDATION_FAILED)

        assertEquals(before, snapshotCounts(database))
    }

    @Test
    fun negativePaymentAndAmounts_areRejectedWithoutChangingExistingData() = runBlocking {
        populateSampleData(repository)
        val before = snapshotCounts(database)
        val json = BackupService(database, preferences).exportBackupJson("1.0.0", 1)

        assertRestoreFails(
            mutate(json) { it.getJSONArray("payments").getJSONObject(0).put("amountMinor", -100) },
            AppError.BACKUP_VALIDATION_FAILED,
        )
        assertRestoreFails(
            mutate(json) { it.getJSONArray("jobs").getJSONObject(0).put("hourlyRateMinor", -1) },
            AppError.BACKUP_VALIDATION_FAILED,
        )
        assertRestoreFails(
            mutate(json) { it.getJSONArray("invoices").getJSONObject(0).put("totalMinor", 0) },
            AppError.BACKUP_VALIDATION_FAILED,
        )
        assertRestoreFails(
            mutate(json) { it.getJSONArray("jobs").getJSONObject(0).put("hours", 0.0) },
            AppError.BACKUP_VALIDATION_FAILED,
        )
        assertRestoreFails(
            mutate(json) { it.getJSONObject("settings").put("currency", "USD") },
            AppError.BACKUP_VALIDATION_FAILED,
        )

        assertEquals(before, snapshotCounts(database))
    }

    @Test
    fun duplicateInvoiceNumberAndDuplicateIds_areRejectedWithoutChangingExistingData() = runBlocking {
        populateSampleData(repository)
        val before = snapshotCounts(database)
        val json = BackupService(database, preferences).exportBackupJson("1.0.0", 1)

        val duplicateNumber = mutate(json) { root ->
            val invoices = root.getJSONArray("invoices")
            invoices.getJSONObject(1).put("invoiceNumber", invoices.getJSONObject(0).getString("invoiceNumber"))
        }
        assertRestoreFails(duplicateNumber, AppError.BACKUP_VALIDATION_FAILED)

        val duplicatePaymentId = mutate(json) { root ->
            val payments = root.getJSONArray("payments")
            payments.getJSONObject(1).put("id", payments.getJSONObject(0).getLong("id"))
        }
        assertRestoreFails(duplicatePaymentId, AppError.BACKUP_VALIDATION_FAILED)

        val duplicateClientId = mutate(json) { root ->
            val clients = root.getJSONArray("clients")
            clients.getJSONObject(1).put("id", clients.getJSONObject(0).getLong("id"))
        }
        assertRestoreFails(duplicateClientId, AppError.BACKUP_VALIDATION_FAILED)

        assertEquals(before, snapshotCounts(database))
    }

    @Test
    fun missingOrDuplicateOwner_areRejectedWithoutChangingExistingData() = runBlocking {
        populateSampleData(repository)
        val before = snapshotCounts(database)
        val json = BackupService(database, preferences).exportBackupJson("1.0.0", 1)

        val noOwner = mutate(json) { root ->
            val workers = root.getJSONArray("workers")
            for (i in 0 until workers.length()) workers.getJSONObject(i).put("isOwner", false)
        }
        assertRestoreFails(noOwner, AppError.BACKUP_VALIDATION_FAILED)

        val twoOwners = mutate(json) { root ->
            val workers = root.getJSONArray("workers")
            for (i in 0 until workers.length()) workers.getJSONObject(i).put("isOwner", true)
        }
        assertRestoreFails(twoOwners, AppError.BACKUP_VALIDATION_FAILED)

        assertEquals(before, snapshotCounts(database))
    }

    @Test
    fun countMismatchAndInvalidEnums_areRejectedWithoutChangingExistingData() = runBlocking {
        populateSampleData(repository)
        val before = snapshotCounts(database)
        val json = BackupService(database, preferences).exportBackupJson("1.0.0", 1)

        assertRestoreFails(
            mutate(json) { it.getJSONObject("counts").put("jobs", 99) },
            AppError.BACKUP_VALIDATION_FAILED,
        )
        assertRestoreFails(
            mutate(json) { it.getJSONArray("jobs").getJSONObject(0).put("status", "FINISHED") },
            AppError.BACKUP_VALIDATION_FAILED,
        )
        assertRestoreFails(
            mutate(json) { it.getJSONArray("invoices").getJSONObject(0).put("language", "de") },
            AppError.BACKUP_VALIDATION_FAILED,
        )
        assertRestoreFails(
            mutate(json) { it.getJSONArray("payments").getJSONObject(0).put("method", "CRYPTO") },
            AppError.BACKUP_VALIDATION_FAILED,
        )
        assertRestoreFails(
            mutate(json) { it.getJSONArray("jobs").getJSONObject(0).put("totalMinor", 999_999) },
            AppError.BACKUP_VALIDATION_FAILED,
        )
        assertRestoreFails(
            mutate(json) { it.getJSONObject("preferences").put("languageTag", "fr") },
            AppError.BACKUP_VALIDATION_FAILED,
        )

        assertEquals(before, snapshotCounts(database))
    }

    @Test
    fun exportOfEmptyButInitialisedDatabase_isValidAndRestorable() = runBlocking {
        val service = BackupService(database, preferences)
        val json = service.exportBackupJson("1.0.0-debug", 1)
        val summary = service.restoreBackupJson(json)
        assertEquals(0, summary.clients)
        assertEquals(1, summary.workers) // seeded owner
        assertEquals(0, summary.jobs)
        assertEquals(0, summary.payments)
        assertEquals(0, summary.invoices)
        assertEquals(1, repository.dao.getOwnerWorker()!!.id)
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private data class SampleIds(
        val clientId: Long,
        val archivedClientId: Long,
        val ownerId: Long,
        val workerId: Long,
        val jobId: Long,
        val invoice1: Long,
        val invoice2: Long,
    )

    private suspend fun assertRestoreFails(json: String, expected: AppError) {
        val error = assertThrows(AppException::class.java) {
            runBlocking { BackupService(database, preferences).restoreBackupJson(json) }
        }
        assertEquals(expected, error.error)
    }

    private fun mutate(json: String, block: (JSONObject) -> Unit): String {
        val root = JSONObject(json)
        block(root)
        return root.toString()
    }

    private suspend fun snapshotCounts(db: WorkLogDatabase): List<Int> {
        val dao = db.workLogDao()
        return listOf(
            dao.getAllClients().size,
            dao.getAllWorkers().size,
            dao.getAllJobs().size,
            dao.getAllJobWorkers().size,
            dao.getAllPayments().size,
            dao.getAllInvoices().size,
            dao.getAllInvoiceItems().size,
        )
    }

    /**
     * DataStore keeps one process-wide instance bound to the files directory where it was first
     * created. Robolectric deletes each test's sandbox, so the backup tests give DataStore a
     * stable directory that lasts for the whole test class.
     */
    private object TestPreferences {
        private val directory: File by lazy {
            Files.createTempDirectory("worklog-backup-prefs").toFile().also { it.deleteOnExit() }
        }
        private val stableContext: Context by lazy {
            object : ContextWrapper(ApplicationProvider.getApplicationContext()) {
                override fun getApplicationContext(): Context = this
                override fun getFilesDir(): File = directory
            }
        }
        val repository: PreferencesRepository by lazy { PreferencesRepository(stableContext) }
    }
}
