package com.worklog.app.test

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.worklog.app.backup.BackupService
import com.worklog.app.data.database.TeamDayOffEntity
import com.worklog.app.data.database.TeamPaymentEntity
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
import com.worklog.app.domain.model.InvoiceBaseStatus
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.PaymentMethod
import com.worklog.app.domain.model.WorkedWith
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Runs against real Android SQLite and DataStore on a device/emulator:
 *  - data survives closing and reopening the database;
 *  - a v1 database migrates to v2 with its rows and new defaults intact;
 *  - backup export -> tamper rejection -> full restore works transactionally.
 */
@RunWith(AndroidJUnit4::class)
class DatabaseBackupAndMigrationInstrumentedTest {

    private lateinit var context: Context
    private val dbNames = mutableListOf<String>()
    private val openDatabases = mutableListOf<WorkLogDatabase>()

    private val day = LocalDate.of(2026, 12, 19).toEpochDay()
    private val day2 = LocalDate.of(2026, 12, 20).toEpochDay()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        openDatabases.forEach { runCatching { it.close() } }
        dbNames.forEach { name ->
            context.deleteDatabase(name)
        }
    }

    private fun newFileDatabase(name: String): WorkLogDatabase {
        context.deleteDatabase(name)
        dbNames += name
        val db = Room.databaseBuilder(context, WorkLogDatabase::class.java, name)
            .allowMainThreadQueries()
            .addMigrations(
                WorkLogDatabase.MIGRATION_1_2,
                WorkLogDatabase.MIGRATION_2_3,
                WorkLogDatabase.MIGRATION_3_4,
                WorkLogDatabase.MIGRATION_4_5,
                WorkLogDatabase.MIGRATION_5_6,
                WorkLogDatabase.MIGRATION_6_7,
                WorkLogDatabase.MIGRATION_7_8,
            )
            .build()
        openDatabases += db
        return db
    }

    private suspend fun seedSample(repo: WorkLogRepository): Long {
        repo.initialize()
        repo.saveSettings(
            repo.getSettingsOrDefault().copy(
                businessName = "Example Cleaning Ltd",
                ownerName = "Jonas Jonaitis",
                address = "1 Market Street, Leeds",
                email = "billing@example.test",
                bankAccount = "GB12 TEST 1234",
                currency = "GBP",
                defaultPaymentTermsDays = 14,
                defaultInvoicePrefix = "INV-",
                nextInvoiceNumber = 1,
            ),
        )
        val clientId = repo.saveClient(
            ClientInput(
                name = "Acme Ltd",
                companyName = "Acme Holdings",
                email = "jane@acme.test",
                billingAddress = "2 River Road, York",
            ),
            null,
        )
        repo.saveWorker(WorkerInput(name = "Ruth", defaultPercentage = BigDecimal("50")), null)
        val ownerId = repo.dao.getOwnerWorker()!!.id
        val ruthId = repo.dao.getAllWorkers().first { !it.isOwner }.id
        val jobId = repo.saveJob(
            JobInput(
                jobDate = day,
                clientId = clientId,
                address = "10 Job Street",
                description = "Deep clean, kitchen and stairs",
                workedWith = WorkedWith.WITH_COLLEAGUE,
                hours = BigDecimal("4"),
                hourlyRateMinor = 3000,
                additionalExpensesMinor = 1000,
                notes = "Bring supplies",
                status = JobStatus.COMPLETED,
                includeExpensesInSplit = true,
                workers = listOf(
                    JobWorkerInput(ownerId, BigDecimal("50")),
                    JobWorkerInput(ruthId, BigDecimal("50")),
                ),
            ),
            null,
        )
        val paymentId = repo.savePayment(
            PaymentInput(
                jobId = jobId,
                date = day,
                amountMinor = 3000,
                method = PaymentMethod.BANK_TRANSFER,
                reference = "TX-1",
            ),
        )
        assertTrue(paymentId > 0)
        repo.createInvoice(
            InvoiceInput(
                jobId = jobId,
                invoiceDate = day,
                dueDate = day + 14,
                billingAmountMinor = 13_000,
                notes = "Спасибо",
                paymentInstructions = "Оплатить переводом",
            ),
        )
        return jobId
    }

    @Test
    fun realDatabaseDataSurvivesCloseAndReopen() = runBlocking {
        val name = "instrumented-persistence.db"
        var db = newFileDatabase(name)
        var repo = WorkLogRepository(db)
        val jobId = seedSample(repo)

        assertEquals(1, repo.dao.getAllClients().size)
        assertEquals(2, repo.dao.getAllWorkers().size)
        assertEquals(13_000L, repo.dao.getJob(jobId)!!.totalMinor)
        assertEquals(1, repo.dao.getInvoicesForJob(jobId).size)
        assertEquals(3000L, repo.dao.getPaymentsForJobNow(jobId).single().amountMinor)

        db.close()
        openDatabases.remove(db)

        // Reopen the same file. initialize() must not duplicate the owner or overwrite settings.
        db = newFileDatabaseAfterReopen(name)
        repo = WorkLogRepository(db)
        repo.initialize()

        assertEquals("Example Cleaning Ltd", repo.getSettingsOrDefault().businessName)
        assertEquals("Acme Ltd", repo.dao.getAllClients().single().name)
        assertEquals("Ruth", repo.dao.getAllWorkers().first { !it.isOwner }.name)
        assertEquals(2, repo.dao.getAllWorkers().size)
        assertEquals(1, repo.dao.getAllJobs().size)
        val job = repo.dao.getJob(jobId)!!
        assertEquals(13_000L, job.totalMinor)
        assertEquals(listOf(6500L, 6500L), repo.dao.getJobWorkers(jobId).map { it.earningsMinor }.sorted())
        val payment = repo.dao.getPaymentsForJobNow(jobId).single()
        assertEquals("TX-1", payment.reference)
        assertEquals("GBP", payment.currency)

        val invoice = repo.getInvoiceForPdf(repo.dao.getInvoicesForJob(jobId).single().id)
        assertEquals(10_000L, invoice.financials.balanceMinor)
        assertEquals(InvoiceBaseStatus.READY.name, invoice.invoice.baseStatus)
    }

    private fun newFileDatabaseAfterReopen(name: String): WorkLogDatabase {
        val db = Room.databaseBuilder(context, WorkLogDatabase::class.java, name)
            .allowMainThreadQueries()
            .addMigrations(
                WorkLogDatabase.MIGRATION_1_2,
                WorkLogDatabase.MIGRATION_2_3,
                WorkLogDatabase.MIGRATION_3_4,
                WorkLogDatabase.MIGRATION_4_5,
                WorkLogDatabase.MIGRATION_5_6,
                WorkLogDatabase.MIGRATION_6_7,
                WorkLogDatabase.MIGRATION_7_8,
            )
            .build()
        openDatabases += db
        return db
    }

    @Test
    fun backupRestore_roundTripIsCompleteAndTamperedBackupChangesNothing() = runBlocking {
        val db = newFileDatabase("instrumented-backup.db")
        val repo = WorkLogRepository(db)
        val jobId = seedSample(repo)
        val prefs = PreferencesRepository(context)
        prefs.replace(AppPreferences(languageTag = "ru", themeKey = "dark", onboardingComplete = true))
        val backup = BackupService(db, prefs)

        val json = backup.exportBackupJson("1.0.0", 1)
        val root = JSONObject(json)
        assertEquals(2, root.getInt("formatVersion"))
        assertEquals(8, root.getInt("databaseSchemaVersion"))
        assertEquals(1, root.getJSONArray("clients").length())
        assertEquals(1, root.getJSONArray("jobs").length())
        assertEquals(2, root.getJSONArray("jobWorkers").length())
        assertEquals(1, root.getJSONArray("payments").length())
        assertEquals(1, root.getJSONArray("invoices").length())
        assertEquals(2, root.getJSONArray("invoiceItems").length())
        assertEquals(1, root.getJSONObject("counts").getInt("clients"))

        // A later change that must disappear after a valid restore.
        repo.saveClient(ClientInput(name = "After Export Client"), null)

        // Tampered money breaks validation before any write.
        val tampered = JSONObject(json)
        tampered.getJSONArray("jobs").getJSONObject(0).put("totalMinor", 1L)
        val failure = runCatching { backup.restoreBackupJson(tampered.toString()) }.exceptionOrNull()
        assertTrue("Tampered backup must throw AppException", failure is AppException)
        assertEquals(AppError.BACKUP_VALIDATION_FAILED, (failure as AppException).error)
        assertEquals("After Export Client", repo.dao.getAllClients().first { it.name == "After Export Client" }.name)
        assertEquals(2, repo.dao.getAllClients().size)
        assertEquals(13_000L, repo.dao.getJob(jobId)!!.totalMinor)

        // A different backup format version is rejected without changing anything.
        val badVersion = JSONObject(json).put("formatVersion", 99)
        assertEquals(
            AppError.BACKUP_VERSION_UNSUPPORTED,
            (runCatching { backup.restoreBackupJson(badVersion.toString()) }.exceptionOrNull() as AppException).error,
        )
        assertEquals(2, repo.dao.getAllClients().size)

        // Valid restore replaces all tables and preferences with the exported snapshot.
        val restored = backup.restoreBackupJson(json)
        assertEquals(1, restored.clients)
        assertEquals(1, restored.jobs)
        assertEquals(1, restored.invoices)
        assertEquals(1, repo.dao.getAllClients().size)
        assertEquals("Acme Ltd", repo.dao.getAllClients().single().name)
        assertEquals("Example Cleaning Ltd", repo.getSettingsOrDefault().businessName)
        assertEquals(repo.dao.getInvoicesForJob(jobId).single().invoiceNumber, "INV-001")
        val restoredPrefs = prefs.snapshot()
        assertEquals("ru", restoredPrefs.languageTag)
        assertEquals("dark", restoredPrefs.themeKey)
        assertTrue(restoredPrefs.onboardingComplete)

        // Foreign keys and totals still line up after restore.
        val job = repo.dao.getJob(jobId)!!
        assertEquals(13_000L, job.totalMinor)
        assertEquals(13_000L, repo.dao.getJobWorkers(jobId).sumOf { it.earningsMinor })
        assertEquals(10_000L, repo.getInvoiceForPdf(repo.dao.getInvoicesForJob(jobId).single().id).financials.balanceMinor)

        // Restore settings that differ from the current app values, then export again to confirm.
        val second = backup.exportBackupJson("1.0.0", 1)
        assertEquals(JSONObject(second).getJSONArray("clients").length(), 1)
        assertFalse(second.isEmpty())
        assertFalse(json.contains("password", ignoreCase = true))
    }

    @Test
    fun versionOneDatabaseMigratesToTheCurrentVersionWithRowsPreserved() = runBlocking {
        val name = "instrumented-migration.db"
        val path = context.getDatabasePath(name)
        path.parentFile?.mkdirs()
        if (path.exists()) path.delete()
        dbNames += name

        val now = 1_767_000_000_000L
        SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS `clients` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `companyName` TEXT NOT NULL, `contactPerson` TEXT NOT NULL, `email` TEXT NOT NULL, `phone` TEXT NOT NULL, `billingAddress` TEXT NOT NULL, `orgNumber` TEXT NOT NULL, `defaultHourlyRateMinor` INTEGER, `notes` TEXT NOT NULL, `archived` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_clients_name` ON `clients` (`name`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `workers` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `contact` TEXT NOT NULL, `defaultPercentage` REAL, `notes` TEXT NOT NULL, `archived` INTEGER NOT NULL, `isOwner` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_workers_name` ON `workers` (`name`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `jobs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `jobDate` INTEGER NOT NULL, `clientId` INTEGER, `address` TEXT NOT NULL, `description` TEXT NOT NULL, `workedWith` TEXT NOT NULL, `hours` REAL NOT NULL, `hourlyRateMinor` INTEGER NOT NULL, `additionalExpensesMinor` INTEGER NOT NULL, `notes` TEXT NOT NULL, `status` TEXT NOT NULL, `currency` TEXT NOT NULL, `totalMinor` INTEGER NOT NULL, `splitBaseMinor` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, FOREIGN KEY(`clientId`) REFERENCES `clients`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_jobs_clientId` ON `jobs` (`clientId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_jobs_jobDate` ON `jobs` (`jobDate`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_jobs_status` ON `jobs` (`status`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `job_workers` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `jobId` INTEGER NOT NULL, `workerId` INTEGER, `workerName` TEXT NOT NULL, `percentage` REAL NOT NULL, `earningsMinor` INTEGER NOT NULL, `isOwner` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, FOREIGN KEY(`jobId`) REFERENCES `jobs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`workerId`) REFERENCES `workers`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_job_workers_jobId` ON `job_workers` (`jobId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_job_workers_workerId` ON `job_workers` (`workerId`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `payments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `jobId` INTEGER NOT NULL, `invoiceId` INTEGER, `date` INTEGER NOT NULL, `amountMinor` INTEGER NOT NULL, `method` TEXT NOT NULL, `reference` TEXT NOT NULL, `notes` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, FOREIGN KEY(`jobId`) REFERENCES `jobs`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , FOREIGN KEY(`invoiceId`) REFERENCES `invoices`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_payments_jobId` ON `payments` (`jobId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_payments_invoiceId` ON `payments` (`invoiceId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_payments_date` ON `payments` (`date`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `invoices` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `jobId` INTEGER, `invoiceNumber` TEXT NOT NULL, `invoiceDate` INTEGER NOT NULL, `dueDate` INTEGER NOT NULL, `language` TEXT NOT NULL, `currency` TEXT NOT NULL, `baseStatus` TEXT NOT NULL, `sellerName` TEXT NOT NULL, `sellerOwnerName` TEXT NOT NULL, `sellerAddress` TEXT NOT NULL, `sellerEmail` TEXT NOT NULL, `sellerPhone` TEXT NOT NULL, `sellerOrgNumber` TEXT NOT NULL, `sellerBankAccount` TEXT NOT NULL, `clientName` TEXT NOT NULL, `clientCompanyName` TEXT NOT NULL, `clientContactPerson` TEXT NOT NULL, `clientEmail` TEXT NOT NULL, `clientPhone` TEXT NOT NULL, `clientBillingAddress` TEXT NOT NULL, `clientOrgNumber` TEXT NOT NULL, `jobDescription` TEXT NOT NULL, `jobAddress` TEXT NOT NULL, `totalMinor` INTEGER NOT NULL, `notes` TEXT NOT NULL, `paymentInstructions` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `sentAt` INTEGER, FOREIGN KEY(`jobId`) REFERENCES `jobs`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_invoices_invoiceNumber` ON `invoices` (`invoiceNumber`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoices_jobId` ON `invoices` (`jobId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoices_invoiceDate` ON `invoices` (`invoiceDate`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `invoice_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `invoiceId` INTEGER NOT NULL, `kind` TEXT NOT NULL, `description` TEXT NOT NULL, `quantity` REAL, `unitRateMinor` INTEGER, `totalMinor` INTEGER NOT NULL, `sortOrder` INTEGER NOT NULL, FOREIGN KEY(`invoiceId`) REFERENCES `invoices`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoice_items_invoiceId` ON `invoice_items` (`invoiceId`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `business_settings` (`id` INTEGER NOT NULL, `businessName` TEXT NOT NULL, `ownerName` TEXT NOT NULL, `address` TEXT NOT NULL, `email` TEXT NOT NULL, `phone` TEXT NOT NULL, `orgNumber` TEXT NOT NULL, `bankAccount` TEXT NOT NULL, `currency` TEXT NOT NULL, `defaultPaymentTermsDays` INTEGER NOT NULL, `defaultHourlyRateMinor` INTEGER NOT NULL, `defaultInvoicePrefix` TEXT NOT NULL, `nextInvoiceNumber` INTEGER NOT NULL, `dateFormat` TEXT NOT NULL, `defaultPaymentMethod` TEXT NOT NULL, `includeExpensesInSplit` INTEGER NOT NULL, `autoCheckUpdates` INTEGER NOT NULL, `includePrereleases` INTEGER NOT NULL, `paymentInstructions` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'legacy-v1-identity-hash')")

            db.insertOrThrow("clients", null, ContentValues().apply {
                put("id", 1)
                put("name", "Legacy Client")
                put("companyName", "Legacy Co")
                put("contactPerson", "")
                put("email", "legacy@example.test")
                put("phone", "")
                put("billingAddress", "")
                put("orgNumber", "")
                put("defaultHourlyRateMinor", 3000L)
                put("notes", "")
                put("archived", 0)
                put("createdAt", now)
                put("updatedAt", now)
            })
            db.insertOrThrow("workers", null, ContentValues().apply {
                put("id", 1)
                put("name", "Me")
                put("contact", "")
                putNull("defaultPercentage")
                put("notes", "")
                put("archived", 0)
                put("isOwner", 1)
                put("createdAt", now)
                put("updatedAt", now)
            })
            db.insertOrThrow("jobs", null, ContentValues().apply {
                put("id", 1)
                put("jobDate", day)
                put("clientId", 1)
                put("address", "1 Old Road")
                put("description", "Legacy job")
                put("workedWith", "ALONE")
                put("hours", 2.0)
                put("hourlyRateMinor", 3000L)
                put("additionalExpensesMinor", 0L)
                put("notes", "")
                put("status", "COMPLETED")
                put("currency", "GBP")
                put("totalMinor", 6000L)
                put("splitBaseMinor", 6000L)
                put("createdAt", now)
                put("updatedAt", now)
            })
            db.insertOrThrow("job_workers", null, ContentValues().apply {
                put("id", 1)
                put("jobId", 1)
                put("workerId", 1)
                put("workerName", "Me")
                put("percentage", 100.0)
                put("earningsMinor", 6000L)
                put("isOwner", 1)
                put("sortOrder", 0)
            })
            db.insertOrThrow("invoices", null, ContentValues().apply {
                put("id", 1)
                put("jobId", 1)
                put("invoiceNumber", "INV-001")
                put("invoiceDate", day)
                put("dueDate", day + 14)
                put("language", "en")
                put("currency", "GBP")
                put("baseStatus", "READY")
                put("sellerName", "Legacy Business")
                put("sellerOwnerName", "Me")
                put("sellerAddress", "")
                put("sellerEmail", "")
                put("sellerPhone", "")
                put("sellerOrgNumber", "")
                put("sellerBankAccount", "")
                put("clientName", "Legacy Client")
                put("clientCompanyName", "")
                put("clientContactPerson", "")
                put("clientEmail", "")
                put("clientPhone", "")
                put("clientBillingAddress", "")
                put("clientOrgNumber", "")
                put("jobDescription", "Legacy job")
                put("jobAddress", "1 Old Road")
                put("totalMinor", 6000L)
                put("notes", "")
                put("paymentInstructions", "")
                put("createdAt", now)
                put("updatedAt", now)
                putNull("sentAt")
            })
            db.insertOrThrow("invoice_items", null, ContentValues().apply {
                put("id", 1)
                put("invoiceId", 1)
                put("kind", "LABOUR")
                put("description", "")
                put("quantity", 2.0)
                put("unitRateMinor", 3000L)
                put("totalMinor", 6000L)
                put("sortOrder", 0)
            })
            db.insertOrThrow("payments", null, ContentValues().apply {
                put("id", 1)
                put("jobId", 1)
                put("invoiceId", 1)
                put("date", day)
                put("amountMinor", 1000L)
                put("method", "CASH")
                put("reference", "OLD-PAY")
                put("notes", "")
                put("createdAt", now)
                put("updatedAt", now)
            })
            db.insertOrThrow("business_settings", null, ContentValues().apply {
                put("id", 1)
                put("businessName", "Legacy Business")
                put("ownerName", "Me")
                put("address", "1 Old Road")
                put("email", "legacy@example.test")
                put("phone", "")
                put("orgNumber", "")
                put("bankAccount", "OLD-BANK")
                put("currency", "GBP")
                put("defaultPaymentTermsDays", 14)
                put("defaultHourlyRateMinor", 3000L)
                put("defaultInvoicePrefix", "INV-")
                put("nextInvoiceNumber", 2)
                put("dateFormat", "SYSTEM")
                put("defaultPaymentMethod", "CASH")
                put("includeExpensesInSplit", 1)
                put("autoCheckUpdates", 1)
                put("includePrereleases", 0)
                put("paymentInstructions", "")
            })
            db.version = 1
        }

        val db = newFileDatabaseAfterReopen(name)
        val repo = WorkLogRepository(db)
        repo.initialize()
        val sqlite = db.openHelper.readableDatabase
        assertEquals(8, sqlite.version)

        // The new v6 team payments table works after the migration.
        db.workLogDao().upsertTeamPayments(
            listOf(
                TeamPaymentEntity(
                    id = "migrated-payment",
                    teamId = "team-1",
                    jobId = "job-1",
                    workerUid = "worker-1",
                    amountMinor = 500,
                    paidAt = 10,
                    updatedAt = 10,
                ),
            ),
        )
        assertEquals(500L, db.workLogDao().getTeamPayment("migrated-payment", "team-1")!!.amountMinor)

        // The new v8 team days-off table works after the migration.
        db.workLogDao().upsertTeamDaysOff(
            listOf(
                TeamDayOffEntity(
                    id = "worker-1_20000",
                    teamId = "team-1",
                    memberId = "worker-1",
                    memberName = "Ben",
                    workDate = 20000,
                    updatedAt = 10,
                ),
            ),
        )
        assertEquals(20000L, db.workLogDao().getTeamDayOff("worker-1_20000", "team-1")!!.workDate)

        // Existing v1 rows survive the migration.
        val client = db.workLogDao().getClient(1)!!
        assertEquals("Legacy Client", client.name)
        val job = db.workLogDao().getJob(1)!!
        assertEquals("Legacy job", job.description)
        assertNull("old jobs are not shared with a team", job.teamJobId)
        assertEquals(6000L, job.totalMinor)
        assertTrue("v1 jobs default to including expenses in the split", job.includeExpensesInSplit)
        assertNull("old jobs do not repeat", job.seriesId)
        assertEquals(0L, job.vatMinor)
        assertEquals(0.0, job.distance, 0.0)
        assertEquals(6000L, job.netMinor)
        val payment = db.workLogDao().getPayment(1)!!
        assertEquals(1000L, payment.amountMinor)
        assertEquals("OLD-PAY", payment.reference)
        assertEquals("GBP", payment.currency)
        val invoice = db.workLogDao().getInvoice(1)!!
        assertEquals("INV-001", invoice.invoiceNumber)
        assertNull("clientId is added as nullable; old invoices keep no client link", invoice.clientId)
        assertEquals(0L, invoice.paymentsAtIssueMinor)
        assertEquals(InvoiceBaseStatus.READY.name, invoice.baseStatus)
        assertEquals("Legacy Business", invoice.sellerName)

        // Room can read the migrated invoice and its links through the typed API.
        val pdfModel = repo.getInvoiceForPdf(1)
        assertEquals(5000L, pdfModel.financials.balanceMinor)
        assertEquals(1, pdfModel.items.size)
        assertEquals(1, repo.dao.getAllWorkers().size)

        // The migrated database accepts new v2 writes and enforces the new client link for invoices.
        val newClient = repo.saveClient(ClientInput(name = "New Client", email = "new@example.test"), null)
        val newJob = repo.saveJob(
            JobInput(
                jobDate = day2,
                clientId = newClient,
                description = "New v2 job",
                workedWith = WorkedWith.ALONE,
                hours = BigDecimal("1"),
                hourlyRateMinor = 4200,
                status = JobStatus.COMPLETED,
                includeExpensesInSplit = false,
                workers = listOf(JobWorkerInput(1, BigDecimal("100"))),
            ),
            null,
        )
        assertEquals("GBP", repo.dao.getJob(newJob)!!.currency)
        assertFalse(repo.dao.getJob(newJob)!!.includeExpensesInSplit)
        assertEquals(4200L, repo.dao.getJob(newJob)!!.totalMinor)
        assertEquals(newClient, db.workLogDao().getClient(newClient)!!.id)

        // The v5 team job table takes the Phase 2 fields (assignment, time, contact, amount, status).
        db.workLogDao().upsertTeamJobs(
            listOf(
                com.worklog.app.data.database.TeamJobEntity(
                    id = "migrated-job",
                    teamId = "team-1",
                    title = "Phase 2 job",
                    createdBy = "owner-1",
                    createdByName = "Anna",
                    workDate = day2,
                    updatedAt = now,
                    assignedUids = "worker-1",
                    startMinute = 540,
                    endMinute = 600,
                    contactName = "Jane",
                    contactPhone = "123",
                    amountToCollectMinor = 500L,
                    status = "planned",
                ),
            ),
        )
        val migratedJob = db.workLogDao().getTeamJob("migrated-job", "team-1")!!
        assertEquals("worker-1", migratedJob.assignedUids)
        assertEquals(540, migratedJob.startMinute)
        assertEquals(600, migratedJob.endMinute)
        assertEquals(500L, migratedJob.amountToCollectMinor)
        assertEquals("planned", migratedJob.status)
    }
}
