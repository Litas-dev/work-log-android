package com.worklog.app.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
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
import com.worklog.app.data.database.BusinessSettingsEntity
import com.worklog.app.data.database.JobEntity
import com.worklog.app.data.database.PaymentEntity
import com.worklog.app.data.database.WorkerEntity
import com.worklog.app.data.repository.ClientInput
import com.worklog.app.data.repository.JobInput
import com.worklog.app.data.repository.JobWorkerInput
import com.worklog.app.domain.calculator.FinancialCalculator
import com.worklog.app.domain.calculator.PercentageError
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.InvoiceDisplayStatus
import com.worklog.app.domain.model.JobItem
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.WorkedWith
import com.worklog.app.domain.model.asInvoiceBaseStatus
import com.worklog.app.domain.model.asJobStatus
import com.worklog.app.domain.model.asWorkedWith
import com.worklog.app.domain.model.toAppError
import com.worklog.app.localisation.decimalToInput
import com.worklog.app.localisation.formatDate
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.formatNumber
import com.worklog.app.localisation.formatPercent
import com.worklog.app.localisation.moneyToInput
import com.worklog.app.localisation.parseHours
import com.worklog.app.localisation.parseMoneyToMinor
import com.worklog.app.localisation.parsePercentage
import com.worklog.app.localisation.todayEpochDay
import com.worklog.app.ui.components.AppDateField
import com.worklog.app.ui.components.AppDropdown
import com.worklog.app.ui.components.AppTextField
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.BannerTone
import com.worklog.app.ui.components.ChoiceChip
import com.worklog.app.ui.components.ConfirmDialog
import com.worklog.app.ui.components.DangerButton
import com.worklog.app.ui.components.EmptyState
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.InvoiceStatusBadge
import com.worklog.app.ui.components.JobStatusBadge
import com.worklog.app.ui.components.JobSummaryCard
import com.worklog.app.ui.components.KeyValueRow
import com.worklog.app.ui.components.PaymentListCard
import com.worklog.app.ui.components.PaymentStatusBadge
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.SectionHeading
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.ThinDivider
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.util.Locale

private fun Throwable.errorText(context: Context): String = context.getString(appErrorRes(this.toAppError()))

@Composable
fun JobsScreen(
    vm: WorkLogViewModel,
    initialStatus: String?,
    initialClientId: Long?,
    initialFrom: Long?,
    initialTo: Long?,
    onOpenJob: (Long) -> Unit,
    onNewJob: () -> Unit,
) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val clients by vm.clients.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)

    var search by rememberSaveable { mutableStateOf("") }
    var statusFilter by rememberSaveable { mutableStateOf(initialStatus ?: "all") }
    var clientFilter by rememberSaveable { mutableStateOf(if ((initialClientId ?: -1L) > 0L) initialClientId else null) }
    var fromFilter by rememberSaveable { mutableStateOf(initialFrom) }
    var toFilter by rememberSaveable { mutableStateOf(initialTo) }

    val filtered = remember(jobs, search, statusFilter, clientFilter, fromFilter, toFilter) {
        val query = search.trim().lowercase(locale)
        jobs.filter { item ->
            val job = item.job
            val statusOk = statusFilter == "all" || job.status == statusFilter
            val clientOk = clientFilter == null || job.clientId == clientFilter
            val dateOk = if (fromFilter != null && toFilter != null) {
                job.jobDate in minOf(fromFilter!!, toFilter!!)..maxOf(fromFilter!!, toFilter!!)
            } else {
                true
            }
            val searchOk = query.isEmpty() ||
                job.description.lowercase(locale).contains(query) ||
                job.address.lowercase(locale).contains(query) ||
                job.notes.lowercase(locale).contains(query) ||
                (item.client?.name ?: "").lowercase(locale).contains(query)
            statusOk && clientOk && dateOk && searchOk
        }
    }
    val filterActive = statusFilter != "all" || clientFilter != null || (fromFilter != null && toFilter != null) || search.isNotBlank()
    val clientName = clientFilter?.let { id -> clients.firstOrNull { it.id == id }?.name }
    fun clearFilters() {
        search = ""
        statusFilter = "all"
        clientFilter = null
        fromFilter = null
        toFilter = null
    }

    val statusOptions = buildList {
        add("all" to stringResource(R.string.common_all))
        JobStatus.entries.forEach { add(it.name to stringResource(jobStatusRes(it))) }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { AppTopBar(title = stringResource(R.string.jobs_title)) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNewJob,
                containerColor = extra.accent,
                contentColor = extra.onAccent,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.jobs_new), fontWeight = FontWeight.SemiBold) },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                AppTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = stringResource(R.string.jobs_search),
                    placeholder = stringResource(R.string.jobs_search_hint),
                )
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(statusOptions) { (value, label) ->
                        ChoiceChip(
                            label = label,
                            selected = statusFilter == value,
                            onClick = { statusFilter = value },
                        )
                    }
                }
            }
            if (clientFilter != null || (fromFilter != null && toFilter != null)) {
                item {
                    SectionCard(containerColor = extra.accentSoft, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                if (clientName != null) {
                                    Text(
                                        text = stringResource(R.string.jobs_filtered_by_client, clientName),
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                                if (fromFilter != null && toFilter != null) {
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
                            TextButton(onClick = { clientFilter = null; fromFilter = null; toFilter = null }) {
                                Text(stringResource(R.string.jobs_clear_filters))
                            }
                        }
                    }
                }
            }

            if (jobs.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Default.List,
                        title = stringResource(R.string.jobs_empty_title),
                        message = stringResource(R.string.jobs_empty_message),
                        actionLabel = stringResource(R.string.jobs_new),
                        onAction = onNewJob,
                    )
                }
            } else if (filtered.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Default.List,
                        title = stringResource(R.string.jobs_no_matches_title),
                        message = stringResource(R.string.jobs_no_matches_message),
                        actionLabel = stringResource(R.string.jobs_clear_filters),
                        onAction = { clearFilters() },
                    )
                }
            } else {
                items(filtered, key = { "job:${it.job.id}" }) { item ->
                    JobSummaryCard(
                        item = item,
                        dateFormat = dateFormat,
                        locale = locale,
                        onClick = { onOpenJob(item.job.id) },
                    )
                }
            }
        }
    }
}

@Composable
fun JobDetailScreen(
    vm: WorkLogViewModel,
    jobId: Long,
    onBack: () -> Unit,
    onEditJob: (Long) -> Unit,
    onDuplicateCreated: (Long) -> Unit,
    onOpenInvoice: (Long) -> Unit,
    onOpenInvoiceBuilder: (Long) -> Unit,
) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val invoices by vm.invoices.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val item = jobs.firstOrNull { it.job.id == jobId }
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showPaymentDialog by remember { mutableStateOf(false) }
    var editingPayment by remember { mutableStateOf<PaymentEntity?>(null) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = {
            AppTopBar(
                title = stringResource(R.string.job_detail_title),
                onBack = onBack,
                actions = {
                    if (item != null) {
                        IconButton(onClick = { onEditJob(item.job.id) }) {
                            Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.action_edit))
                        }
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.action_delete))
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (item == null) {
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    icon = Icons.Default.List,
                    title = stringResource(R.string.job_not_found_title),
                    message = stringResource(R.string.job_not_found_message),
                    actionLabel = stringResource(R.string.action_back),
                    onAction = onBack,
                )
            }
        } else {
            val job = item.job
            val jobInvoices = invoices.filter { it.invoice.jobId == job.id }
            val status = job.status.asJobStatus()
            val invoiceLabelFor: (PaymentEntity) -> String? = { payment ->
                payment.invoiceId?.let { invId -> jobInvoices.firstOrNull { it.invoice.id == invId }?.invoice?.invoiceNumber }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    SectionCard {
                        Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(job.description, style = MaterialTheme.typography.titleLarge)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = item.client?.name ?: stringResource(R.string.common_no_client),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = extra.secondaryText,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = formatDate(job.jobDate, dateFormat, locale),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = extra.secondaryText,
                                )
                                if (job.address.isNotBlank()) {
                                    Text(job.address, style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            JobStatusBadge(status)
                        }
                        Spacer(Modifier.height(12.dp))
                        AppDropdown(
                            label = stringResource(R.string.jobs_status_label),
                            selectedText = stringResource(jobStatusRes(status)),
                            options = JobStatus.entries.map { it to stringResource(jobStatusRes(it)) },
                            onSelected = { newStatus ->
                                if (newStatus != status) {
                                    scope.launch {
                                        vm.updateJobStatus(job.id, newStatus).onFailure { error ->
                                            snackbar.showSnackbar(error.errorText(context))
                                        }
                                    }
                                }
                            },
                        )
                    }
                }

                if (jobInvoices.isNotEmpty()) {
                    item {
                        InfoBanner(text = stringResource(R.string.job_snapshot_warning))
                    }
                }

                item {
                    SectionCard {
                        Text(stringResource(R.string.job_value_title), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        KeyValueRow(
                            label = stringResource(R.string.jobs_hours),
                            value = formatNumber(job.hours, locale, 4),
                        )
                        KeyValueRow(
                            label = stringResource(R.string.jobs_hourly_rate),
                            value = formatMoney(job.hourlyRateMinor, job.currency, locale),
                        )
                        KeyValueRow(
                            label = stringResource(R.string.jobs_additional_expenses),
                            value = formatMoney(job.additionalExpensesMinor, job.currency, locale),
                        )
                        ThinDivider()
                        KeyValueRow(
                            label = stringResource(R.string.common_total),
                            value = formatMoney(job.totalMinor, job.currency, locale),
                            bold = true,
                            valueColor = MaterialTheme.colorScheme.primary,
                        )
                        KeyValueRow(
                            label = stringResource(R.string.jobs_split_base),
                            value = formatMoney(job.splitBaseMinor, job.currency, locale),
                        )
                        KeyValueRow(
                            label = stringResource(R.string.jobs_include_expenses_in_split),
                            value = stringResource(if (job.includeExpensesInSplit) R.string.common_yes else R.string.common_no),
                        )
                    }
                }

                item {
                    SectionCard {
                        Text(stringResource(R.string.job_workers_title), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        item.workers.forEachIndexed { index, worker ->
                            if (index > 0) ThinDivider()
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f)) {
                                    Text(worker.workerName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                    Text(
                                        text = stringResource(R.string.jobs_worker_share, formatPercent(worker.percentage, locale)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extra.secondaryText,
                                    )
                                }
                                Text(
                                    text = formatMoney(worker.earningsMinor, job.currency, locale),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        if (item.workers.isEmpty()) {
                            Text(
                                text = stringResource(R.string.jobs_no_workers_recorded),
                                style = MaterialTheme.typography.bodyMedium,
                                color = extra.secondaryText,
                            )
                        }
                    }
                }

                if (status == JobStatus.COMPLETED) {
                    item {
                        SectionCard {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = stringResource(R.string.job_payments_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                PaymentStatusBadge(item.paymentSummary.status)
                            }
                            Spacer(Modifier.height(8.dp))
                            KeyValueRow(
                                label = stringResource(R.string.payments_received),
                                value = formatMoney(item.paymentSummary.paidMinor, job.currency, locale),
                            )
                            KeyValueRow(
                                label = stringResource(R.string.payments_outstanding),
                                value = formatMoney(item.paymentSummary.outstandingMinor, job.currency, locale),
                                bold = item.paymentSummary.outstandingMinor > 0,
                                valueColor = if (item.paymentSummary.outstandingMinor > 0) extra.onWarningContainer else MaterialTheme.colorScheme.onSurface,
                            )
                            if (item.paymentSummary.creditMinor > 0) {
                                KeyValueRow(
                                    label = stringResource(R.string.payments_credit),
                                    value = formatMoney(item.paymentSummary.creditMinor, job.currency, locale),
                                    valueColor = extra.success,
                                    bold = true,
                                )
                            }
                        }
                    }
                } else {
                    item {
                        InfoBanner(
                            text = stringResource(R.string.job_not_completed_hint),
                            tone = BannerTone.WARNING,
                            actionLabel = if (status != JobStatus.CANCELLED) stringResource(R.string.job_mark_completed) else null,
                            onAction = if (status != JobStatus.CANCELLED) {
                                {
                                    scope.launch {
                                        vm.updateJobStatus(job.id, JobStatus.COMPLETED).onFailure { error ->
                                            snackbar.showSnackbar(error.errorText(context))
                                        }
                                    }
                                }
                            } else {
                                null
                            },
                        )
                    }
                }

                item {
                    SectionHeading(
                        text = stringResource(R.string.payments_title),
                        actionLabel = if (status == JobStatus.COMPLETED) stringResource(R.string.payments_add) else null,
                        onAction = if (status == JobStatus.COMPLETED) {
                            {
                                editingPayment = null
                                showPaymentDialog = true
                            }
                        } else {
                            null
                        },
                    )
                }
                if (item.payments.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.job_no_payments),
                            style = MaterialTheme.typography.bodyMedium,
                            color = extra.secondaryText,
                        )
                    }
                } else {
                    items(item.payments, key = { "payment:${it.id}" }) { payment ->
                        PaymentListCard(
                            payment = payment,
                            job = item,
                            dateFormat = dateFormat,
                            locale = locale,
                            invoiceLabel = invoiceLabelFor(payment),
                            onClick = {
                                editingPayment = payment
                                showPaymentDialog = true
                            },
                        )
                    }
                }

                item {
                    SectionHeading(text = stringResource(R.string.invoices_title))
                }
                if (jobInvoices.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.job_no_invoices),
                            style = MaterialTheme.typography.bodyMedium,
                            color = extra.secondaryText,
                        )
                    }
                } else {
                    items(jobInvoices, key = { "jobInvoice:${it.invoice.id}" }) { invoiceItem ->
                        SectionCard(onClick = { onOpenInvoice(invoiceItem.invoice.id) }) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        invoiceItem.invoice.invoiceNumber,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.invoice_due_short,
                                            formatDate(invoiceItem.invoice.dueDate, dateFormat, locale),
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extra.secondaryText,
                                    )
                                }
                                InvoiceStatusBadge(invoiceItem.financials.displayStatus)
                            }
                            Spacer(Modifier.height(8.dp))
                            KeyValueRow(
                                label = stringResource(R.string.invoice_total),
                                value = formatMoney(invoiceItem.invoice.totalMinor, invoiceItem.invoice.currency, locale),
                            )
                            KeyValueRow(
                                label = stringResource(R.string.invoice_balance_due),
                                value = formatMoney(invoiceItem.financials.balanceMinor, invoiceItem.invoice.currency, locale),
                                bold = true,
                            )
                        }
                    }
                }
                item {
                    if (status == JobStatus.COMPLETED && item.unbilledMinor > 0) {
                        PrimaryButton(
                            text = stringResource(R.string.invoice_create),
                            onClick = { onOpenInvoiceBuilder(job.id) },
                        )
                    } else if (status == JobStatus.COMPLETED && item.unbilledMinor <= 0) {
                        InfoBanner(text = stringResource(R.string.invoice_job_fully_invoiced), tone = BannerTone.SUCCESS)
                    }
                }

                if (job.notes.isNotBlank()) {
                    item {
                        SectionCard {
                            Text(stringResource(R.string.common_notes), style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            Text(job.notes, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }

                item {
                    SecondaryButton(
                        text = stringResource(R.string.jobs_duplicate),
                        onClick = {
                            scope.launch {
                                vm.duplicateJob(job.id)
                                    .onSuccess { newId -> onDuplicateCreated(newId) }
                                    .onFailure { error -> snackbar.showSnackbar(error.errorText(context)) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (showPaymentDialog) {
                PaymentEditorDialog(
                    vm = vm,
                    presetJobId = job.id,
                    existing = editingPayment,
                    allowJobChange = false,
                    onDismiss = {
                        showPaymentDialog = false
                        editingPayment = null
                    },
                )
            }
        }
    }

    if (showDeleteConfirm && item != null) {
        ConfirmDialog(
            title = stringResource(R.string.jobs_delete_title),
            text = stringResource(R.string.jobs_delete_message, item.job.description),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                scope.launch {
                    vm.deleteJob(item.job.id)
                        .onSuccess { onBack() }
                        .onFailure { error -> snackbar.showSnackbar(error.errorText(context)) }
                }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Job form
// ---------------------------------------------------------------------------

data class WorkerRow(val workerId: Long?, val percentageText: String)

private val WorkerRowsSaver = listSaver<List<WorkerRow>, String>(
    save = { rows -> rows.map { "${it.workerId ?: -1L}|${it.percentageText}" } },
    restore = { saved ->
        saved.map { encoded ->
            val split = encoded.split("|", limit = 2)
            val id = split.getOrNull(0)?.toLongOrNull()?.takeIf { it > 0L }
            WorkerRow(workerId = id, percentageText = split.getOrElse(1) { "" })
        }
    },
)

@Composable
fun JobFormScreen(
    vm: WorkLogViewModel,
    jobId: Long?,
    presetClientId: Long?,
    onBack: () -> Unit,
    onSaved: (Long) -> Unit,
    onAddClient: () -> Unit,
) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val existing = if (jobId != null) jobs.firstOrNull { it.job.id == jobId } else null
    if (jobId != null && existing == null) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = extra.background,
            topBar = { AppTopBar(title = stringResource(R.string.jobs_edit_title), onBack = onBack) },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    icon = Icons.Default.List,
                    title = stringResource(R.string.job_not_found_title),
                    message = stringResource(R.string.job_not_found_message),
                    actionLabel = stringResource(R.string.action_back),
                    onAction = onBack,
                )
            }
        }
    } else {
        JobFormContent(vm, existing, presetClientId, onBack, onSaved, onAddClient)
    }
}

@Composable
private fun JobFormContent(
    vm: WorkLogViewModel,
    existing: JobItem?,
    presetClientId: Long?,
    onBack: () -> Unit,
    onSaved: (Long) -> Unit,
    onAddClient: () -> Unit,
) {
    val clients by vm.clients.collectAsStateWithLifecycle()
    val workers by vm.workers.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    val currency = existing?.job?.currency ?: settings.currency

    val initialClientId = existing?.job?.clientId ?: presetClientId?.takeIf { preset -> clients.any { it.id == preset } }
    val presetClient = clients.firstOrNull { it.id == initialClientId }
    val initialRateText = when {
        existing != null -> moneyToInput(existing.job.hourlyRateMinor)
        presetClient?.defaultHourlyRateMinor != null -> moneyToInput(presetClient.defaultHourlyRateMinor)
        settings.defaultHourlyRateMinor > 0L -> moneyToInput(settings.defaultHourlyRateMinor)
        else -> ""
    }
    val owner = workers.firstOrNull { it.isOwner }
    val initialRows: List<WorkerRow> = when {
        existing != null -> existing.workers.map { WorkerRow(it.workerId, decimalToInput(it.percentage)) }
        owner != null -> listOf(WorkerRow(owner.id, "100"))
        else -> emptyList()
    }

    var jobDate by rememberSaveable { mutableStateOf(existing?.job?.jobDate ?: todayEpochDay()) }
    var clientId by rememberSaveable { mutableStateOf(initialClientId) }
    var address by rememberSaveable { mutableStateOf(existing?.job?.address ?: "") }
    var description by rememberSaveable { mutableStateOf(existing?.job?.description ?: "") }
    var status by rememberSaveable { mutableStateOf(existing?.job?.status ?: JobStatus.COMPLETED.name) }
    var showNewClientDialog by remember { mutableStateOf(false) }
    var newClientName by remember { mutableStateOf("") }
    var savingClient by remember { mutableStateOf(false) }
    var hoursText by rememberSaveable { mutableStateOf(existing?.job?.hours?.let { decimalToInput(it) } ?: "") }
    var rateText by rememberSaveable { mutableStateOf(initialRateText) }
    var expensesText by rememberSaveable { mutableStateOf(existing?.job?.additionalExpensesMinor?.let { if (it > 0) moneyToInput(it) else "" } ?: "") }
    var notes by rememberSaveable { mutableStateOf(existing?.job?.notes ?: "") }
    var includeExpenses by rememberSaveable { mutableStateOf(existing?.job?.includeExpensesInSplit ?: settings.includeExpensesInSplit) }
    var rows by rememberSaveable(stateSaver = WorkerRowsSaver) { mutableStateOf(initialRows) }
    var rowsSeeded by rememberSaveable { mutableStateOf(initialRows.isNotEmpty() || existing != null) }
    var saving by remember { mutableStateOf(false) }
    val hasColleagues = workers.any { !it.isOwner }
    val showSplitSection = hasColleagues || rows.size > 1

    LaunchedEffect(workers) {
        if (!rowsSeeded && workers.isNotEmpty()) {
            val ownerWorker = workers.firstOrNull { it.isOwner }
            rows = ownerWorker?.let { listOf(WorkerRow(it.id, "100")) } ?: emptyList()
            rowsSeeded = true
        }
    }

    val selectedClient = clients.firstOrNull { it.id == clientId }
    val ownerFallback = stringResource(R.string.worker_me)
    val archivedSuffix = stringResource(R.string.worker_archived_suffix)
    val ownerName = settings.ownerName.ifBlank { ownerFallback }
    fun workerLabel(worker: WorkerEntity): String {
        val base = if (worker.isOwner) ownerName else worker.name
        return if (worker.archived) "$base $archivedSuffix" else base
    }

    val clientOptions = clients
        .filter { !it.archived || it.id == clientId }
        .map { client ->
            val label = if (client.archived) "${client.name} $archivedSuffix" else client.name
            client.id to label
        }
    val selectedClientText = selectedClient?.let { client ->
        if (client.archived) "${client.name} $archivedSuffix" else client.name
    } ?: stringResource(R.string.jobs_select_client)

    // Live financial preview (pure calculator, never stored until Save).
    val hoursValue: BigDecimal? = parseHours(hoursText)
    val rateMinor: Long? = if (rateText.isBlank()) 0L else parseMoneyToMinor(rateText)
    val expensesMinor: Long? = if (expensesText.isBlank()) 0L else parseMoneyToMinor(expensesText)
    val totalPreview: Long? = if (hoursValue != null && rateMinor != null && expensesMinor != null) {
        runCatching { FinancialCalculator.calculateJobTotalMinor(hoursValue, rateMinor, expensesMinor) }.getOrNull()
    } else {
        null
    }
    val splitBasePreview: Long? = if (totalPreview != null && expensesMinor != null) {
        FinancialCalculator.splitBaseMinor(totalPreview, expensesMinor, includeExpenses)
    } else {
        null
    }
    val percentages: List<BigDecimal?> = rows.map { parsePercentage(it.percentageText) }
    val percentageError: PercentageError = if (percentages.any { it == null }) {
        if (percentages.all { it == null }) PercentageError.EMPTY else PercentageError.NEGATIVE
    } else {
        FinancialCalculator.validatePercentages(percentages.filterNotNull())
    }
    val validPercentages: List<BigDecimal>? = if (percentageError == PercentageError.NONE) percentages.filterNotNull() else null
    val previewShares: List<Long>? = if (validPercentages != null && splitBasePreview != null) {
        FinancialCalculator.allocateEarnings(splitBasePreview, validPercentages)
    } else {
        null
    }
    val percentageSum: BigDecimal = percentages.filterNotNull().fold(BigDecimal.ZERO, BigDecimal::add)

    fun addWorkerRow() {
        val used = rows.mapNotNull { it.workerId }.toSet()
        val candidate = workers.filter { !it.isOwner }.firstOrNull { it.id !in used }
        if (candidate == null) {
            scope.launch { snackbar.showSnackbar(context.getString(R.string.jobs_no_more_workers)) }
            return
        }
        val newPct = candidate.defaultPercentage?.let { decimalToInput(it) } ?: "0"
        val updated = rows.toMutableList()
        if (updated.size == 1) {
            val firstPct = parsePercentage(updated[0].percentageText)
            if (firstPct != null && firstPct.compareTo(BigDecimal("100")) == 0) {
                updated[0] = updated[0].copy(percentageText = "50")
                updated += WorkerRow(candidate.id, "50")
                rows = updated
                return
            }
        }
        updated += WorkerRow(candidate.id, newPct)
        rows = updated
    }

    fun validateAndSave() {
        val error: AppError? = when {
            clientId == null || selectedClient == null -> AppError.CLIENT_REQUIRED
            description.isBlank() -> AppError.DESCRIPTION_REQUIRED
            hoursValue == null -> AppError.INVALID_HOURS
            rateMinor == null || rateMinor < 0 -> AppError.INVALID_RATE
            expensesMinor == null || expensesMinor < 0 -> AppError.INVALID_EXPENSES
            totalPreview == null || totalPreview <= 0L -> AppError.JOB_TOTAL_ZERO
            rows.isEmpty() -> AppError.NO_WORKERS
            rows.any { it.workerId == null } -> AppError.WORKER_NOT_SELECTED
            rows.mapNotNull { it.workerId }.distinct().size != rows.size -> AppError.DUPLICATE_WORKER
            percentages.any { it == null } -> AppError.INVALID_PERCENTAGE
            percentageError == PercentageError.NOT_100 -> AppError.PERCENTAGES_NOT_100
            percentageError != PercentageError.NONE -> AppError.INVALID_PERCENTAGE
            else -> null
        }
        if (error != null) {
            scope.launch { snackbar.showSnackbar(context.getString(appErrorRes(error))) }
            return
        }
        val input = JobInput(
            jobDate = jobDate,
            clientId = clientId,
            address = address,
            description = description,
            workedWith = if (rows.size > 1) WorkedWith.WITH_COLLEAGUE else WorkedWith.ALONE,
            hours = hoursValue!!,
            hourlyRateMinor = rateMinor!!,
            additionalExpensesMinor = expensesMinor!!,
            notes = notes,
            status = JobStatus.valueOf(status),
            includeExpensesInSplit = includeExpenses,
            workers = rows.map { JobWorkerInput(workerId = it.workerId!!, percentage = parsePercentage(it.percentageText)!!) },
        )
        saving = true
        scope.launch {
            vm.saveJob(input, existing?.job?.id)
                .onSuccess { id ->
                    onMain {
                        saving = false
                        onSaved(id)
                    }
                }
                .onFailure { failure ->
                    onMain { saving = false }
                    snackbar.showSnackbar(failure.errorText(context))
                }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = {
            AppTopBar(
                title = stringResource(if (existing == null) R.string.jobs_new_title else R.string.jobs_edit_title),
                onBack = onBack,
            )
        },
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
            if (existing != null && existing.invoiceCount > 0) {
                InfoBanner(text = stringResource(R.string.job_snapshot_warning))
            }

            SectionCard {
                Text(stringResource(R.string.job_section_info), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                AppDateField(
                    label = stringResource(R.string.jobs_date),
                    epochDay = jobDate,
                    onDateSelected = { jobDate = it },
                    dateFormat = dateFormat,
                )
                Spacer(Modifier.height(10.dp))
                if (clients.none { !it.archived }) {
                    InfoBanner(
                        text = stringResource(R.string.jobs_no_clients_hint),
                        actionLabel = stringResource(R.string.clients_add),
                        onAction = onAddClient,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                AppDropdown(
                    label = stringResource(R.string.jobs_client),
                    selectedText = selectedClientText,
                    options = clientOptions,
                    onSelected = { newClientId ->
                        clientId = newClientId
                        val newClient = clients.firstOrNull { it.id == newClientId }
                        if (newClient != null) {
                            if (rateText.isBlank() && newClient.defaultHourlyRateMinor != null) {
                                rateText = moneyToInput(newClient.defaultHourlyRateMinor)
                            }
                            if (address.isBlank() && newClient.billingAddress.isNotBlank()) {
                                address = newClient.billingAddress
                            }
                        }
                    },
                )
                if (selectedClient != null) {
                    val details = listOf(selectedClient.companyName, selectedClient.contactPerson, selectedClient.email, selectedClient.phone)
                        .filter { it.isNotBlank() }
                    if (details.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = details.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = extra.secondaryText,
                        )
                    }
                }
                TextButton(onClick = { newClientName = ""; showNewClientDialog = true }) {
                    Text(stringResource(R.string.clients_add))
                }
                Spacer(Modifier.height(2.dp))
                AppTextField(label = stringResource(R.string.jobs_address), value = address, onValueChange = { address = it })
                Spacer(Modifier.height(10.dp))
                AppTextField(
                    label = stringResource(R.string.jobs_description),
                    value = description,
                    onValueChange = { description = it },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
                Spacer(Modifier.height(10.dp))
                AppDropdown(
                    label = stringResource(R.string.jobs_status_label),
                    selectedText = stringResource(jobStatusRes(status)),
                    options = JobStatus.entries.map { it to stringResource(jobStatusRes(it)) },
                    onSelected = { status = it.name },
                )
            }

            SectionCard {
                Text(stringResource(R.string.job_section_financials), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    AppTextField(
                        value = hoursText,
                        onValueChange = { hoursText = it },
                        label = stringResource(R.string.jobs_hours),
                        keyboardType = KeyboardType.Decimal,
                        modifier = Modifier.weight(1f),
                    )
                    AppTextField(
                        value = rateText,
                        onValueChange = { rateText = it },
                        label = stringResource(R.string.jobs_hourly_rate_currency, currency),
                        keyboardType = KeyboardType.Decimal,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(10.dp))
                AppTextField(
                    value = expensesText,
                    onValueChange = { expensesText = it },
                    label = stringResource(R.string.jobs_additional_expenses_currency, currency),
                    keyboardType = KeyboardType.Decimal,
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(extra.accentSoft, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.jobs_total_preview),
                            style = MaterialTheme.typography.bodySmall,
                            color = extra.secondaryText,
                        )
                        Text(
                            text = totalPreview?.let { formatMoney(it, currency, locale) } ?: stringResource(R.string.jobs_total_preview_invalid),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        if (totalPreview != null) {
                            Text(
                                text = stringResource(
                                    R.string.jobs_formula_preview,
                                    formatNumber(hoursValue?.toDouble() ?: 0.0, locale, 4),
                                    formatMoney(rateMinor ?: 0L, currency, locale),
                                    formatMoney(expensesMinor ?: 0L, currency, locale),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.secondaryText,
                            )
                        }
                    }
                }
            }

            if (showSplitSection) {
            SectionCard {
                Text(stringResource(R.string.job_section_split), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                if (rows.size > 1) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(R.string.jobs_include_expenses_in_split),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = includeExpenses, onCheckedChange = { includeExpenses = it })
                    }
                    Spacer(Modifier.height(6.dp))
                }

                rows.forEachIndexed { index, row ->
                    key(index) {
                        val selectedWorker = workers.firstOrNull { it.id == row.workerId }
                        val usedElsewhere = rows.mapIndexedNotNull { otherIndex, other -> if (otherIndex != index) other.workerId else null }.toSet()
                        val rowOptions = workers
                            .filter { it.id !in usedElsewhere && (!it.archived || it.id == row.workerId) }
                            .map { it.id to workerLabel(it) }
                        val parsedPct = parsePercentage(row.percentageText)
                        val shareMinor = previewShares?.getOrNull(index)
                            ?: if (parsedPct != null && splitBasePreview != null) FinancialCalculator.singleShareMinor(splitBasePreview, parsedPct) else null
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp)
                                .border(1.dp, extra.cardBorder, RoundedCornerShape(12.dp))
                                .padding(10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                AppDropdown(
                                    label = stringResource(R.string.jobs_worker),
                                    selectedText = selectedWorker?.let { workerLabel(it) } ?: stringResource(R.string.jobs_select_worker),
                                    options = rowOptions,
                                    onSelected = { workerId ->
                                        val chosen = workers.firstOrNull { it.id == workerId }
                                        val updated = rows.toMutableList()
                                        var pctText = updated[index].percentageText
                                        val currentPct = parsePercentage(pctText)
                                        if (rows.size == 1) {
                                            pctText = "100"
                                        } else if (chosen?.defaultPercentage != null && (currentPct == null || currentPct.compareTo(BigDecimal.ZERO) == 0)) {
                                            pctText = decimalToInput(chosen.defaultPercentage)
                                        }
                                        updated[index] = updated[index].copy(workerId = workerId, percentageText = pctText)
                                        rows = updated
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = {
                                        rows = rows.filterIndexed { i, _ -> i != index }
                                    },
                                    enabled = rows.size > 1,
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = stringResource(R.string.action_remove),
                                        tint = if (rows.size > 1) MaterialTheme.colorScheme.onSurface else extra.secondaryText.copy(alpha = 0.4f),
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                                AppTextField(
                                    value = row.percentageText,
                                    onValueChange = { newText ->
                                        val updated = rows.toMutableList()
                                        updated[index] = updated[index].copy(percentageText = newText)
                                        rows = updated
                                    },
                                    label = stringResource(R.string.jobs_percentage_label),
                                    keyboardType = KeyboardType.Decimal,
                                    isError = parsedPct == null && row.percentageText.isNotBlank(),
                                    modifier = Modifier.weight(1f),
                                )
                                Column(modifier = Modifier.weight(1.3f)) {
                                    Text(
                                        text = stringResource(R.string.jobs_worker_earnings_label),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extra.secondaryText,
                                    )
                                    Text(
                                        text = shareMinor?.let { formatMoney(it, currency, locale) } ?: "—",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (previewShares == null && shareMinor != null) {
                                        Text(
                                            text = stringResource(R.string.jobs_earnings_estimate),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = extra.secondaryText,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))
                if (percentageError == PercentageError.NONE && validPercentages != null) {
                    InfoBanner(
                        text = stringResource(R.string.jobs_split_valid, formatNumber(percentageSum.toDouble(), locale, 4)),
                        tone = BannerTone.SUCCESS,
                    )
                } else {
                    InfoBanner(
                        text = if (percentageError == PercentageError.EMPTY) {
                            stringResource(R.string.jobs_split_no_workers)
                        } else {
                            stringResource(R.string.jobs_split_invalid, formatNumber(percentageSum.toDouble(), locale, 4))
                        },
                        tone = BannerTone.ERROR,
                    )
                }
                Spacer(Modifier.height(8.dp))
                SecondaryButton(
                    text = stringResource(R.string.jobs_add_worker),
                    onClick = { addWorkerRow() },
                    enabled = workers.any { !it.isOwner && it.id !in rows.mapNotNull { row -> row.workerId } },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            }

            SectionCard {
                AppTextField(
                    label = stringResource(R.string.common_notes),
                    value = notes,
                    onValueChange = { notes = it },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 5,
                )
            }

            PrimaryButton(
                text = stringResource(R.string.jobs_save),
                onClick = { validateAndSave() },
                loading = saving,
            )
            SecondaryButton(text = stringResource(R.string.action_cancel), onClick = onBack, enabled = !saving)
        }
    }

    if (showNewClientDialog) {
        AlertDialog(
            onDismissRequest = { if (!savingClient) showNewClientDialog = false },
            title = { Text(stringResource(R.string.clients_add_title)) },
            text = {
                AppTextField(
                    label = stringResource(R.string.clients_name) + " *",
                    value = newClientName,
                    onValueChange = { newClientName = it },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !savingClient && newClientName.isNotBlank(),
                    onClick = {
                        savingClient = true
                        scope.launch {
                            vm.saveClient(ClientInput(name = newClientName.trim()), null)
                                .onSuccess { id ->
                                    onMain {
                                        savingClient = false
                                        showNewClientDialog = false
                                        clientId = id
                                    }
                                }
                                .onFailure { error ->
                                    onMain { savingClient = false }
                                    snackbar.showSnackbar(error.errorText(context))
                                }
                        }
                    },
                ) { Text(stringResource(R.string.clients_save)) }
            },
            dismissButton = {
                TextButton(enabled = !savingClient, onClick = { showNewClientDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}
