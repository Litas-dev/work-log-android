package com.worklog.app.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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
    ],
    version = 2,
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
                .addMigrations(MIGRATION_1_2)
                .addCallback(seedCallback)
                .build()
    }
}
