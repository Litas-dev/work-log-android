package com.worklog.app.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

const val WORKLOG_DATABASE_VERSION = 3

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
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .addCallback(seedCallback)
                .build()
    }
}
