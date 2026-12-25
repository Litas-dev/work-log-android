package com.worklog.app.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.data.repository.InvoiceInput
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.AppLanguage
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.InvoiceBaseStatus
import com.worklog.app.domain.model.InvoiceDisplayStatus
import com.worklog.app.domain.model.InvoiceItem
import com.worklog.app.domain.model.JobItem
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.asInvoiceBaseStatus
import com.worklog.app.domain.model.toAppError
import com.worklog.app.localisation.formatDate
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.moneyToInput
import com.worklog.app.localisation.parseMoneyToMinor
import com.worklog.app.localisation.todayEpochDay
import com.worklog.app.ui.components.AppDateField
import com.worklog.app.ui.components.AppDropdown
import com.worklog.app.ui.components.AppTextField
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.BannerTone
import com.worklog.app.ui.components.ChoiceChip
import com.worklog.app.ui.components.EmptyState
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.InvoiceStatusBadge
import com.worklog.app.ui.components.KeyValueRow
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch

internal fun Throwable.invoiceErrorText(context: Context): String = context.getString(appErrorRes(this.toAppError()))

private val invoiceFilterKeys = listOf("all", "unpaid", "paid")

@Composable
private fun invoiceFilterLabel(key: String): String = when (key) {
    "all" -> stringResource(R.string.common_all)
    "unpaid" -> stringResource(R.string.invoice_filter_unpaid)
    "paid" -> stringResource(R.string.status_invoice_paid)
    "draft" -> stringResource(R.string.status_invoice_draft)
    "ready" -> stringResource(R.string.status_invoice_ready)
    "sent" -> stringResource(R.string.status_invoice_sent)
    "partially_paid" -> stringResource(R.string.status_invoice_partially_paid)
    "overdue" -> stringResource(R.string.status_invoice_overdue)
    else -> key
}

private fun invoiceMatchesFilter(key: String, row: InvoiceItem): Boolean {
    val base = row.invoice.baseStatus.asInvoiceBaseStatus()
    return when (key) {
        "all" -> true
        "unpaid" -> base != InvoiceBaseStatus.DRAFT && row.financials.balanceMinor > 0
        "paid" -> row.financials.displayStatus == InvoiceDisplayStatus.PAID
        "draft" -> row.financials.displayStatus == InvoiceDisplayStatus.DRAFT
        "ready" -> row.financials.displayStatus == InvoiceDisplayStatus.READY
        "sent" -> row.financials.displayStatus == InvoiceDisplayStatus.SENT
        "partially_paid" -> row.financials.displayStatus == InvoiceDisplayStatus.PARTIALLY_PAID
        "overdue" -> row.financials.displayStatus == InvoiceDisplayStatus.OVERDUE
        else -> true
    }
}

@Composable
fun InvoicesScreen(
    vm: WorkLogViewModel,
    initialFilter: String?,
    initialFrom: Long?,
    initialTo: Long?,
    onOpenInvoice: (Long) -> Unit,
    onOpenJobs: () -> Unit,
) {
    val invoices by vm.invoices.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    var filter by rememberSaveable { mutableStateOf(initialFilter?.takeIf { it in invoiceFilterKeys } ?: "all") }
    var search by rememberSaveable { mutableStateOf("") }
    val fromFilter = initialFrom
    val toFilter = initialTo

    val filtered = remember(invoices, filter, search, fromFilter, toFilter, locale) {
        val query = search.trim().lowercase(locale)
        invoices.filter { row ->
            val inv = row.invoice
            val searchOk = query.isEmpty() ||
                inv.invoiceNumber.lowercase(locale).contains(query) ||
                inv.clientName.lowercase(locale).contains(query) ||
                inv.jobDescription.lowercase(locale).contains(query)
            val dateOk = if (fromFilter != null && toFilter != null) {
                inv.invoiceDate in minOf(fromFilter, toFilter)..maxOf(fromFilter, toFilter)
            } else {
                true
            }
            invoiceMatchesFilter(filter, row) && searchOk && dateOk
        }
    }
    val shownOutstanding = filtered.filter { it.invoice.baseStatus != InvoiceBaseStatus.DRAFT.name }
        .sumOf { it.financials.balanceMinor }
    val dateFiltered = fromFilter != null && toFilter != null

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { AppTopBar(title = stringResource(R.string.invoices_title)) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                AppTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = stringResource(R.string.invoices_search),
                    placeholder = stringResource(R.string.invoices_search_hint),
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(invoiceFilterKeys) { key ->
                        ChoiceChip(
                            label = invoiceFilterLabel(key),
                            selected = filter == key,
                            onClick = { filter = key },
                        )
                    }
                }
            }
            if (invoices.isNotEmpty()) {
                item {
                    SectionCard {
                        Text(stringResource(R.string.invoices_summary_title), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        KeyValueRow(
                            label = stringResource(R.string.invoices_shown_count),
                            value = filtered.size.toString(),
                        )
                        KeyValueRow(
                            label = stringResource(R.string.invoices_shown_outstanding),
                            value = formatMoney(shownOutstanding, settings.currency, locale),
                            bold = true,
                            valueColor = if (shownOutstanding > 0) extra.onWarningContainer else MaterialTheme.colorScheme.onSurface,
                        )
                        if (dateFiltered) {
                            Text(
                                text = stringResource(
                                    R.string.jobs_filtered_by_dates,
                                    formatDate(minOf(fromFilter!!, toFilter!!), dateFormat, locale),
                                    formatDate(maxOf(fromFilter!!, toFilter!!), dateFormat, locale),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.secondaryText,
                            )
                        }
                    }
                }
            }
            if (invoices.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Default.Email,
                        title = stringResource(R.string.invoices_empty_title),
                        message = stringResource(R.string.invoices_empty_message),
                        actionLabel = stringResource(R.string.invoices_go_to_jobs),
                        onAction = onOpenJobs,
                    )
                }
            } else if (filtered.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Default.Email,
                        title = stringResource(R.string.invoices_no_matches_title),
                        message = stringResource(R.string.invoices_no_matches_message),
                        actionLabel = stringResource(R.string.jobs_clear_filters),
                        onAction = {
                            filter = "all"
                            search = ""
                        },
                    )
                }
            } else {
                items(filtered, key = { "invoice:${it.invoice.id}" }) { row ->
                    val inv = row.invoice
                    SectionCard(onClick = { onOpenInvoice(inv.id) }) {
                        Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(inv.invoiceNumber, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    text = inv.clientName.ifBlank { inv.clientCompanyName },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${formatDate(inv.invoiceDate, dateFormat, locale)} · ${stringResource(R.string.invoice_due_short, formatDate(inv.dueDate, dateFormat, locale))}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extra.secondaryText,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            InvoiceStatusBadge(row.financials.displayStatus)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.invoice_total),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extra.secondaryText,
                                )
                                Text(
                                    text = formatMoney(inv.totalMinor, inv.currency, locale),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            if (row.financials.balanceMinor > 0) {
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = stringResource(R.string.invoice_balance_due),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extra.secondaryText,
                                    )
                                    Text(
                                        text = formatMoney(row.financials.balanceMinor, inv.currency, locale),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (row.financials.isOverdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            } else {
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = stringResource(R.string.payments_received),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extra.secondaryText,
                                    )
                                    Text(
                                        text = formatMoney(row.financials.paidMinor, inv.currency, locale),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = extra.success,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Invoice builder
// ---------------------------------------------------------------------------

@Composable
fun InvoiceBuilderScreen(
    vm: WorkLogViewModel,
    jobId: Long,
    onBack: () -> Unit,
    onCreated: (Long) -> Unit,
    onOpenInvoice: (Long) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val items = jobs.firstOrNull { it.job.id == jobId }
    val extra = LocalWorkLogColors.current
    val item = items
    if (item == null) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = extra.background,
            topBar = { AppTopBar(title = stringResource(R.string.invoice_builder_title), onBack = onBack) },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    icon = Icons.Default.Email,
                    title = stringResource(R.string.job_not_found_title),
                    message = stringResource(R.string.job_not_found_message),
                    actionLabel = stringResource(R.string.action_back),
                    onAction = onBack,
                )
            }
        }
    } else {
        InvoiceBuilderContent(vm, item, onBack, onCreated, onOpenInvoice, onOpenSettings)
    }
}

@Composable
private fun InvoiceBuilderContent(
    vm: WorkLogViewModel,
    jobItem: JobItem,
    onBack: () -> Unit,
    onCreated: (Long) -> Unit,
    onOpenInvoice: (Long) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val invoices by vm.invoices.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    val prefs by vm.preferences.collectAsStateWithLifecycle()
    val jobInvoices = invoices.filter { it.invoice.jobId == jobItem.job.id }
    val remaining = jobItem.unbilledMinor
    val job = jobItem.job

    if (job.status != JobStatus.COMPLETED.name) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = extra.background,
            topBar = { AppTopBar(title = stringResource(R.string.invoice_builder_title), onBack = onBack) },
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                InfoBanner(text = stringResource(R.string.invoice_only_completed), tone = BannerTone.WARNING)
                SecondaryButton(text = stringResource(R.string.action_back), onClick = onBack, modifier = Modifier.fillMaxWidth())
            }
        }
        return
    }
    if (remaining <= 0L) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = extra.background,
            topBar = { AppTopBar(title = stringResource(R.string.invoice_builder_title), onBack = onBack) },
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                InfoBanner(text = stringResource(R.string.invoice_job_fully_invoiced), tone = BannerTone.SUCCESS)
                jobInvoices.forEach { invoiceItem ->
                    SectionCard(onClick = { onOpenInvoice(invoiceItem.invoice.id) }) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(invoiceItem.invoice.invoiceNumber, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    text = formatMoney(invoiceItem.invoice.totalMinor, invoiceItem.invoice.currency, locale),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = extra.secondaryText,
                                )
                            }
                            InvoiceStatusBadge(invoiceItem.financials.displayStatus)
                        }
                    }
                }
                SecondaryButton(text = stringResource(R.string.action_back), onClick = onBack, modifier = Modifier.fillMaxWidth())
            }
        }
        return
    }

    val today = remember { todayEpochDay() }
    var invoiceDate by rememberSaveable(job.id) { mutableStateOf(today) }
    var dueDate by rememberSaveable(job.id) { mutableStateOf(today + settings.defaultPaymentTermsDays) }
    // New invoices start in the app language. The user can change this per invoice.
    var languageTag by rememberSaveable(job.id) { mutableStateOf(prefs?.languageTag ?: AppLanguage.ENGLISH.tag) }
    var amountText by rememberSaveable(job.id) { mutableStateOf(moneyToInput(remaining)) }
    var notes by rememberSaveable(job.id) { mutableStateOf("") }
    var instructions by rememberSaveable(job.id) { mutableStateOf(settings.paymentInstructions) }
    var allowAdditional by rememberSaveable(job.id) { mutableStateOf(false) }
    var showMore by rememberSaveable(job.id) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val businessMissing = settings.businessName.isBlank()
    val canSubmit = !saving && !businessMissing && (jobInvoices.isEmpty() || allowAdditional)

    fun submit(asDraft: Boolean) {
        errorMessage = null
        val amount = parseMoneyToMinor(amountText) ?: 0L
        val error: AppError? = when {
            jobInvoices.isNotEmpty() && !allowAdditional -> AppError.INVOICE_ALREADY_EXISTS
            businessMissing -> AppError.SELLER_NAME_REQUIRED
            dueDate < invoiceDate -> AppError.INVALID_INVOICE_DATES
            amount <= 0L -> AppError.INVALID_INVOICE_AMOUNT
            amount > remaining -> AppError.AMOUNT_EXCEEDS_UNBILLED
            else -> null
        }
        if (error != null) {
            errorMessage = context.getString(appErrorRes(error))
            return
        }
        saving = true
        scope.launch {
            vm.createInvoice(
                InvoiceInput(
                    jobId = job.id,
                    invoiceDate = invoiceDate,
                    dueDate = dueDate,
                    language = AppLanguage.fromTag(languageTag),
                    billingAmountMinor = amount,
                    notes = notes,
                    paymentInstructions = instructions,
                    saveAsDraft = asDraft,
                    allowAdditionalInvoice = allowAdditional,
                ),
            ).onSuccess { id ->
                onMain {
                    saving = false
                    onCreated(id)
                }
            }.onFailure { failure ->
                onMain {
                    saving = false
                    errorMessage = context.getString(appErrorRes(failure.toAppError()))
                }
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = { AppTopBar(title = stringResource(R.string.invoice_builder_title), onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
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
            if (businessMissing) {
                InfoBanner(
                    text = stringResource(R.string.invoice_business_missing),
                    tone = BannerTone.WARNING,
                    actionLabel = stringResource(R.string.invoice_open_settings),
                    onAction = onOpenSettings,
                )
            }
            if (jobInvoices.isNotEmpty()) {
                SectionCard(containerColor = extra.warningContainer) {
                    Text(
                        text = stringResource(R.string.invoice_builder_existing_warning, jobInvoices.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = extra.onWarningContainer,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(R.string.invoice_builder_allow_additional),
                            style = MaterialTheme.typography.bodyMedium,
                            color = extra.onWarningContainer,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = allowAdditional, onCheckedChange = { allowAdditional = it })
                    }
                }
            }

            SectionCard {
                Text(stringResource(R.string.invoice_builder_job_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                KeyValueRow(stringResource(R.string.invoice_builder_client), jobItem.client?.name ?: stringResource(R.string.common_no_client))
                KeyValueRow(stringResource(R.string.invoice_builder_job_total), formatMoney(job.totalMinor, job.currency, locale))
                KeyValueRow(stringResource(R.string.invoice_builder_already_invoiced), formatMoney(jobItem.billedMinor, job.currency, locale))
                KeyValueRow(
                    stringResource(R.string.invoice_builder_unbilled),
                    formatMoney(remaining, job.currency, locale),
                    bold = true,
                )
                KeyValueRow(stringResource(R.string.invoice_builder_payments), formatMoney(jobItem.paymentSummary.paidMinor, job.currency, locale))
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
                AppTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = stringResource(R.string.invoice_builder_amount_currency, job.currency),
                    keyboardType = KeyboardType.Decimal,
                    supportingText = stringResource(R.string.invoice_builder_amount_hint, formatMoney(remaining, job.currency, locale)),
                )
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
                        selectedText = stringResource(if (languageTag == "lt") R.string.language_lithuanian else R.string.language_english),
                        options = listOf(
                            AppLanguage.ENGLISH.tag to stringResource(R.string.language_english),
                            AppLanguage.LITHUANIAN.tag to stringResource(R.string.language_lithuanian),
                        ),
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

            if (errorMessage != null) {
                InfoBanner(text = errorMessage!!, tone = BannerTone.ERROR)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                SecondaryButton(
                    text = stringResource(R.string.invoice_builder_save_draft),
                    onClick = { submit(true) },
                    enabled = canSubmit,
                    modifier = Modifier.weight(1f),
                )
                PrimaryButton(
                    text = stringResource(R.string.invoice_builder_create),
                    onClick = { submit(false) },
                    enabled = canSubmit,
                    loading = saving,
                    modifier = Modifier.weight(1f),
                )
            }
            SecondaryButton(text = stringResource(R.string.action_cancel), onClick = onBack, enabled = !saving, modifier = Modifier.fillMaxWidth())
        }
    }
}
