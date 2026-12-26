package com.worklog.app.backup

import kotlinx.serialization.Serializable

/**
 * Work Log backup format, version 2 (version 1 files are still accepted).
 *
 * The file is plain, human-readable JSON. It contains all local business records, settings and
 * application preferences. It contains no passwords, API keys or signing material. Anyone who
 * can read the chosen backup file can read the business data, so users should store it safely.
 *
 * Unknown fields are rejected. Fields added in version 2 have defaults, so version 1 files decode
 * with the values those records had before the fields existed (no VAT, no repeat, no mileage).
 */
const val BACKUP_FORMAT_VERSION: Int = 2

/** Older formats that this app can still read. Version 2 added repeats, VAT, mileage and multi-job invoices. */
val SUPPORTED_BACKUP_FORMAT_VERSIONS: Set<Int> = setOf(1, 2)

@Serializable
data class BackupFile(
    val formatVersion: Int,
    val appVersion: String,
    val appVersionCode: Int,
    val createdAt: String,
    val databaseSchemaVersion: Int,
    val settings: SettingsDto,
    val preferences: PreferencesDto,
    val clients: List<ClientDto>,
    val workers: List<WorkerDto>,
    val jobs: List<JobDto>,
    val jobWorkers: List<JobWorkerDto>,
    val payments: List<PaymentDto>,
    val invoices: List<InvoiceDto>,
    val invoiceItems: List<InvoiceItemDto>,
    val counts: BackupCounts,
    val jobSeries: List<JobSeriesDto> = emptyList(),
)

@Serializable
data class JobSeriesDto(
    val id: String,
    val rule: String,
    val nextDay: Long,
    val anchorDay: Long,
)

@Serializable
data class BackupCounts(
    val clients: Int,
    val workers: Int,
    val jobs: Int,
    val jobWorkers: Int,
    val payments: Int,
    val invoices: Int,
    val invoiceItems: Int,
    val jobSeries: Int = 0,
)

@Serializable
data class PreferencesDto(
    val languageTag: String,
    val themeKey: String,
    val onboardingComplete: Boolean,
)

@Serializable
data class SettingsDto(
    val id: Int,
    val businessName: String,
    val ownerName: String,
    val address: String,
    val email: String,
    val phone: String,
    val orgNumber: String,
    val bankAccount: String,
    val currency: String,
    val defaultPaymentTermsDays: Int,
    val defaultHourlyRateMinor: Long,
    val defaultInvoicePrefix: String,
    val nextInvoiceNumber: Int,
    val dateFormat: String,
    val defaultPaymentMethod: String,
    val includeExpensesInSplit: Boolean,
    val autoCheckUpdates: Boolean,
    val includePrereleases: Boolean,
    val paymentInstructions: String,
    val vatRegistered: Boolean = false,
    val vatNumber: String = "",
    val vatRatePercent: Double = 20.0,
    val distanceUnit: String = "MI",
    val mileageRateMinor: Long = 45,
)

@Serializable
data class ClientDto(
    val id: Long,
    val name: String,
    val companyName: String,
    val contactPerson: String,
    val email: String,
    val phone: String,
    val billingAddress: String,
    val orgNumber: String,
    val defaultHourlyRateMinor: Long?,
    val notes: String,
    val archived: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class WorkerDto(
    val id: Long,
    val name: String,
    val contact: String,
    val defaultPercentage: Double?,
    val notes: String,
    val archived: Boolean,
    val isOwner: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val teamUid: String = "",
)

@Serializable
data class JobDto(
    val id: Long,
    val jobDate: Long,
    val clientId: Long?,
    val address: String,
    val description: String,
    val workedWith: String,
    val hours: Double,
    val hourlyRateMinor: Long,
    val additionalExpensesMinor: Long,
    val notes: String,
    val status: String,
    val currency: String,
    val includeExpensesInSplit: Boolean,
    val totalMinor: Long,
    val splitBaseMinor: Long,
    val createdAt: Long,
    val updatedAt: Long,
    val seriesId: String? = null,
    val distance: Double = 0.0,
    val vatRatePercent: Double = 0.0,
    val vatMinor: Long = 0,
    val teamJobId: String? = null,
)

@Serializable
data class JobWorkerDto(
    val id: Long,
    val jobId: Long,
    val workerId: Long?,
    val workerName: String,
    val percentage: Double,
    val earningsMinor: Long,
    val isOwner: Boolean,
    val sortOrder: Int,
)

@Serializable
data class PaymentDto(
    val id: Long,
    val jobId: Long,
    val invoiceId: Long?,
    val date: Long,
    val amountMinor: Long,
    val currency: String,
    val method: String,
    val reference: String,
    val notes: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class InvoiceDto(
    val id: Long,
    val jobId: Long?,
    val clientId: Long?,
    val invoiceNumber: String,
    val invoiceDate: Long,
    val dueDate: Long,
    val language: String,
    val currency: String,
    val baseStatus: String,
    val sellerName: String,
    val sellerOwnerName: String,
    val sellerAddress: String,
    val sellerEmail: String,
    val sellerPhone: String,
    val sellerOrgNumber: String,
    val sellerBankAccount: String,
    val clientName: String,
    val clientCompanyName: String,
    val clientContactPerson: String,
    val clientEmail: String,
    val clientPhone: String,
    val clientBillingAddress: String,
    val clientOrgNumber: String,
    val jobDescription: String,
    val jobAddress: String,
    val totalMinor: Long,
    val paymentsAtIssueMinor: Long,
    val notes: String,
    val paymentInstructions: String,
    val createdAt: Long,
    val updatedAt: Long,
    val sentAt: Long?,
    val vatRatePercent: Double = 0.0,
    val vatMinor: Long = 0,
    val sellerVatNumber: String = "",
)

@Serializable
data class InvoiceItemDto(
    val id: Long,
    val invoiceId: Long,
    val kind: String,
    val description: String,
    val quantity: Double?,
    val unitRateMinor: Long?,
    val totalMinor: Long,
    val sortOrder: Int,
    val jobId: Long? = null,
)

/** Summary returned after a backup has been fully restored. */
data class RestoredBackup(
    val backupCreatedAt: String,
    val appVersion: String,
    val clients: Int,
    val workers: Int,
    val jobs: Int,
    val payments: Int,
    val invoices: Int,
)
