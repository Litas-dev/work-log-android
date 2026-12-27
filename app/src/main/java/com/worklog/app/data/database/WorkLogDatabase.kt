package com.worklog.app.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

const val WORKLOG_DATABASE_VERSION = 8

@Database(
    entities = [
        ClientEntity::class,
        WorkerEntity::class,
        JobEntity::class,
        JobWorkerEntity::class,
        PaymentEntity::class,
        InvoiceEntity::class,
        InvoiceItemEntity::class,
        BusinessSettingsEntity::class,
        TeamJobEntity::class,
        TeamWorkEntryEntity::class,
        TeamPaymentEntity::class,
        TeamDayOffEntity::class,
        JobSeriesEntity::class,
        JobPhotoEntity::class,
    ],
    version = WORKLOG_DATABASE_VERSION,
    exportSchema = true,
)
abstract class WorkLogDatabase : RoomDatabase() {
    abstract fun workLogDao(): WorkLogDao

    companion object {
        const val DATABASE_NAME = "work_log.db"

        /**
         * v1 -> v2: adds per-job expense split preference, currency snapshots for payments and
         * client link / draft metadata for invoices. Existing rows are preserved.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE jobs ADD COLUMN includeExpensesInSplit INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE payments ADD COLUMN currency TEXT NOT NULL DEFAULT 'GBP'")
                db.execSQL("ALTER TABLE invoices ADD COLUMN clientId INTEGER")
                db.execSQL("ALTER TABLE invoices ADD COLUMN paymentsAtIssueMinor INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_invoices_clientId ON invoices(clientId)")
            }
        }

        /**
         * v2 -> v3: adds phone-local copies of shared team jobs and work entries.
         * Private jobs, clients, payments and invoices are not changed.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `team_jobs` (" +
                        "`id` TEXT NOT NULL, `teamId` TEXT NOT NULL, `title` TEXT NOT NULL, " +
                        "`description` TEXT NOT NULL, `address` TEXT NOT NULL, `workDate` INTEGER NOT NULL, " +
                        "`currency` TEXT NOT NULL, `createdBy` TEXT NOT NULL, `createdByName` TEXT NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_team_jobs_teamId` ON `team_jobs` (`teamId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_team_jobs_updatedAt` ON `team_jobs` (`updatedAt`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `team_work_entries` (" +
                        "`id` TEXT NOT NULL, `teamId` TEXT NOT NULL, `jobId` TEXT NOT NULL, " +
                        "`memberId` TEXT NOT NULL, `memberName` TEXT NOT NULL, `workDate` INTEGER NOT NULL, " +
                        "`minutes` INTEGER NOT NULL, `expenseMinor` INTEGER NOT NULL, `note` TEXT NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_team_work_entries_teamId` ON `team_work_entries` (`teamId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_team_work_entries_jobId` ON `team_work_entries` (`jobId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_team_work_entries_updatedAt` ON `team_work_entries` (`updatedAt`)")
            }
        }

        /**
         * v3 -> v4: repeating jobs, job photos, mileage, VAT and invoices that cover several jobs.
         * Every new column has a default, so all existing rows keep their values and meaning.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE jobs ADD COLUMN seriesId TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE jobs ADD COLUMN distance REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE jobs ADD COLUMN vatRatePercent REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE jobs ADD COLUMN vatMinor INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE invoices ADD COLUMN vatRatePercent REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE invoices ADD COLUMN vatMinor INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE invoices ADD COLUMN sellerVatNumber TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE invoice_items ADD COLUMN jobId INTEGER DEFAULT NULL")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoice_items_jobId` ON `invoice_items` (`jobId`)")
                db.execSQL("ALTER TABLE business_settings ADD COLUMN vatRegistered INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE business_settings ADD COLUMN vatNumber TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE business_settings ADD COLUMN vatRatePercent REAL NOT NULL DEFAULT 20")
                db.execSQL("ALTER TABLE business_settings ADD COLUMN distanceUnit TEXT NOT NULL DEFAULT 'MI'")
                db.execSQL("ALTER TABLE business_settings ADD COLUMN mileageRateMinor INTEGER NOT NULL DEFAULT 45")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `job_series` (`id` TEXT NOT NULL, `rule` TEXT NOT NULL, " +
                        "`nextDay` INTEGER NOT NULL, `anchorDay` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `job_photos` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`jobId` INTEGER NOT NULL, `fileName` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`jobId`) REFERENCES `jobs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_job_photos_jobId` ON `job_photos` (`jobId`)")
            }
        }

        /**
         * v4 -> v5: assigned workers, time window, instructions contact, amount to collect,
         * status and server sequence on shared team jobs. Existing team jobs keep their data
         * with defaults (planned, no time, no amount, no assigned workers). Private tables are
         * not changed.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE team_jobs ADD COLUMN assignedUids TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE team_jobs ADD COLUMN startMinute INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE team_jobs ADD COLUMN endMinute INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE team_jobs ADD COLUMN contactName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE team_jobs ADD COLUMN contactPhone TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE team_jobs ADD COLUMN amountToCollectMinor INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE team_jobs ADD COLUMN status TEXT NOT NULL DEFAULT 'planned'")
                db.execSQL("ALTER TABLE team_jobs ADD COLUMN serverSeq INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v5 -> v6: phone-local copies of team payments (worker collected money records
         * and corrections). Existing team jobs and entries keep their data. Private tables
         * are not changed.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `team_payments` (" +
                        "`id` TEXT NOT NULL, `teamId` TEXT NOT NULL, `jobId` TEXT NOT NULL, " +
                        "`workerUid` TEXT NOT NULL, `workerName` TEXT NOT NULL, " +
                        "`amountMinor` INTEGER NOT NULL, `currency` TEXT NOT NULL, " +
                        "`method` TEXT NOT NULL, `paidAt` INTEGER NOT NULL, `note` TEXT NOT NULL, " +
                        "`kind` TEXT NOT NULL, `correctsId` TEXT NOT NULL DEFAULT '', " +
                        "`cashHandedOverAt` INTEGER NOT NULL DEFAULT 0, " +
                        "`ownerConfirmed` INTEGER NOT NULL DEFAULT 0, " +
                        "`updatedAt` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, " +
                        "`linkedPaymentId` INTEGER DEFAULT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_team_payments_teamId` ON `team_payments` (`teamId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_team_payments_jobId` ON `team_payments` (`jobId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_team_payments_workerUid` ON `team_payments` (`workerUid`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_team_payments_updatedAt` ON `team_payments` (`updatedAt`)")
            }
        }

        /** v6 -> v7: links between own records and the team: colleague account and shared job copy. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE workers ADD COLUMN teamUid TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE jobs ADD COLUMN teamJobId TEXT DEFAULT NULL")
            }
        }

        /**
         * v7 -> v8: phone-local copies of workers' days off (days when a worker cannot work).
         * Existing team jobs, entries and payments keep their data. Private tables are not changed.
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `team_days_off` (" +
                        "`id` TEXT NOT NULL, `teamId` TEXT NOT NULL, `memberId` TEXT NOT NULL, " +
                        "`memberName` TEXT NOT NULL, `workDate` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "`deleted` INTEGER NOT NULL, `dirty` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_team_days_off_teamId` ON `team_days_off` (`teamId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_team_days_off_memberId` ON `team_days_off` (`memberId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_team_days_off_workDate` ON `team_days_off` (`workDate`)")
            }
        }

        private val seedCallback = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                seedDefaults(db)
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                // Defensive repair for a damaged or partially restored settings row.
                val cursor = db.query("SELECT COUNT(*) FROM business_settings WHERE id = 1")
                cursor.use { c ->
                    if (c.moveToFirst() && c.getInt(0) == 0) {
                        seedSettings(db)
                    }
                }
                val ownerCursor = db.query("SELECT COUNT(*) FROM workers WHERE isOwner = 1")
                ownerCursor.use { c ->
                    if (c.moveToFirst() && c.getInt(0) == 0) {
                        seedOwner(db)
                    }
                }
            }
        }

        private fun seedDefaults(db: SupportSQLiteDatabase) {
            seedSettings(db)
            seedOwner(db)
        }

        private fun seedSettings(db: SupportSQLiteDatabase) {
            db.execSQL(
                "INSERT OR REPLACE INTO business_settings " +
                    "(id, businessName, ownerName, address, email, phone, orgNumber, bankAccount, currency, " +
                    "defaultPaymentTermsDays, defaultHourlyRateMinor, defaultInvoicePrefix, nextInvoiceNumber, " +
                    "dateFormat, defaultPaymentMethod, includeExpensesInSplit, autoCheckUpdates, includePrereleases, paymentInstructions) " +
                    "VALUES (1, '', '', '', '', '', '', '', 'GBP', 14, 0, 'INV-', 1, 'SYSTEM', 'BANK_TRANSFER', 1, 1, 0, '')",
            )
        }

        private fun seedOwner(db: SupportSQLiteDatabase) {
            val now = System.currentTimeMillis()
            db.execSQL(
                "INSERT INTO workers (name, contact, defaultPercentage, notes, archived, isOwner, createdAt, updatedAt) " +
                    "VALUES ('Me', '', NULL, '', 0, 1, $now, $now)",
            )
        }

        fun create(context: Context): WorkLogDatabase =
            Room.databaseBuilder(context.applicationContext, WorkLogDatabase::class.java, DATABASE_NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                .addCallback(seedCallback)
                .build()
    }
}
