package com.worklog.app.localisation

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.core.content.FileProvider
import com.worklog.app.R
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.AppException
import com.worklog.app.domain.model.InvoiceItem
import java.io.File
import java.util.Locale

fun localizedContext(context: Context, languageTag: String): Context {
    val tag = normalizeLanguageTag(languageTag)
    val configuration = Configuration(context.resources.configuration)
    val locale = Locale.forLanguageTag(tag)
    configuration.setLocale(locale)
    configuration.setLayoutDirection(locale)
    return context.createConfigurationContext(configuration)
}

/** English context for invoices, invoice emails and the invoice preview, whatever the app language. */
fun invoiceContext(context: Context): Context = localizedContext(context, INVOICE_LANGUAGE_TAG)

fun invoicePdfFileName(invoiceNumber: String): String {
    val safe = invoiceNumber.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "invoice" }
    return "$safe.pdf"
}

fun invoiceEmailSubject(context: Context, item: InvoiceItem): String {
    val lc = invoiceContext(context)
    return lc.getString(R.string.email_subject, item.invoice.invoiceNumber, item.invoice.jobDescription)
}

fun invoiceEmailBody(context: Context, item: InvoiceItem): String {
    val lc = invoiceContext(context)
    val invoice = item.invoice
    val owner = invoice.sellerOwnerName.ifBlank { invoice.sellerName }
    val signature = if (invoice.sellerName.isNotBlank() && invoice.sellerName != owner) {
        "$owner\n${invoice.sellerName}"
    } else {
        owner
    }
    return lc.getString(R.string.email_body, invoice.invoiceNumber, signature)
}

fun buildInvoiceEmailIntent(context: Context, item: InvoiceItem, pdfFile: File): Intent {
    val intent = buildInvoiceSendIntent(context, item, pdfFile, includeRecipient = true)
    val handlers = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
    if (handlers.isEmpty()) throw AppException(AppError.EMAIL_NO_APP)
    return intent
}

fun buildInvoiceShareIntent(context: Context, item: InvoiceItem, pdfFile: File): Intent {
    val intent = buildInvoiceSendIntent(context, item, pdfFile, includeRecipient = false)
    val handlers = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
    if (handlers.isEmpty()) throw AppException(AppError.EMAIL_NO_APP)
    return intent
}

private fun buildInvoiceSendIntent(
    context: Context,
    item: InvoiceItem,
    pdfFile: File,
    includeRecipient: Boolean,
): Intent {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", pdfFile)
    val invoice = item.invoice
    return Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        if (includeRecipient && invoice.clientEmail.isNotBlank()) {
            putExtra(Intent.EXTRA_EMAIL, arrayOf(invoice.clientEmail))
        }
        putExtra(Intent.EXTRA_SUBJECT, invoiceEmailSubject(context, item))
        putExtra(Intent.EXTRA_TEXT, invoiceEmailBody(context, item))
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("invoice", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
