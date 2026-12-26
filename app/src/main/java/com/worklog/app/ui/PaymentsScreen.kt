package com.worklog.app.ui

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.data.database.PaymentEntity
import com.worklog.app.data.repository.PaymentInput
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.PaymentMethod
import com.worklog.app.domain.model.asPaymentMethod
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
import com.worklog.app.ui.components.ConfirmDialog
import com.worklog.app.ui.components.DangerButton
import com.worklog.app.ui.components.EmptyState
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.KeyValueRow
import com.worklog.app.ui.components.PaymentListCard
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.ThinDivider
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun PaymentsScreen(
    vm: WorkLogViewModel,
    initialJobId: Long?,
    initialFrom: Long?,
    initialTo: Long?,
    onOpenJob: (Long) -> Unit,
) {
    val payments by vm.payments.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val invoices by vm.invoices.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    var jobFilter by rememberSaveable { mutableStateOf(initialJobId) }
    val fromFilter = initialFrom
    val toFilter = initialTo
    var showDialog by remember { mutableStateOf(false) }
    var editingPayment by remember { mutableStateOf<PaymentEntity?>(null) }

    val jobsById = remember(jobs) { jobs.associateBy { it.job.id } }
    val invoicesById = remember(invoices) { invoices.associateBy { it.invoice.id } }
    val visible = remember(payments, jobFilter, fromFilter, toFilter) {
        payments.filter { payment ->
            val jobOk = jobFilter == null || payment.jobId == jobFilter
            val dateOk = if (fromFilter != null && toFilter != null) {
                payment.date in minOf(fromFilter, toFilter)..maxOf(fromFilter, toFilter)
            } else {
                true
            }
            jobOk && dateOk
        }
    }
    val shownTotal = visible.sumOf { it.amountMinor }
    val outstanding = if (jobFilter != null) {
        jobsById[jobFilter]?.paymentSummary?.outstandingMinor ?: 0L
    } else {
        jobs.filter { it.job.status == JobStatus.COMPLETED.name }.sumOf { it.paymentSummary.outstandingMinor }
    }
    val filteredJob = jobFilter?.let { jobsById[it] }
    val hasFilter = jobFilter != null || (fromFilter != null && toFilter != null)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { AppTopBar(title = stringResource(R.string.payments_title)) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    editingPayment = null
                    showDialog = true
                },
                containerColor = extra.accent,
                contentColor = extra.onAccent,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.payments_add), fontWeight = FontWeight.SemiBold) },
            )
        },
    ) { padding ->
        androidx.compose.foundation.lazy.LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                SectionCard {
                    Text(stringResource(R.string.payments_summary_title), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    KeyValueRow(stringResource(R.string.payments_shown_total), formatMoney(shownTotal, settings.currency, locale), bold = true)
                    KeyValueRow(
                        label = if (jobFilter != null) stringResource(R.string.payments_job_outstanding) else stringResource(R.string.payments_total_outstanding),
                        value = formatMoney(outstanding, settings.currency, locale),
                        valueColor = if (outstanding > 0) extra.onWarningContainer else MaterialTheme.colorScheme.onSurface,
                        bold = outstanding > 0,
                    )
                }
            }
            if (hasFilter) {
                item {
                    SectionCard(containerColor = extra.accentSoft, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                if (filteredJob != null) {
                                    Text(
                                        text = stringResource(R.string.payments_filtered_by_job, filteredJob.job.description),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                                if (fromFilter != null && toFilter != null) {
                                    Text(
                                        text = stringResource(
                                            R.string.jobs_filtered_by_dates,
                                            formatDate(minOf(fromFilter, toFilter), dateFormat, locale),
                                            formatDate(maxOf(fromFilter, toFilter), dateFormat, locale),
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extra.secondaryText,
                                    )
                                }
                            }
                            if (jobFilter != null && fromFilter == null) {
                                TextButton(onClick = { jobFilter = null }) { Text(stringResource(R.string.jobs_clear_filters)) }
                            }
                        }
                    }
                }
            }
            if (visible.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Default.ShoppingCart,
                        title = stringResource(R.string.payments_empty_title),
                        message = if (payments.isEmpty()) stringResource(R.string.payments_empty_message) else stringResource(R.string.payments_no_matches_message),
                        actionLabel = if (payments.isEmpty()) stringResource(R.string.payments_add) else null,
                        onAction = if (payments.isEmpty()) {
                            {
                                editingPayment = null
                                showDialog = true
                            }
                        } else {
                            null
                        },
                    )
                }
            } else {
                items(visible, key = { "payment:${it.id}" }) { payment ->
                    val job = jobsById[payment.jobId]
                    val invoice = payment.invoiceId?.let { invoicesById[it]?.invoice?.invoiceNumber }
                    PaymentListCard(
                        payment = payment,
                        job = job,
                        dateFormat = dateFormat,
                        locale = locale,
                        invoiceLabel = invoice,
                        onClick = {
                            editingPayment = payment
                            showDialog = true
                        },
                    )
                }
            }
        }
    }

    if (showDialog) {
        PaymentEditorDialog(
            vm = vm,
            presetJobId = jobFilter,
            existing = editingPayment,
            allowJobChange = true,
            onDismiss = {
                showDialog = false
                editingPayment = null
            },
        )
    }
}

@Composable
fun PaymentEditorDialog(
    vm: WorkLogViewModel,
    presetJobId: Long?,
    existing: PaymentEntity?,
    allowJobChange: Boolean,
    onDismiss: () -> Unit,
) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val invoices by vm.invoices.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    val completedJobs = remember(jobs) {
        jobs.filter { it.job.status == JobStatus.COMPLETED.name }
            .sortedWith(compareByDescending<com.worklog.app.domain.model.JobItem> { it.job.jobDate }.thenByDescending { it.job.id })
    }
    val initialJobId = existing?.jobId ?: presetJobId ?: completedJobs.singleOrNull()?.job?.id
    val initialInvoices = invoices.filter { it.coversJob(initialJobId ?: -1L) }
    // Most payments settle the job, so start with the amount that is left to pay.
    fun leftToPay(jobId: Long?): Long? =
        jobs.firstOrNull { it.job.id == jobId }?.paymentSummary?.outstandingMinor?.takeIf { it > 0 }
    val initialInvoiceId = existing?.invoiceId ?: initialInvoices.singleOrNull()?.invoice?.id

    var selectedJobId by rememberSaveable { mutableStateOf(initialJobId) }
    var date by rememberSaveable { mutableStateOf(existing?.date ?: todayEpochDay()) }
    var amountText by rememberSaveable { mutableStateOf((existing?.amountMinor ?: leftToPay(initialJobId))?.let { moneyToInput(it) } ?: "") }
    var methodName by rememberSaveable { mutableStateOf(existing?.method ?: settings.defaultPaymentMethod) }
    var reference by rememberSaveable { mutableStateOf(existing?.reference ?: "") }
    var notes by rememberSaveable { mutableStateOf(existing?.notes ?: "") }
    var invoiceId by rememberSaveable { mutableStateOf(initialInvoiceId) }
    var showMore by rememberSaveable { mutableStateOf(existing?.let { it.reference.isNotBlank() || it.notes.isNotBlank() } ?: false) }
    var saving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showDuplicateConfirm by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val selectedJob = jobs.firstOrNull { it.job.id == selectedJobId }
    val selectedJobInvoices = invoices.filter { it.coversJob(selectedJobId ?: -1L) }
    val currency = selectedJob?.job?.currency ?: existing?.currency ?: settings.currency
    val noClient = stringResource(R.string.common_no_client)
    val jobOptions = completedJobs.map { item ->
        item.job.id to "${item.client?.name ?: noClient} – ${item.job.description} (${formatDate(item.job.jobDate, dateFormat, locale)})"
    }
    val selectedJobText = selectedJob?.let { item ->
        "${item.client?.name ?: noClient} – ${item.job.description}"
    } ?: stringResource(R.string.payments_select_job)
    val invoiceOptions: List<Pair<Long?, String>> = listOf<Pair<Long?, String>>(
        null to stringResource(R.string.payments_invoice_none),
    ) + selectedJobInvoices.map { it.invoice.id to "${it.invoice.invoiceNumber} – ${stringResource(invoiceStatusRes(it.financials.displayStatus))}" }
    val selectedInvoiceText = invoiceOptions.firstOrNull { it.first == invoiceId }?.second ?: invoiceOptions.first().second

    fun submit(allowDuplicate: Boolean) {
        errorMessage = null
        val jobId = selectedJobId
        if (jobId == null || selectedJob == null) {
            errorMessage = context.getString(R.string.error_job_not_completed)
            return
        }
        val amountMinor = parseMoneyToMinor(amountText)
        if (amountMinor == null || amountMinor <= 0L) {
            errorMessage = context.getString(R.string.error_invalid_payment_amount)
            return
        }
        val method = PaymentMethod.entries.firstOrNull { it.name == methodName } ?: PaymentMethod.OTHER
        val input = PaymentInput(
            jobId = jobId,
            invoiceId = invoiceId,
            date = date,
            amountMinor = amountMinor,
            method = method,
            reference = reference,
            notes = notes,
        )
        saving = true
        scope.launch {
            vm.savePayment(input, existing?.id, allowDuplicate)
                .onSuccess {
                    onMain {
                        saving = false
                        onDismiss()
                    }
                }
                .onFailure { error ->
                    onMain {
                        saving = false
                        if (error.toAppError() == AppError.DUPLICATE_PAYMENT) {
                            showDuplicateConfirm = true
                        } else {
                            errorMessage = context.getString(appErrorRes(error.toAppError()))
                        }
                    }
                }
        }
    }

    Dialog(
        onDismissRequest = { if (!saving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            shape = RoundedCornerShape(20.dp),
            color = extra.card,
            tonalElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(if (existing == null) R.string.payments_add_title else R.string.payments_edit_title),
                    style = MaterialTheme.typography.titleLarge,
                )
                if (completedJobs.isEmpty() && existing == null) {
                    InfoBanner(text = stringResource(R.string.payments_no_completed_jobs), tone = BannerTone.WARNING)
                    SecondaryButton(text = stringResource(R.string.action_close), onClick = onDismiss, modifier = Modifier.fillMaxWidth())
                } else {
                    AppDropdown(
                        label = stringResource(R.string.payments_job),
                        selectedText = selectedJobText,
                        options = if (allowJobChange) jobOptions else emptyList(),
                        onSelected = { newJobId ->
                            val untouched = amountText.isBlank() || amountText == leftToPay(selectedJobId)?.let { moneyToInput(it) }
                            if (existing == null && untouched) amountText = leftToPay(newJobId)?.let { moneyToInput(it) } ?: ""
                            selectedJobId = newJobId
                            val invoicesForJob = invoices.filter { it.coversJob(newJobId ?: -1L) }
                            invoiceId = invoicesForJob.singleOrNull()?.invoice?.id
                        },
                        enabled = allowJobChange,
                    )
                    AppDateField(
                        label = stringResource(R.string.payments_date),
                        epochDay = date,
                        onDateSelected = { date = it },
                        dateFormat = dateFormat,
                    )
                    AppTextField(
                        label = stringResource(R.string.payments_amount_currency, currency),
                        value = amountText,
                        onValueChange = { amountText = it },
                        keyboardType = KeyboardType.Decimal,
                    )
                    AppDropdown(
                        label = stringResource(R.string.payments_method),
                        selectedText = stringResource(paymentMethodRes(methodName)),
                        options = PaymentMethod.entries.map { it to stringResource(paymentMethodRes(it)) },
                        onSelected = { methodName = it.name },
                    )
                    if (selectedJobInvoices.isNotEmpty()) {
                        AppDropdown(
                            label = stringResource(R.string.payments_invoice),
                            selectedText = selectedInvoiceText,
                            options = invoiceOptions,
                            onSelected = { invoiceId = it },
                        )
                    }
                    SecondaryButton(
                        text = stringResource(if (showMore) R.string.common_fewer_options else R.string.common_more_options),
                        onClick = { showMore = !showMore },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (showMore) {
                        AppTextField(
                            label = stringResource(R.string.payments_reference),
                            value = reference,
                            onValueChange = { reference = it },
                        )
                        AppTextField(
                            label = stringResource(R.string.common_notes),
                            value = notes,
                            onValueChange = { notes = it },
                            singleLine = false,
                            minLines = 2,
                            maxLines = 4,
                        )
                    }
                    if (selectedJob != null) {
                        ThinDivider()
                        KeyValueRow(
                            label = stringResource(R.string.payments_job_value),
                            value = formatMoney(selectedJob.job.totalMinor, selectedJob.job.currency, locale),
                        )
                        KeyValueRow(
                            label = stringResource(R.string.payments_already_received),
                            value = formatMoney(selectedJob.paymentSummary.paidMinor, selectedJob.job.currency, locale),
                        )
                        KeyValueRow(
                            label = stringResource(R.string.payments_outstanding),
                            value = formatMoney(selectedJob.paymentSummary.outstandingMinor, selectedJob.job.currency, locale),
                        )
                    }
                    if (errorMessage != null) {
                        InfoBanner(text = errorMessage!!, tone = BannerTone.ERROR)
                    }
                    PrimaryButton(
                        text = stringResource(if (existing == null) R.string.payments_save_new else R.string.payments_save_edit),
                        onClick = { submit(false) },
                        loading = saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (existing != null) {
                        DangerButton(
                            text = stringResource(R.string.payments_delete),
                            onClick = { showDeleteConfirm = true },
                            enabled = !saving,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    SecondaryButton(
                        text = stringResource(R.string.action_cancel),
                        onClick = onDismiss,
                        enabled = !saving,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    if (showDuplicateConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.payments_duplicate_title),
            text = stringResource(R.string.payments_duplicate_message),
            confirmLabel = stringResource(R.string.payments_record_anyway),
            onDismiss = { showDuplicateConfirm = false },
            onConfirm = {
                showDuplicateConfirm = false
                submit(true)
            },
        )
    }
    if (showDeleteConfirm && existing != null) {
        ConfirmDialog(
            title = stringResource(R.string.payments_delete_title),
            text = stringResource(R.string.payments_delete_message),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                saving = true
                scope.launch {
                    vm.deletePayment(existing.id)
                                        .onSuccess {
                        onMain {
                            saving = false
                            onDismiss()
                        }
                    }
                .onFailure { error ->
                    onMain {
                        saving = false
                        errorMessage = context.getString(appErrorRes(error.toAppError()))
                    }
                }
                }
            },
        )
    }
}
