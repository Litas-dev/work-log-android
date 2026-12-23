package com.worklog.app.domain.model

/**
 * Every user-visible failure has a stable code. The UI maps the code to a string resource
 * in the active application language, so repositories and use cases stay free of Android code.
 */
enum class AppError {
    NAME_REQUIRED,
    DESCRIPTION_REQUIRED,
    INVALID_DATE,
    CLIENT_REQUIRED,
    CLIENT_NOT_FOUND,
    CLIENT_HAS_RECORDS,
    INVALID_EMAIL,
    INVALID_HOURS,
    INVALID_RATE,
    INVALID_EXPENSES,
    INVALID_PERCENTAGE,
    PERCENTAGES_NOT_100,
    NO_WORKERS,
    WORKER_NOT_FOUND,
    WORKER_NOT_SELECTED,
    DUPLICATE_WORKER,
    INVALID_WORKER_DEFAULT_PERCENTAGE,
    WORKER_HAS_RECORDS,
    INVALID_JOB_STATUS,
    JOB_NOT_FOUND,
    JOB_HAS_FINANCIAL_RECORDS,
    JOB_NOT_COMPLETED,
    JOB_TOTAL_ZERO,
    INVALID_PAYMENT_AMOUNT,
    PAYMENT_NOT_FOUND,
    DUPLICATE_PAYMENT,
    INVALID_PAYMENT_INVOICE,
    PAYMENT_INVOICE_MISMATCH,
    INVALID_INVOICE_DATES,
    INVALID_INVOICE_AMOUNT,
    AMOUNT_EXCEEDS_UNBILLED,
    INVOICE_ALREADY_EXISTS,
    INVOICE_FULLY_BILLED,
    INVOICE_NOT_FOUND,
    INVOICE_NOT_DELETABLE,
    SELLER_NAME_REQUIRED,
    CLIENT_NAME_REQUIRED,
    INVALID_INVOICE_STATUS_CHANGE,
    INVALID_SETTINGS,
    CURRENCY_LOCKED,
    UNSUPPORTED_CURRENCY,
    INVALID_TERMS,
    INVALID_INVOICE_PREFIX,
    INVALID_SEQUENCE,
    BACKUP_INVALID,
    BACKUP_VERSION_UNSUPPORTED,
    BACKUP_VALIDATION_FAILED,
    IO_ERROR,
    PDF_FAILED,
    EMAIL_NO_APP,
    UPDATE_CHECK_FAILED,
    UPDATE_DOWNLOAD_FAILED,
    CHECKSUM_MISMATCH,
    APK_INVALID,
    APK_PACKAGE_MISMATCH,
    APK_VERSION_NOT_NEWER,
    APK_SIGNATURE_MISMATCH,
    INSTALL_PERMISSION_REQUIRED,
    INSTALLER_UNAVAILABLE,
    UNKNOWN,
}

class AppException(
    val error: AppError,
    cause: Throwable? = null,
    val detail: String? = null,
) : Exception(error.name, cause)

fun Throwable.toAppError(): AppError = (this as? AppException)?.error ?: AppError.UNKNOWN

fun appFailure(error: AppError, cause: Throwable? = null, detail: String? = null): Nothing =
    throw AppException(error, cause, detail)
