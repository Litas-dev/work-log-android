package com.worklog.app.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.worklog.app.R
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.PaymentMethod
import com.worklog.app.domain.model.WorkedWith
import com.worklog.app.domain.model.asInvoiceBaseStatus
import com.worklog.app.domain.model.asPaymentMethod
import com.worklog.app.domain.model.toAppError
import com.worklog.app.domain.model.InvoiceBaseStatus
import com.worklog.app.domain.model.InvoiceDisplayStatus
import com.worklog.app.domain.model.PaymentStatus
import com.worklog.app.domain.model.asJobStatus
import com.worklog.app.domain.model.asWorkedWith

@StringRes
fun appErrorRes(error: AppError): Int = when (error) {
    AppError.NAME_REQUIRED -> R.string.error_name_required
    AppError.DESCRIPTION_REQUIRED -> R.string.error_description_required
    AppError.INVALID_DATE -> R.string.error_invalid_date
    AppError.CLIENT_REQUIRED -> R.string.error_client_required
    AppError.CLIENT_NOT_FOUND -> R.string.error_client_not_found
    AppError.CLIENT_HAS_RECORDS -> R.string.error_client_has_records
    AppError.INVALID_EMAIL -> R.string.error_invalid_email
    AppError.INVALID_HOURS -> R.string.error_invalid_hours
    AppError.INVALID_RATE -> R.string.error_invalid_rate
    AppError.INVALID_EXPENSES -> R.string.error_invalid_expenses
    AppError.INVALID_DISTANCE -> R.string.error_invalid_distance
    AppError.INVALID_VAT_RATE -> R.string.error_invalid_vat_rate
    AppError.INVALID_MILEAGE_RATE -> R.string.error_invalid_mileage_rate
    AppError.NO_JOBS_SELECTED -> R.string.error_no_jobs_selected
    AppError.INVOICE_JOBS_INVALID -> R.string.error_invoice_jobs_invalid
    AppError.PHOTO_FAILED -> R.string.error_photo_failed
    AppError.INVALID_PERCENTAGE -> R.string.error_invalid_percentage
    AppError.PERCENTAGES_NOT_100 -> R.string.error_percentages_not_100
    AppError.NO_WORKERS -> R.string.error_no_workers
    AppError.WORKER_NOT_FOUND -> R.string.error_worker_not_found
    AppError.WORKER_NOT_SELECTED -> R.string.error_worker_not_selected
    AppError.DUPLICATE_WORKER -> R.string.error_duplicate_worker
    AppError.INVALID_WORKER_DEFAULT_PERCENTAGE -> R.string.error_invalid_worker_default_percentage
    AppError.WORKER_HAS_RECORDS -> R.string.error_worker_has_records
    AppError.INVALID_JOB_STATUS -> R.string.error_invalid_job_status
    AppError.JOB_NOT_FOUND -> R.string.error_job_not_found
    AppError.JOB_HAS_FINANCIAL_RECORDS -> R.string.error_job_has_financial_records
    AppError.JOB_NOT_COMPLETED -> R.string.error_job_not_completed
    AppError.JOB_TOTAL_ZERO -> R.string.error_job_total_zero
    AppError.INVALID_PAYMENT_AMOUNT -> R.string.error_invalid_payment_amount
    AppError.PAYMENT_NOT_FOUND -> R.string.error_payment_not_found
    AppError.DUPLICATE_PAYMENT -> R.string.error_duplicate_payment
    AppError.INVALID_PAYMENT_INVOICE -> R.string.error_invalid_payment_invoice
    AppError.PAYMENT_INVOICE_MISMATCH -> R.string.error_payment_invoice_mismatch
    AppError.INVALID_INVOICE_DATES -> R.string.error_invalid_invoice_dates
    AppError.INVALID_INVOICE_AMOUNT -> R.string.error_invalid_invoice_amount
    AppError.AMOUNT_EXCEEDS_UNBILLED -> R.string.error_amount_exceeds_unbilled
    AppError.INVOICE_ALREADY_EXISTS -> R.string.error_invoice_already_exists
    AppError.INVOICE_FULLY_BILLED -> R.string.error_invoice_fully_billed
    AppError.INVOICE_NOT_FOUND -> R.string.error_invoice_not_found
    AppError.INVOICE_NOT_DELETABLE -> R.string.error_invoice_not_deletable
    AppError.INVOICE_NOT_EDITABLE -> R.string.error_invoice_not_editable
    AppError.SELLER_NAME_REQUIRED -> R.string.error_seller_name_required
    AppError.CLIENT_NAME_REQUIRED -> R.string.error_client_name_required
    AppError.INVALID_INVOICE_STATUS_CHANGE -> R.string.error_invalid_invoice_status_change
    AppError.INVALID_SETTINGS -> R.string.error_invalid_settings
    AppError.CURRENCY_LOCKED -> R.string.error_currency_locked
    AppError.UNSUPPORTED_CURRENCY -> R.string.error_unsupported_currency
    AppError.INVALID_TERMS -> R.string.error_invalid_terms
    AppError.INVALID_INVOICE_PREFIX -> R.string.error_invalid_invoice_prefix
    AppError.INVALID_SEQUENCE -> R.string.error_invalid_sequence
    AppError.BACKUP_INVALID -> R.string.error_backup_invalid
    AppError.BACKUP_VERSION_UNSUPPORTED -> R.string.error_backup_version_unsupported
    AppError.BACKUP_VALIDATION_FAILED -> R.string.error_backup_validation_failed
    AppError.IO_ERROR -> R.string.error_io
    AppError.PDF_FAILED -> R.string.error_pdf_failed
    AppError.EMAIL_NO_APP -> R.string.error_email_no_app
    AppError.UPDATE_CHECK_FAILED -> R.string.error_update_check_failed
    AppError.UPDATE_DOWNLOAD_FAILED -> R.string.error_update_download_failed
    AppError.CHECKSUM_MISMATCH -> R.string.error_checksum_mismatch
    AppError.APK_INVALID -> R.string.error_apk_invalid
    AppError.APK_PACKAGE_MISMATCH -> R.string.error_apk_package_mismatch
    AppError.APK_VERSION_NOT_NEWER -> R.string.error_apk_version_not_newer
    AppError.APK_SIGNATURE_MISMATCH -> R.string.error_apk_signature_mismatch
    AppError.INSTALL_PERMISSION_REQUIRED -> R.string.error_install_permission_required
    AppError.INSTALLER_UNAVAILABLE -> R.string.error_installer_unavailable
    AppError.UNKNOWN -> R.string.error_unknown
}

@Composable
fun appErrorMessage(error: AppError): String = stringResource(appErrorRes(error))

@Composable
fun Throwable.appErrorMessage(): String = appErrorMessage(this.toAppError())

@StringRes
fun jobStatusRes(status: JobStatus): Int = when (status) {
    JobStatus.SCHEDULED -> R.string.status_job_scheduled
    JobStatus.IN_PROGRESS -> R.string.status_job_in_progress
    JobStatus.COMPLETED -> R.string.status_job_completed
    JobStatus.CANCELLED -> R.string.status_job_cancelled
}

@StringRes
fun jobStatusRes(status: String): Int = jobStatusRes(status.asJobStatus())

@StringRes
fun repeatRuleRes(rule: com.worklog.app.domain.model.RepeatRule): Int = when (rule) {
    com.worklog.app.domain.model.RepeatRule.NONE -> R.string.repeat_never
    com.worklog.app.domain.model.RepeatRule.WEEKLY -> R.string.repeat_weekly
    com.worklog.app.domain.model.RepeatRule.BIWEEKLY -> R.string.repeat_biweekly
    com.worklog.app.domain.model.RepeatRule.MONTHLY -> R.string.repeat_monthly
}

/** Short sentence for a repeating job, for example "Repeats every week". */
@StringRes
fun repeatSentenceRes(rule: com.worklog.app.domain.model.RepeatRule): Int = when (rule) {
    com.worklog.app.domain.model.RepeatRule.NONE -> R.string.repeat_never
    com.worklog.app.domain.model.RepeatRule.WEEKLY -> R.string.repeat_sentence_weekly
    com.worklog.app.domain.model.RepeatRule.BIWEEKLY -> R.string.repeat_sentence_biweekly
    com.worklog.app.domain.model.RepeatRule.MONTHLY -> R.string.repeat_sentence_monthly
}

@StringRes
fun paymentStatusRes(status: PaymentStatus): Int = when (status) {
    PaymentStatus.UNPAID -> R.string.status_payment_unpaid
    PaymentStatus.PARTIALLY_PAID -> R.string.status_payment_partially_paid
    PaymentStatus.FULLY_PAID -> R.string.status_payment_fully_paid
    PaymentStatus.OVERPAID -> R.string.status_payment_overpaid
}

@StringRes
fun invoiceStatusRes(status: InvoiceDisplayStatus): Int = when (status) {
    InvoiceDisplayStatus.DRAFT -> R.string.status_invoice_draft
    InvoiceDisplayStatus.READY -> R.string.status_invoice_ready
    InvoiceDisplayStatus.SENT -> R.string.status_invoice_sent
    InvoiceDisplayStatus.PARTIALLY_PAID -> R.string.status_invoice_partially_paid
    InvoiceDisplayStatus.PAID -> R.string.status_invoice_paid
    InvoiceDisplayStatus.OVERDUE -> R.string.status_invoice_overdue
}

@StringRes
fun paymentMethodRes(method: PaymentMethod): Int = when (method) {
    PaymentMethod.BANK_TRANSFER -> R.string.payment_method_bank_transfer
    PaymentMethod.CASH -> R.string.payment_method_cash
    PaymentMethod.CARD -> R.string.payment_method_card
    PaymentMethod.OTHER -> R.string.payment_method_other
}

@StringRes
fun paymentMethodRes(method: String): Int = paymentMethodRes(method.asPaymentMethod())

@StringRes
fun workedWithRes(value: WorkedWith): Int = when (value) {
    WorkedWith.ALONE -> R.string.worked_alone
    WorkedWith.WITH_COLLEAGUE -> R.string.worked_with_colleague
    WorkedWith.MULTIPLE_COLLEAGUES -> R.string.worked_with_multiple
}

@StringRes
fun workedWithRes(value: String): Int = workedWithRes(value.asWorkedWith())

@StringRes
fun invoiceBaseStatusRes(status: InvoiceBaseStatus): Int = when (status) {
    InvoiceBaseStatus.DRAFT -> R.string.status_invoice_draft
    InvoiceBaseStatus.READY -> R.string.status_invoice_ready
    InvoiceBaseStatus.SENT -> R.string.status_invoice_sent
}

@StringRes
fun invoiceBaseStatusRes(status: String): Int = invoiceBaseStatusRes(status.asInvoiceBaseStatus())
