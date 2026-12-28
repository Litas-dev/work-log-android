package com.worklog.app.data.database

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkLogDao {

    // ---- Settings ----
    @Query("SELECT * FROM business_settings WHERE id = 1")
    fun observeSettings(): Flow<BusinessSettingsEntity?>

    @Query("SELECT * FROM business_settings WHERE id = 1")
    suspend fun getSettings(): BusinessSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSettings(settings: BusinessSettingsEntity)

    @Query("SELECT COUNT(*) FROM jobs")
    suspend fun countJobs(): Int

    @Query("SELECT COUNT(*) FROM invoices")
    suspend fun countInvoices(): Int

    @Query("SELECT COUNT(*) FROM payments")
    suspend fun countPayments(): Int

    // ---- Clients ----
    @Query("SELECT * FROM clients ORDER BY archived ASC, name COLLATE NOCASE ASC")
    fun observeClients(): Flow<List<ClientEntity>>

    @Query("SELECT * FROM clients WHERE id = :id")
    fun observeClient(id: Long): Flow<ClientEntity?>

    @Query("SELECT * FROM clients WHERE id = :id")
    suspend fun getClient(id: Long): ClientEntity?

    @Insert
    suspend fun insertClient(client: ClientEntity): Long

    @Update
    suspend fun updateClient(client: ClientEntity)

    @Delete
    suspend fun deleteClient(client: ClientEntity)

    @Query("SELECT COUNT(*) FROM jobs WHERE clientId = :clientId")
    suspend fun countJobsForClient(clientId: Long): Int

    @Query("SELECT COUNT(*) FROM invoices WHERE clientId = :clientId")
    suspend fun countInvoicesForClient(clientId: Long): Int

    // ---- Workers ----
    @Query("SELECT * FROM workers ORDER BY isOwner DESC, archived ASC, name COLLATE NOCASE ASC")
    fun observeWorkers(): Flow<List<WorkerEntity>>

    @Query("SELECT * FROM workers WHERE id = :id")
    fun observeWorker(id: Long): Flow<WorkerEntity?>

    @Query("SELECT * FROM workers WHERE id = :id")
    suspend fun getWorker(id: Long): WorkerEntity?

    @Query("SELECT * FROM workers WHERE isOwner = 1 LIMIT 1")
    suspend fun getOwnerWorker(): WorkerEntity?

    @Insert
    suspend fun insertWorker(worker: WorkerEntity): Long

    @Update
    suspend fun updateWorker(worker: WorkerEntity)

    @Delete
    suspend fun deleteWorker(worker: WorkerEntity)

    @Query("SELECT COUNT(*) FROM job_workers WHERE workerId = :workerId")
    suspend fun countAllocationsForWorker(workerId: Long): Int

    // ---- Jobs ----
    @Transaction
    @Query("SELECT * FROM jobs ORDER BY jobDate DESC, id DESC")
    fun observeJobs(): Flow<List<JobWithWorkersAndPayments>>

    @Transaction
    @Query("SELECT * FROM jobs WHERE id = :id")
    fun observeJob(id: Long): Flow<JobWithWorkersAndPayments?>

    @Query("SELECT * FROM jobs WHERE id = :id")
    suspend fun getJob(id: Long): JobEntity?

    @Insert
    suspend fun insertJob(job: JobEntity): Long

    @Update
    suspend fun updateJob(job: JobEntity)

    @Delete
    suspend fun deleteJob(job: JobEntity)

    @Insert
    suspend fun insertJobWorkers(workers: List<JobWorkerEntity>)

    @Query("DELETE FROM job_workers WHERE jobId = :jobId")
    suspend fun deleteJobWorkers(jobId: Long)

    @Query("SELECT * FROM job_workers WHERE jobId = :jobId ORDER BY sortOrder ASC, id ASC")
    suspend fun getJobWorkers(jobId: Long): List<JobWorkerEntity>

    // ---- Payments ----
    @Query("SELECT * FROM payments ORDER BY date DESC, id DESC")
    fun observePayments(): Flow<List<PaymentEntity>>

    @Query("SELECT * FROM payments WHERE id = :id")
    suspend fun getPayment(id: Long): PaymentEntity?

    @Query("SELECT * FROM payments WHERE jobId = :jobId ORDER BY date ASC, id ASC")
    suspend fun getPaymentsForJobNow(jobId: Long): List<PaymentEntity>

    @Query(
        "SELECT * FROM payments WHERE jobId = :jobId AND date = :date AND amountMinor = :amountMinor " +
            "AND method = :method AND reference = :reference LIMIT 1",
    )
    suspend fun findDuplicatePayment(
        jobId: Long,
        date: Long,
        amountMinor: Long,
        method: String,
        reference: String,
    ): PaymentEntity?

    @Insert
    suspend fun insertPayment(payment: PaymentEntity): Long

    @Update
    suspend fun updatePayment(payment: PaymentEntity)

    @Delete
    suspend fun deletePayment(payment: PaymentEntity)

    @Query("UPDATE payments SET invoiceId = :invoiceId WHERE jobId = :jobId AND invoiceId IS NULL")
    suspend fun attachUnlinkedPayments(jobId: Long, invoiceId: Long): Int

    // ---- Invoices ----
    @Transaction
    @Query("SELECT * FROM invoices ORDER BY invoiceDate DESC, id DESC")
    fun observeInvoices(): Flow<List<InvoiceWithDetails>>

    @Transaction
    @Query("SELECT * FROM invoices WHERE id = :id")
    fun observeInvoice(id: Long): Flow<InvoiceWithDetails?>

    @Query("SELECT * FROM invoices WHERE id = :id")
    suspend fun getInvoice(id: Long): InvoiceEntity?

    @Transaction
    @Query("SELECT * FROM invoices WHERE id = :id")
    suspend fun getInvoiceWithDetails(id: Long): InvoiceWithDetails?

    /** Invoices for one job, including invoices that cover several jobs. */
    @Query(
        "SELECT * FROM invoices WHERE jobId = :jobId OR id IN " +
            "(SELECT invoiceId FROM invoice_items WHERE jobId = :jobId) ORDER BY id ASC",
    )
    suspend fun getInvoicesForJob(jobId: Long): List<InvoiceEntity>

    /** Job ids covered by an invoice that covers several jobs (empty for one-job invoices). */
    @Query("SELECT DISTINCT jobId FROM invoice_items WHERE invoiceId = :invoiceId AND jobId IS NOT NULL")
    suspend fun getJobIdsForInvoice(invoiceId: Long): List<Long>

    @Query("SELECT invoiceNumber FROM invoices")
    suspend fun getAllInvoiceNumbers(): List<String>

    @Insert
    suspend fun insertInvoice(invoice: InvoiceEntity): Long

    @Update
    suspend fun updateInvoice(invoice: InvoiceEntity)

    @Delete
    suspend fun deleteInvoice(invoice: InvoiceEntity)

    @Insert
    suspend fun insertInvoiceItems(items: List<InvoiceItemEntity>)

    @Query("SELECT * FROM invoice_items WHERE invoiceId = :invoiceId ORDER BY sortOrder ASC, id ASC")
    suspend fun getInvoiceItems(invoiceId: Long): List<InvoiceItemEntity>

    @Query("DELETE FROM invoice_items WHERE invoiceId = :invoiceId")
    suspend fun deleteInvoiceItemsFor(invoiceId: Long)

    // ---- Complete snapshots (backup) ----
    @Query("SELECT * FROM clients ORDER BY id ASC")
    suspend fun getAllClients(): List<ClientEntity>

    @Query("SELECT * FROM workers ORDER BY id ASC")
    suspend fun getAllWorkers(): List<WorkerEntity>

    @Query("SELECT * FROM jobs ORDER BY id ASC")
    suspend fun getAllJobs(): List<JobEntity>

    @Query("SELECT * FROM job_workers ORDER BY id ASC")
    suspend fun getAllJobWorkers(): List<JobWorkerEntity>

    @Query("SELECT * FROM payments ORDER BY id ASC")
    suspend fun getAllPayments(): List<PaymentEntity>

    @Query("SELECT * FROM invoices ORDER BY id ASC")
    suspend fun getAllInvoices(): List<InvoiceEntity>

    @Query("SELECT * FROM invoice_items ORDER BY id ASC")
    suspend fun getAllInvoiceItems(): List<InvoiceItemEntity>


    // ---- Backup restore helpers ----
    @Query("DELETE FROM invoice_items")
    suspend fun clearInvoiceItems()

    @Query("DELETE FROM payments")
    suspend fun clearPayments()

    @Query("DELETE FROM invoices")
    suspend fun clearInvoices()

    @Query("DELETE FROM job_workers")
    suspend fun clearJobWorkers()

    @Query("DELETE FROM jobs")
    suspend fun clearJobs()

    @Query("DELETE FROM workers")
    suspend fun clearWorkers()

    @Query("DELETE FROM clients")
    suspend fun clearClients()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restoreClients(items: List<ClientEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restoreWorkers(items: List<WorkerEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restoreJobs(items: List<JobEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restoreJobWorkers(items: List<JobWorkerEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restoreInvoices(items: List<InvoiceEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restoreInvoiceItems(items: List<InvoiceItemEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restorePayments(items: List<PaymentEntity>)

    // ---- Repeating jobs ----
    @Query("SELECT * FROM job_series")
    suspend fun getAllSeries(): List<JobSeriesEntity>

    @Query("SELECT * FROM job_series")
    fun observeSeries(): Flow<List<JobSeriesEntity>>

    @Query("SELECT * FROM job_series WHERE id = :id")
    suspend fun getSeries(id: String): JobSeriesEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSeries(series: JobSeriesEntity)

    @Query("DELETE FROM job_series WHERE id = :id")
    suspend fun deleteSeries(id: String)

    @Query("DELETE FROM job_series")
    suspend fun clearSeries()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restoreSeries(items: List<JobSeriesEntity>)

    @Query("SELECT * FROM jobs WHERE seriesId = :seriesId ORDER BY jobDate ASC, id ASC")
    suspend fun getJobsInSeries(seriesId: String): List<JobEntity>

    /** Multiplies every saved job distance when the user changes the distance unit. */
    @Query("UPDATE jobs SET distance = distance * :factor WHERE distance > 0")
    suspend fun convertJobDistances(factor: Double)

    // ---- Job photos ----
    @Query("SELECT * FROM job_photos WHERE jobId = :jobId ORDER BY createdAt ASC, id ASC")
    fun observePhotos(jobId: Long): Flow<List<JobPhotoEntity>>

    @Query("SELECT * FROM job_photos WHERE jobId = :jobId")
    suspend fun getPhotosForJob(jobId: Long): List<JobPhotoEntity>

    @Query("SELECT * FROM job_photos")
    suspend fun getAllPhotos(): List<JobPhotoEntity>

    @Query("SELECT * FROM job_photos WHERE id = :id")
    suspend fun getPhoto(id: Long): JobPhotoEntity?

    @Insert
    suspend fun insertPhoto(photo: JobPhotoEntity): Long

    @Delete
    suspend fun deletePhoto(photo: JobPhotoEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restorePhotos(items: List<JobPhotoEntity>)

    // ---- Own jobs that are shared with the team ----
    @Query("SELECT * FROM jobs WHERE teamJobId IS NOT NULL")
    suspend fun getTeamLinkedJobs(): List<JobEntity>

    /** After a team is removed: own jobs are no longer linked to a deleted shared job. */
    @Query("UPDATE jobs SET teamJobId = NULL WHERE teamJobId IS NOT NULL")
    suspend fun clearTeamJobLinks()

    @Query("SELECT * FROM jobs WHERE teamJobId IS NULL AND jobDate >= :today AND status IN ('SCHEDULED', 'IN_PROGRESS') ORDER BY jobDate ASC")
    suspend fun getOpenUnsharedJobs(today: Long): List<JobEntity>

    // ---- Shared team data (kept separate from private records) ----
    @Query("SELECT * FROM team_jobs WHERE teamId = :teamId AND deleted = 0 ORDER BY workDate DESC, updatedAt DESC")
    fun observeTeamJobs(teamId: String): Flow<List<TeamJobEntity>>

    @Query("SELECT * FROM team_work_entries WHERE teamId = :teamId AND deleted = 0 ORDER BY workDate DESC, updatedAt DESC")
    fun observeTeamEntries(teamId: String): Flow<List<TeamWorkEntryEntity>>

    @Query("SELECT * FROM team_jobs WHERE teamId = :teamId")
    suspend fun getAllTeamJobs(teamId: String): List<TeamJobEntity>

    @Query("SELECT * FROM team_work_entries WHERE teamId = :teamId")
    suspend fun getAllTeamEntries(teamId: String): List<TeamWorkEntryEntity>

    @Query("SELECT * FROM team_jobs WHERE teamId = :teamId AND dirty = 1")
    suspend fun getDirtyTeamJobs(teamId: String): List<TeamJobEntity>

    @Query("SELECT * FROM team_work_entries WHERE teamId = :teamId AND dirty = 1")
    suspend fun getDirtyTeamEntries(teamId: String): List<TeamWorkEntryEntity>

    @Query("SELECT * FROM team_jobs WHERE id = :id AND teamId = :teamId")
    suspend fun getTeamJob(id: String, teamId: String): TeamJobEntity?

    @Query("SELECT * FROM team_work_entries WHERE id = :id AND teamId = :teamId")
    suspend fun getTeamEntry(id: String, teamId: String): TeamWorkEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTeamJobs(rows: List<TeamJobEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTeamEntries(rows: List<TeamWorkEntryEntity>)

    @Query("DELETE FROM team_jobs WHERE id = :id AND teamId = :teamId")
    suspend fun deleteTeamJobRow(id: String, teamId: String)

    @Query("DELETE FROM team_work_entries WHERE id = :id AND teamId = :teamId")
    suspend fun deleteTeamEntryRow(id: String, teamId: String)

    @Query("UPDATE team_work_entries SET deleted = 1, dirty = 1 WHERE jobId = :jobId AND teamId = :teamId")
    suspend fun tombstoneTeamEntriesForJob(jobId: String, teamId: String)

    @Query("DELETE FROM team_jobs WHERE teamId = :teamId")
    suspend fun clearTeamJobs(teamId: String)

    @Query("DELETE FROM team_work_entries WHERE teamId = :teamId")
    suspend fun clearTeamEntries(teamId: String)

    @Query("DELETE FROM team_jobs")
    suspend fun clearAllTeamJobs()

    @Query("DELETE FROM team_work_entries")
    suspend fun clearAllTeamEntries()

    // ---- Shared team payments (worker collected money records) ----
    @Query("SELECT * FROM team_payments WHERE teamId = :teamId ORDER BY paidAt DESC, id DESC")
    fun observeTeamPayments(teamId: String): Flow<List<TeamPaymentEntity>>

    @Query("SELECT * FROM team_payments WHERE teamId = :teamId")
    suspend fun getAllTeamPayments(teamId: String): List<TeamPaymentEntity>

    @Query("SELECT * FROM team_payments WHERE teamId = :teamId AND dirty = 1")
    suspend fun getDirtyTeamPayments(teamId: String): List<TeamPaymentEntity>

    @Query("SELECT * FROM team_payments WHERE id = :id AND teamId = :teamId")
    suspend fun getTeamPayment(id: String, teamId: String): TeamPaymentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTeamPayments(rows: List<TeamPaymentEntity>)

    @Query("DELETE FROM team_payments WHERE teamId = :teamId")
    suspend fun clearTeamPayments(teamId: String)

    @Query("DELETE FROM team_payments")
    suspend fun clearAllTeamPayments()

    // ---- Shared team days off (days when a worker cannot work) ----
    @Query("SELECT * FROM team_days_off WHERE teamId = :teamId AND deleted = 0 ORDER BY workDate ASC")
    fun observeTeamDaysOff(teamId: String): Flow<List<TeamDayOffEntity>>

    @Query("SELECT * FROM team_days_off WHERE teamId = :teamId")
    suspend fun getAllTeamDaysOff(teamId: String): List<TeamDayOffEntity>

    @Query("SELECT * FROM team_days_off WHERE teamId = :teamId AND dirty = 1")
    suspend fun getDirtyTeamDaysOff(teamId: String): List<TeamDayOffEntity>

    @Query("SELECT * FROM team_days_off WHERE id = :id AND teamId = :teamId")
    suspend fun getTeamDayOff(id: String, teamId: String): TeamDayOffEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTeamDaysOff(rows: List<TeamDayOffEntity>)

    @Query("DELETE FROM team_days_off WHERE id = :id AND teamId = :teamId")
    suspend fun deleteTeamDayOffRow(id: String, teamId: String)

    @Query("DELETE FROM team_days_off WHERE teamId = :teamId")
    suspend fun clearTeamDaysOff(teamId: String)

    @Query("DELETE FROM team_days_off")
    suspend fun clearAllTeamDaysOff()
}
