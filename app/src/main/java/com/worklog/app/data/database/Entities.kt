package com.worklog.app.data.database

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(tableName = "clients", indices = [Index("name")])
data class ClientEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val companyName: String = "",
    val contactPerson: String = "",
    val email: String = "",
    val phone: String = "",
    val billingAddress: String = "",
    val orgNumber: String = "",
    val defaultHourlyRateMinor: Long? = null,
    val notes: String = "",
    val archived: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "workers", indices = [Index("name")])
data class WorkerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val contact: String = "",
    val defaultPercentage: Double? = null,
    val notes: String = "",
    val archived: Boolean = false,
    val isOwner: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** Team member (Firebase user) id. Empty for old colleagues without an account. */
    @ColumnInfo(defaultValue = "") val teamUid: String = "",
)

@Entity(
    tableName = "jobs",
    indices = [Index("clientId"), Index("jobDate"), Index("status")],
    foreignKeys = [
        ForeignKey(
            entity = ClientEntity::class,
            parentColumns = ["id"],
            childColumns = ["clientId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
)
data class JobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val jobDate: Long, // LocalDate epoch day
    val clientId: Long?,
    val address: String = "",
    val description: String,
    val workedWith: String,
    val hours: Double,
    val hourlyRateMinor: Long,
    val additionalExpensesMinor: Long = 0,
    val notes: String = "",
    val status: String,
    val currency: String,
    @ColumnInfo(defaultValue = "1") val includeExpensesInSplit: Boolean = true,
    /** Job value including VAT. Equals net value + [vatMinor]. */
    val totalMinor: Long,
    val splitBaseMinor: Long,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** Repeating jobs share one series id. Null for one-off jobs. */
    @ColumnInfo(defaultValue = "NULL") val seriesId: String? = null,
    /** Miles or kilometres driven for this job (unit from settings). Only for tax records. */
    @ColumnInfo(defaultValue = "0") val distance: Double = 0.0,
    @ColumnInfo(defaultValue = "0") val vatRatePercent: Double = 0.0,
    @ColumnInfo(defaultValue = "0") val vatMinor: Long = 0,
    /** Id of the shared copy that team members see. Null when the job is not shared. */
    @ColumnInfo(defaultValue = "NULL") val teamJobId: String? = null,
) {
    /** Job value without VAT. */
    val netMinor: Long get() = totalMinor - vatMinor
}

/** A repeating job rule. New copies are made from the latest job in the series. */
@Entity(tableName = "job_series")
data class JobSeriesEntity(
    @PrimaryKey val id: String,
    /** WEEKLY, BIWEEKLY or MONTHLY. */
    val rule: String,
    /** Date (epoch day) of the next copy that is still to be made. */
    val nextDay: Long,
    /** Date of the first job. Monthly repeats are counted from this day. */
    val anchorDay: Long,
)

@Entity(
    tableName = "job_photos",
    indices = [Index("jobId")],
    foreignKeys = [
        ForeignKey(
            entity = JobEntity::class,
            parentColumns = ["id"],
            childColumns = ["jobId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class JobPhotoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val jobId: Long,
    /** File name inside the app's private job_photos folder. */
    val fileName: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "job_workers",
    indices = [Index("jobId"), Index("workerId")],
    foreignKeys = [
        ForeignKey(
            entity = JobEntity::class,
            parentColumns = ["id"],
            childColumns = ["jobId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = WorkerEntity::class,
            parentColumns = ["id"],
            childColumns = ["workerId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
)
data class JobWorkerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val jobId: Long,
    val workerId: Long?,
    /** Snapshot. Later worker renames or percentage edits never change this record. */
    val workerName: String,
    val percentage: Double,
    val earningsMinor: Long,
    val isOwner: Boolean = false,
    val sortOrder: Int = 0,
)

@Entity(
    tableName = "payments",
    indices = [Index("jobId"), Index("invoiceId"), Index("date")],
    foreignKeys = [
        ForeignKey(
            entity = JobEntity::class,
            parentColumns = ["id"],
            childColumns = ["jobId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = InvoiceEntity::class,
            parentColumns = ["id"],
            childColumns = ["invoiceId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
)
data class PaymentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val jobId: Long,
    val invoiceId: Long? = null,
    /** LocalDate epoch day. Each payment keeps its own date and transaction record. */
    val date: Long,
    val amountMinor: Long,
    @ColumnInfo(defaultValue = "GBP") val currency: String,
    val method: String,
    val reference: String = "",
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "invoices",
    indices = [Index(value = ["invoiceNumber"], unique = true), Index("jobId"), Index("clientId"), Index("invoiceDate")],
    foreignKeys = [
        ForeignKey(
            entity = JobEntity::class,
            parentColumns = ["id"],
            childColumns = ["jobId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
)
data class InvoiceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val jobId: Long?,
    val clientId: Long?,
    val invoiceNumber: String,
    val invoiceDate: Long, // LocalDate epoch day
    val dueDate: Long, // LocalDate epoch day
    val language: String, // "en", "lt" or "ru", independent from the application language
    val currency: String,
    val baseStatus: String,
    // Seller snapshot
    val sellerName: String,
    val sellerOwnerName: String = "",
    val sellerAddress: String = "",
    val sellerEmail: String = "",
    val sellerPhone: String = "",
    val sellerOrgNumber: String = "",
    val sellerBankAccount: String = "",
    // Client snapshot
    val clientName: String,
    val clientCompanyName: String = "",
    val clientContactPerson: String = "",
    val clientEmail: String = "",
    val clientPhone: String = "",
    val clientBillingAddress: String = "",
    val clientOrgNumber: String = "",
    // Job snapshot. Worker earnings are deliberately not part of an invoice.
    val jobDescription: String,
    val jobAddress: String = "",
    val totalMinor: Long,
    @ColumnInfo(defaultValue = "0") val paymentsAtIssueMinor: Long = 0,
    val notes: String = "",
    val paymentInstructions: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val sentAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val vatRatePercent: Double = 0.0,
    /** VAT included in [totalMinor]. Line items add up to totalMinor - vatMinor. */
    @ColumnInfo(defaultValue = "0") val vatMinor: Long = 0,
    @ColumnInfo(defaultValue = "") val sellerVatNumber: String = "",
)

@Entity(
    tableName = "invoice_items",
    indices = [Index("invoiceId"), Index("jobId")],
    foreignKeys = [
        ForeignKey(
            entity = InvoiceEntity::class,
            parentColumns = ["id"],
            childColumns = ["invoiceId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class InvoiceItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val invoiceId: Long,
    /** LABOUR, EXPENSES, or PARTIAL. Labels are localised by the PDF renderer. */
    val kind: String,
    val description: String = "",
    val quantity: Double? = null,
    val unitRateMinor: Long? = null,
    val totalMinor: Long,
    val sortOrder: Int = 0,
    /** Set on invoices that cover several jobs: the job this line belongs to. */
    @ColumnInfo(defaultValue = "NULL") val jobId: Long? = null,
)

@Entity(tableName = "business_settings")
data class BusinessSettingsEntity(
    @PrimaryKey val id: Int = 1,
    val businessName: String = "",
    val ownerName: String = "",
    val address: String = "",
    val email: String = "",
    val phone: String = "",
    val orgNumber: String = "",
    val bankAccount: String = "",
    val currency: String = "GBP",
    val defaultPaymentTermsDays: Int = 14,
    val defaultHourlyRateMinor: Long = 0,
    val defaultInvoicePrefix: String = "INV-",
    val nextInvoiceNumber: Int = 1,
    val dateFormat: String = "SYSTEM",
    val defaultPaymentMethod: String = "BANK_TRANSFER",
    val includeExpensesInSplit: Boolean = true,
    val autoCheckUpdates: Boolean = true,
    val includePrereleases: Boolean = false,
    val paymentInstructions: String = "",
    @ColumnInfo(defaultValue = "0") val vatRegistered: Boolean = false,
    @ColumnInfo(defaultValue = "") val vatNumber: String = "",
    @ColumnInfo(defaultValue = "20") val vatRatePercent: Double = 20.0,
    /** MI or KM. */
    @ColumnInfo(defaultValue = "MI") val distanceUnit: String = "MI",
    /** Tax allowance per mile or kilometre, in minor units (HMRC: 45p per mile). */
    @ColumnInfo(defaultValue = "45") val mileageRateMinor: Long = 45,
)

@Entity(
    tableName = "team_jobs",
    indices = [Index("teamId"), Index("updatedAt")],
)
data class TeamJobEntity(
    @PrimaryKey val id: String,
    val teamId: String,
    val title: String,
    val description: String = "",
    val address: String = "",
    val workDate: Long,
    val currency: String = "GBP",
    val createdBy: String,
    val createdByName: String,
    val updatedAt: Long,
    val deleted: Boolean = false,
    val dirty: Boolean = false,
    /** Comma-separated member IDs of the workers assigned to this job. */
    @ColumnInfo(defaultValue = "") val assignedUids: String = "",
    /** Local start and end time, minutes from midnight (0..1440); -1 means not set. */
    @ColumnInfo(defaultValue = "-1") val startMinute: Int = -1,
    @ColumnInfo(defaultValue = "-1") val endMinute: Int = -1,
    @ColumnInfo(defaultValue = "") val contactName: String = "",
    @ColumnInfo(defaultValue = "") val contactPhone: String = "",
    @ColumnInfo(defaultValue = "0") val amountToCollectMinor: Long = 0,
    /** planned, started, done or cancelled. */
    @ColumnInfo(defaultValue = "'planned'") val status: String = "planned",
    /** Last server sequence seen for this job (0 when never synced). */
    @ColumnInfo(defaultValue = "0") val serverSeq: Long = 0,
)

@Entity(
    tableName = "team_work_entries",
    indices = [Index("teamId"), Index("jobId"), Index("updatedAt")],
)
data class TeamWorkEntryEntity(
    @PrimaryKey val id: String,
    val teamId: String,
    val jobId: String,
    val memberId: String,
    val memberName: String,
    val workDate: Long,
    val minutes: Int,
    val expenseMinor: Long = 0,
    val note: String = "",
    val updatedAt: Long,
    val deleted: Boolean = false,
    val dirty: Boolean = false,
)

@Entity(
    tableName = "team_payments",
    indices = [Index("teamId"), Index("jobId"), Index("workerUid"), Index("updatedAt")],
)
data class TeamPaymentEntity(
    @PrimaryKey val id: String,
    val teamId: String,
    val jobId: String,
    val workerUid: String,
    val workerName: String = "",
    /** Signed minor units: positive for a payment, negative for a correction. */
    val amountMinor: Long,
    val currency: String = "GBP",
    /** cash, card or transfer. */
    val method: String = "cash",
    /** Time the worker got the money, in epoch milliseconds. */
    val paidAt: Long,
    val note: String = "",
    /** payment or correction. */
    val kind: String = "payment",
    @ColumnInfo(defaultValue = "") val correctsId: String = "",
    /** Set by the owner when the cash is handed over; 0 means not handed over yet. */
    @ColumnInfo(defaultValue = "0") val cashHandedOverAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val ownerConfirmed: Boolean = false,
    val updatedAt: Long,
    val dirty: Boolean = false,
    /** Owner-only private link to a payment in the local payments table (never synced). */
    @ColumnInfo(defaultValue = "NULL") val linkedPaymentId: Long? = null,
)

@Entity(
    tableName = "team_days_off",
    indices = [Index("teamId"), Index("memberId"), Index("workDate")],
)
data class TeamDayOffEntity(
    @PrimaryKey val id: String,
    val teamId: String,
    val memberId: String,
    val memberName: String = "",
    /** Epoch day the worker cannot work. */
    val workDate: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
    val dirty: Boolean = false,
)

data class JobWithWorkersAndPayments(
    @Embedded val job: JobEntity,
    @Relation(parentColumn = "id", entityColumn = "jobId") val workers: List<JobWorkerEntity>,
    @Relation(parentColumn = "id", entityColumn = "jobId") val payments: List<PaymentEntity>,
)

data class InvoiceWithDetails(
    @Embedded val invoice: InvoiceEntity,
    @Relation(parentColumn = "id", entityColumn = "invoiceId") val items: List<InvoiceItemEntity>,
    @Relation(parentColumn = "id", entityColumn = "invoiceId") val payments: List<PaymentEntity>,
)

data class JobInvoiceTotals(
    val jobId: Long,
    val invoiceCount: Int,
    val billedMinor: Long,
)

data class JobCountRow(val clientId: Long?, val count: Int)
