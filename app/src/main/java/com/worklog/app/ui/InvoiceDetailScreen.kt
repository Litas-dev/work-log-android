package com.worklog.app.ui

import android.content.Context
import android.content.Intent
import android.print.PrintAttributes
import android.print.PrintAttributes.MediaSize
import android.print.PrintManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.InvoiceBaseStatus
import com.worklog.app.domain.model.InvoiceItem
import com.worklog.app.domain.model.asInvoiceBaseStatus
import com.worklog.app.localisation.buildInvoiceEmailIntent
import com.worklog.app.localisation.buildInvoiceShareIntent
import com.worklog.app.localisation.formatDate
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.formatNumber
import com.worklog.app.localisation.formatPercent
import com.worklog.app.localisation.invoiceContext
import com.worklog.app.localisation.invoiceLocale
import com.worklog.app.localisation.invoicePdfFileName
import com.worklog.app.pdf.InvoicePrintAdapter
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.BannerTone
import com.worklog.app.ui.components.ConfirmDialog
import com.worklog.app.ui.components.DangerButton
import com.worklog.app.ui.components.EmptyState
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.InvoiceStatusBadge
import com.worklog.app.ui.components.KeyValueRow
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.ThinDivider
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// Invoice detail and preview
// ---------------------------------------------------------------------------

@Composable
fun InvoiceDetailScreen(
    vm: WorkLogViewModel,
    invoiceId: Long,
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
) {
    val invoices by vm.invoices.collectAsStateWithLifecycle()
    val item = invoices.firstOrNull { it.invoice.id == invoiceId }
    val extra = LocalWorkLogColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var busy by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showAddPayment by remember { mutableStateOf(false) }

    val pdfSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                vm.saveInvoicePdfToUri(invoiceId, uri)
                    .onSuccess { snackbar.showSnackbar(context.getString(R.string.invoice_pdf_saved)) }
                    .onFailure { error -> snackbar.showSnackbar(error.invoiceErrorText(context)) }
                busy = false
            }
        }
    }

    if (item == null) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = extra.background,
            topBar = { AppTopBar(title = stringResource(R.string.invoice_detail_title), onBack = onBack) },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    icon = Icons.Default.Email,
                    title = stringResource(R.string.invoice_not_found_title),
                    message = stringResource(R.string.invoice_not_found_message),
                    actionLabel = stringResource(R.string.action_back),
                    onAction = onBack,
                )
            }
        }
        return
    }

    val invoice = item.invoice
    val baseStatus = invoice.baseStatus.asInvoiceBaseStatus()

    fun showError(error: Throwable) {
        scope.launch { snackbar.showSnackbar(error.invoiceErrorText(context)) }
    }

    fun sharePdf() {
        busy = true
        scope.launch {
            vm.prepareInvoicePdfFile(invoiceId)
                .onSuccess { file ->
                    runCatching { buildInvoiceShareIntent(context, item, file) }
                        .onSuccess { intent ->
                            runCatching {
                                context.startActivity(Intent.createChooser(intent, context.getString(R.string.invoice_share_chooser_title)))
                            }.onFailure { showError(it) }
                        }
                        .onFailure { showError(it) }
                }
                .onFailure { showError(it) }
            busy = false
        }
    }

    fun emailPdf() {
        busy = true
        scope.launch {
            vm.prepareInvoicePdfFile(invoiceId)
                .onSuccess { file ->
                    runCatching { buildInvoiceEmailIntent(context, item, file) }
                        .onSuccess { intent ->
                            runCatching {
                                context.startActivity(Intent.createChooser(intent, context.getString(R.string.invoice_email_chooser_title)))
                            }.onSuccess {
                                scope.launch { snackbar.showSnackbar(context.getString(R.string.invoice_email_opened_note)) }
                            }.onFailure { showError(it) }
                        }
                        .onFailure { showError(it) }
                }
                .onFailure { showError(it) }
            busy = false
        }
    }

    fun printPdf() {
        busy = true
        scope.launch {
            vm.generateInvoicePdf(invoiceId)
                .onSuccess { bytes ->
                    val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
                    if (printManager == null) {
                        showError(AppError.PDF_FAILED.let { com.worklog.app.domain.model.AppException(it) })
                    } else {
                        runCatching {
                            printManager.print(
                                "invoice-${invoice.invoiceNumber}",
                                InvoicePrintAdapter(context, "invoice-${invoice.invoiceNumber}", bytes),
                                PrintAttributes.Builder().setMediaSize(MediaSize.ISO_A4).build(),
                            )
                        }.onFailure { showError(it) }
                    }
                }
                .onFailure { showError(it) }
            busy = false
        }
    }

    fun changeStatus(newStatus: InvoiceBaseStatus) {
        busy = true
        scope.launch {
            vm.updateInvoiceStatus(invoiceId, newStatus)
                .onSuccess {
                    snackbar.showSnackbar(
                        context.getString(if (newStatus == InvoiceBaseStatus.READY) R.string.invoice_marked_ready else R.string.invoice_marked_sent),
                    )
                }
                .onFailure { showError(it) }
            busy = false
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = { AppTopBar(title = invoice.invoiceNumber, onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text(invoice.invoiceNumber, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text(
                            text = invoice.clientName.ifBlank { invoice.clientCompanyName },
                            style = MaterialTheme.typography.bodyMedium,
                            color = extra.secondaryText,
                        )
                    }
                    InvoiceStatusBadge(item.financials.displayStatus)
                }
                Spacer(Modifier.height(10.dp))
                when (baseStatus) {
                    InvoiceBaseStatus.DRAFT -> {
                        InfoBanner(text = stringResource(R.string.invoice_draft_note), tone = BannerTone.INFO)
                        Spacer(Modifier.height(8.dp))
                        PrimaryButton(
                            text = stringResource(R.string.invoice_edit_title),
                            onClick = { onEdit(invoice.id) },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        PrimaryButton(
                            text = stringResource(R.string.invoice_mark_ready),
                            onClick = { changeStatus(InvoiceBaseStatus.READY) },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    InvoiceBaseStatus.READY -> {
                        InfoBanner(text = stringResource(R.string.invoice_ready_note), tone = BannerTone.INFO)
                        Spacer(Modifier.height(8.dp))
                        PrimaryButton(
                            text = stringResource(R.string.invoice_edit_title),
                            onClick = { onEdit(invoice.id) },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        PrimaryButton(
                            text = stringResource(R.string.action_email_invoice),
                            onClick = { emailPdf() },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        SecondaryButton(
                            text = stringResource(R.string.invoice_mark_sent),
                            onClick = { changeStatus(InvoiceBaseStatus.SENT) },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    InvoiceBaseStatus.SENT -> {
                        InfoBanner(text = stringResource(R.string.invoice_sent_note), tone = BannerTone.SUCCESS)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.invoice_sent_no_edit),
                            style = MaterialTheme.typography.bodySmall,
                            color = extra.secondaryText,
                        )
                        Spacer(Modifier.height(8.dp))
                        SecondaryButton(
                            text = stringResource(R.string.action_email_invoice),
                            onClick = { emailPdf() },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (baseStatus != InvoiceBaseStatus.DRAFT && item.financials.balanceMinor > 0) {
                    Spacer(Modifier.height(8.dp))
                    if (baseStatus == InvoiceBaseStatus.SENT) {
                        PrimaryButton(
                            text = stringResource(R.string.invoice_add_payment),
                            onClick = { showAddPayment = true },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        SecondaryButton(
                            text = stringResource(R.string.invoice_add_payment),
                            onClick = { showAddPayment = true },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    SecondaryButton(
                        text = stringResource(R.string.action_save_pdf),
                        onClick = { pdfSaver.launch(invoicePdfFileName(invoice.invoiceNumber)) },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    )
                    SecondaryButton(
                        text = stringResource(R.string.action_share_pdf),
                        onClick = { sharePdf() },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                SecondaryButton(
                    text = stringResource(R.string.action_print_invoice),
                    onClick = { printPdf() },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.invoice_email_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.secondaryText,
                )
                if (baseStatus == InvoiceBaseStatus.DRAFT) {
                    Spacer(Modifier.height(10.dp))
                    DangerButton(
                        text = stringResource(R.string.invoice_delete_draft),
                        onClick = { showDeleteConfirm = true },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            InvoicePreviewCard(item = item)
        }
    }

    if (showAddPayment) {
        val savedText = stringResource(R.string.invoice_payment_saved)
        InvoicePaymentDialog(
            vm = vm,
            item = item,
            onDismiss = { showAddPayment = false },
            onSaved = {
                showAddPayment = false
                scope.launch { snackbar.showSnackbar(savedText) }
            },
        )
    }
    if (showDeleteConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.invoice_delete_draft_title),
            text = stringResource(R.string.invoice_delete_draft_message, invoice.invoiceNumber),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                busy = true
                scope.launch {
                    vm.deleteInvoice(invoiceId)
                        .onSuccess {
                            busy = false
                            onBack()
                        }
                        .onFailure { error ->
                            busy = false
                            showError(error)
                        }
                }
            },
        )
    }
}

private fun pdfMethodLabel(lc: Context, method: String): String = lc.getString(
    when (method) {
        "BANK_TRANSFER" -> R.string.pdf_method_bank_transfer
        "CASH" -> R.string.pdf_method_cash
        "CARD" -> R.string.pdf_method_card
        else -> R.string.pdf_method_other
    },
)

private fun pdfItemLabel(lc: Context, kind: String): String = lc.getString(
    when (kind) {
        "LABOUR" -> R.string.pdf_item_labour
        "EXPENSES" -> R.string.pdf_item_expenses
        else -> R.string.pdf_item_partial
    },
)

@Composable
private fun InvoicePreviewCard(item: InvoiceItem) {
    val context = LocalContext.current
    val extra = LocalWorkLogColors.current
    val invoice = item.invoice
    // The preview matches the PDF: invoice text and formatting are always English.
    val lc = remember { invoiceContext(context) }
    val previewLocale = remember { invoiceLocale() }
    val money = { minor: Long -> formatMoney(minor, invoice.currency, previewLocale) }

    SectionCard(contentPadding = PaddingValues(0.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(extra.topBar)
                .padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = invoice.sellerName,
                        style = MaterialTheme.typography.titleMedium,
                        color = extra.onTopBar,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = lc.getString(R.string.pdf_invoice_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = extra.heroAccent,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = lc.getString(R.string.pdf_invoice_number),
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.onTopBar.copy(alpha = 0.8f),
                    )
                    Text(
                        text = invoice.invoiceNumber,
                        style = MaterialTheme.typography.titleSmall,
                        color = extra.onTopBar,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = lc.getString(R.string.pdf_from),
                style = MaterialTheme.typography.labelSmall,
                color = extra.secondaryText,
                fontWeight = FontWeight.Bold,
            )
            Text(invoice.sellerName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            val sellerLines = buildList {
                if (invoice.sellerOwnerName.isNotBlank() && invoice.sellerOwnerName != invoice.sellerName) add(invoice.sellerOwnerName)
                if (invoice.sellerAddress.isNotBlank()) add(invoice.sellerAddress)
                if (invoice.sellerEmail.isNotBlank()) add(invoice.sellerEmail)
                if (invoice.sellerPhone.isNotBlank()) add(invoice.sellerPhone)
                if (invoice.sellerOrgNumber.isNotBlank()) add(lc.getString(R.string.pdf_org_number, invoice.sellerOrgNumber))
                if (invoice.sellerVatNumber.isNotBlank()) add(lc.getString(R.string.pdf_vat_number, invoice.sellerVatNumber))
            }
            sellerLines.forEach { line ->
                Text(line, style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = lc.getString(R.string.pdf_bill_to),
                style = MaterialTheme.typography.labelSmall,
                color = extra.secondaryText,
                fontWeight = FontWeight.Bold,
            )
            Text(invoice.clientName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            val clientLines = buildList {
                if (invoice.clientCompanyName.isNotBlank() && invoice.clientCompanyName != invoice.clientName) add(invoice.clientCompanyName)
                if (invoice.clientContactPerson.isNotBlank()) add(lc.getString(R.string.pdf_attn, invoice.clientContactPerson))
                if (invoice.clientBillingAddress.isNotBlank()) add(invoice.clientBillingAddress)
                if (invoice.clientEmail.isNotBlank()) add(invoice.clientEmail)
                if (invoice.clientPhone.isNotBlank()) add(invoice.clientPhone)
                if (invoice.clientOrgNumber.isNotBlank()) add(lc.getString(R.string.pdf_org_number, invoice.clientOrgNumber))
            }
            clientLines.forEach { line ->
                Text(line, style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
            }
            ThinDivider()
            KeyValueRow(
                lc.getString(R.string.pdf_invoice_date),
                formatDate(invoice.invoiceDate, DateFormatOption.SYSTEM, previewLocale),
            )
            KeyValueRow(
                lc.getString(R.string.pdf_due_date),
                formatDate(invoice.dueDate, DateFormatOption.SYSTEM, previewLocale),
            )
            ThinDivider()
            Text(
                text = lc.getString(R.string.pdf_work_details),
                style = MaterialTheme.typography.labelSmall,
                color = extra.secondaryText,
                fontWeight = FontWeight.Bold,
            )
            if (invoice.jobAddress.isNotBlank()) {
                Text(
                    text = lc.getString(R.string.pdf_work_address, invoice.jobAddress),
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.secondaryText,
                )
            }
            Spacer(Modifier.height(6.dp))
            item.items.forEachIndexed { index, line ->
                if (index > 0) ThinDivider()
                Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = pdfItemLabel(lc, line.kind),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (line.description.isNotBlank() && line.kind != "EXPENSES") {
                            Text(
                                text = line.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.secondaryText,
                            )
                        }
                        // Older expense rows were saved without quantity and rate. Show them as 1 x amount.
                        val isLegacyExpense = line.kind == "EXPENSES" && line.quantity == null && line.unitRateMinor == null
                        val qty = line.quantity ?: if (isLegacyExpense) 1.0 else null
                        val rate = line.unitRateMinor ?: if (isLegacyExpense) line.totalMinor else null
                        if (qty != null && rate != null) {
                            Text(
                                text = "${formatNumber(qty, previewLocale, 4)} × ${money(rate)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.secondaryText,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = money(line.totalMinor),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            ThinDivider()
            if (invoice.vatMinor > 0) {
                KeyValueRow(lc.getString(R.string.pdf_subtotal), money(invoice.totalMinor - invoice.vatMinor))
                KeyValueRow(
                    if (invoice.vatRatePercent > 0) {
                        lc.getString(R.string.pdf_vat_line, formatPercent(invoice.vatRatePercent, previewLocale))
                    } else {
                        lc.getString(R.string.pdf_vat_generic)
                    },
                    money(invoice.vatMinor),
                )
            }
            KeyValueRow(lc.getString(R.string.pdf_invoice_total), money(invoice.totalMinor), bold = true)
            KeyValueRow(lc.getString(R.string.pdf_payments_received), money(item.financials.paidMinor))
            if (item.financials.creditMinor > 0) {
                KeyValueRow(
                    lc.getString(R.string.pdf_credit_balance),
                    money(item.financials.creditMinor),
                    valueColor = extra.success,
                    bold = true,
                )
            }
            Spacer(Modifier.height(8.dp))
            val highlightContainer = if (item.financials.balanceMinor == 0L) extra.successContainer else extra.accent
            val highlightContent = if (item.financials.balanceMinor == 0L) extra.onSuccessContainer else extra.onAccent
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(highlightContainer, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text(
                    text = lc.getString(R.string.pdf_balance_due),
                    style = MaterialTheme.typography.labelLarge,
                    color = highlightContent,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = money(item.financials.balanceMinor),
                    style = MaterialTheme.typography.titleLarge,
                    color = highlightContent,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = lc.getString(R.string.pdf_payment_history),
                style = MaterialTheme.typography.labelSmall,
                color = extra.secondaryText,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            if (item.payments.isEmpty()) {
                Text(
                    text = lc.getString(R.string.pdf_no_payments),
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.secondaryText,
                )
            } else {
                item.payments.forEach { payment ->
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = formatDate(payment.date, DateFormatOption.SYSTEM, previewLocale),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                            )
                            val detail = listOf(pdfMethodLabel(lc, payment.method), payment.reference)
                                .filter { it.isNotBlank() }.joinToString(" · ")
                            Text(detail, style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                        }
                        Text(money(payment.amountMinor), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (invoice.paymentInstructions.isNotBlank()) {
                ThinDivider()
                Text(
                    text = lc.getString(R.string.pdf_payment_instructions),
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.secondaryText,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                Text(invoice.paymentInstructions, style = MaterialTheme.typography.bodySmall)
            }
            if (invoice.notes.isNotBlank()) {
                ThinDivider()
                Text(
                    text = lc.getString(R.string.pdf_notes),
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.secondaryText,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                Text(invoice.notes, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
