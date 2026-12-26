package com.worklog.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.data.repository.InvoiceEditInput
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.AppLanguage
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.InvoiceBaseStatus
import com.worklog.app.domain.model.asInvoiceBaseStatus
import com.worklog.app.domain.model.toAppError
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.moneyToInput
import com.worklog.app.localisation.parseMoneyToMinor
import com.worklog.app.ui.components.AppDateField
import com.worklog.app.ui.components.AppDropdown
import com.worklog.app.ui.components.AppTextField
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.BannerTone
import com.worklog.app.ui.components.EmptyState
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.languageLabel
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch

/**
 * Edits an invoice before it is sent. The repository refreshes the invoice snapshot, line items,
 * VAT and totals from the current job, client and business settings, so the preview, PDF, email
 * and lists match at once. The invoice number and the DRAFT / READY status stay the same.
 */
@Composable
fun InvoiceEditScreen(
    vm: WorkLogViewModel,
    invoiceId: Long,
    onBack: () -> Unit,
    onSaved: () -> Unit,
) {
    val invoices by vm.invoices.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val item = invoices.firstOrNull { it.invoice.id == invoiceId }

    if (item == null) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = extra.background,
            topBar = { AppTopBar(title = stringResource(R.string.invoice_edit_title), onBack = onBack) },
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
    if (invoice.baseStatus.asInvoiceBaseStatus() == InvoiceBaseStatus.SENT) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = extra.background,
            topBar = { AppTopBar(title = stringResource(R.string.invoice_edit_title), onBack = onBack) },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                InfoBanner(text = stringResource(R.string.invoice_sent_no_edit), tone = BannerTone.INFO)
                SecondaryButton(text = stringResource(R.string.action_back), onClick = onBack, modifier = Modifier.fillMaxWidth())
            }
        }
        return
    }

    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    val singleJob = invoice.jobId != null
    val jobItem = if (singleJob) jobs.firstOrNull { it.job.id == invoice.jobId } else null
    val otherBilled = if (singleJob) {
        invoices.filter { it.invoice.id != invoice.id && it.coversJob(invoice.jobId!!) }.sumOf { it.invoice.totalMinor }
    } else {
        0L
    }
    val maxAmount = jobItem?.let { (it.job.totalMinor - otherBilled).coerceAtLeast(0L) }

    var invoiceDate by rememberSaveable(invoice.id) { mutableStateOf(invoice.invoiceDate) }
    var dueDate by rememberSaveable(invoice.id) { mutableStateOf(invoice.dueDate) }
    var languageTag by rememberSaveable(invoice.id) { mutableStateOf(invoice.language) }
    var amountText by rememberSaveable(invoice.id) { mutableStateOf(moneyToInput(invoice.totalMinor)) }
    var notes by rememberSaveable(invoice.id) { mutableStateOf(invoice.notes) }
    var instructions by rememberSaveable(invoice.id) { mutableStateOf(invoice.paymentInstructions) }
    var showMore by rememberSaveable(invoice.id) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val businessMissing = settings.businessName.isBlank()
    val canSave = !saving && !businessMissing

    fun submit() {
        errorMessage = null
        val parsedAmount = parseMoneyToMinor(amountText)
        val error: AppError? = when {
            businessMissing -> AppError.SELLER_NAME_REQUIRED
            dueDate < invoiceDate -> AppError.INVALID_INVOICE_DATES
            singleJob && (parsedAmount == null || parsedAmount <= 0L) -> AppError.INVALID_INVOICE_AMOUNT
            singleJob && maxAmount != null && parsedAmount != null && parsedAmount > maxAmount -> AppError.AMOUNT_EXCEEDS_UNBILLED
            else -> null
        }
        if (error != null) {
            errorMessage = context.getString(appErrorRes(error))
            return
        }
        saving = true
        scope.launch {
            vm.updateInvoice(
                invoiceId,
                InvoiceEditInput(
                    invoiceDate = invoiceDate,
                    dueDate = dueDate,
                    language = AppLanguage.fromTag(languageTag),
                    billingAmountMinor = if (singleJob) parsedAmount else null,
                    notes = notes,
                    paymentInstructions = instructions,
                ),
            ).onSuccess {
                saving = false
                onSaved()
            }.onFailure { failure ->
                saving = false
                errorMessage = context.getString(appErrorRes(failure.toAppError()))
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = { AppTopBar(title = stringResource(R.string.invoice_edit_title), onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InfoBanner(text = stringResource(R.string.invoice_edit_hint), tone = BannerTone.INFO)
            if (businessMissing) {
                InfoBanner(text = stringResource(R.string.invoice_business_missing), tone = BannerTone.WARNING)
            }
            SectionCard {
                Text(invoice.invoiceNumber, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    text = invoice.clientName.ifBlank { invoice.clientCompanyName },
                    style = MaterialTheme.typography.bodyMedium,
                    color = extra.secondaryText,
                )
                if (invoice.jobDescription.isNotBlank()) {
                    Text(
                        text = invoice.jobDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.secondaryText,
                    )
                }
            }
            SectionCard {
                Text(stringResource(R.string.invoice_builder_details_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                AppDateField(
                    label = stringResource(R.string.invoice_date),
                    epochDay = invoiceDate,
                    onDateSelected = {
                        invoiceDate = it
                        if (dueDate < it) dueDate = it
                    },
                    dateFormat = dateFormat,
                )
                Spacer(Modifier.height(10.dp))
                AppDateField(
                    label = stringResource(R.string.invoice_due_date),
                    epochDay = dueDate,
                    onDateSelected = { dueDate = it },
                    isError = dueDate < invoiceDate,
                    supportingText = if (dueDate < invoiceDate) stringResource(R.string.error_invalid_invoice_dates) else null,
                    dateFormat = dateFormat,
                )
                Spacer(Modifier.height(10.dp))
                if (singleJob) {
                    AppTextField(
                        value = amountText,
                        onValueChange = { amountText = it },
                        label = stringResource(R.string.invoice_builder_amount_currency, invoice.currency),
                        keyboardType = KeyboardType.Decimal,
                        supportingText = maxAmount?.let {
                            stringResource(R.string.invoice_edit_amount_hint, formatMoney(it, invoice.currency, locale))
                        },
                    )
                } else {
                    Text(
                        text = stringResource(
                            R.string.invoice_edit_combined_amount,
                            formatMoney(invoice.totalMinor, invoice.currency, locale),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.invoice_edit_combined_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.secondaryText,
                    )
                }
                Spacer(Modifier.height(6.dp))
                SecondaryButton(
                    text = stringResource(if (showMore) R.string.common_fewer_options else R.string.common_more_options),
                    onClick = { showMore = !showMore },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (showMore) {
                    Spacer(Modifier.height(4.dp))
                    AppDropdown(
                        label = stringResource(R.string.invoice_language),
                        selectedText = languageLabel(languageTag),
                        options = AppLanguage.entries.map { it.tag to languageLabel(it.tag) },
                        onSelected = { languageTag = it },
                        supportingText = stringResource(R.string.invoice_language_hint),
                    )
                    Spacer(Modifier.height(10.dp))
                    AppTextField(
                        label = stringResource(R.string.invoice_builder_payment_instructions),
                        value = instructions,
                        onValueChange = { instructions = it },
                        singleLine = false,
                        minLines = 2,
                        maxLines = 4,
                    )
                    Spacer(Modifier.height(10.dp))
                    AppTextField(
                        label = stringResource(R.string.invoice_notes),
                        value = notes,
                        onValueChange = { notes = it },
                        singleLine = false,
                        minLines = 2,
                        maxLines = 4,
                    )
                }
            }
            errorMessage?.let { InfoBanner(text = it, tone = BannerTone.ERROR) }
            PrimaryButton(
                text = stringResource(R.string.invoice_edit_save),
                onClick = { submit() },
                enabled = canSave,
                loading = saving,
                modifier = Modifier.fillMaxWidth(),
            )
            SecondaryButton(
                text = stringResource(R.string.action_cancel),
                onClick = onBack,
                enabled = !saving,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
