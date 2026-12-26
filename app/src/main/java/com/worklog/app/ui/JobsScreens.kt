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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.data.database.PaymentEntity
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.DistanceUnit
import com.worklog.app.domain.model.RepeatRule
import com.worklog.app.domain.model.JobItem
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.asJobStatus
import com.worklog.app.domain.model.toAppError
import com.worklog.app.localisation.formatDate
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.formatNumber
import com.worklog.app.localisation.formatPercent
import com.worklog.app.localisation.todayEpochDay
import com.worklog.app.ui.components.AppDropdown
import com.worklog.app.ui.components.AppTextField
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.BannerTone
import com.worklog.app.ui.components.ChoiceChip
import com.worklog.app.ui.components.ConfirmDialog
import com.worklog.app.ui.components.EmptyState
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.InvoiceStatusBadge
import com.worklog.app.ui.components.JobStatusBadge
import com.worklog.app.ui.components.JobSummaryCard
import com.worklog.app.ui.components.KeyValueRow
import com.worklog.app.ui.components.PaymentListCard
import com.worklog.app.ui.components.PaymentStatusBadge
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.SectionHeading
import com.worklog.app.ui.components.ThinDivider
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch

internal fun Throwable.errorText(context: Context): String = context.getString(appErrorRes(this.toAppError()))

/** Extra choice in the job list: finished jobs that are not fully paid. */
const val JOB_FILTER_UNPAID = "unpaid"

@Composable
fun JobsScreen(
    vm: WorkLogViewModel,
    initialStatus: String?,
    initialClientId: Long?,
    initialFrom: Long?,
    initialTo: Long?,
    onOpenJob: (Long) -> Unit,
    onNewJob: () -> Unit,
    onNewJobOn: (Long) -> Unit = {},
) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val clients by vm.clients.collectAsStateWithLifecycle()
    val prefs by vm.preferences.collectAsStateWithLifecycle()
    // A link from Home or a client opens the list with its filter. The saved Week view then waits.
    val routeFiltered = initialStatus != null || (initialClientId ?: -1L) > 0L || initialFrom != null || initialTo != null
    var forceList by rememberSaveable { mutableStateOf(routeFiltered) }
    val weekView = prefs?.jobsView == "week" && !forceList
    var weekStart by rememberSaveable { mutableStateOf(weekStartOf(todayEpochDay())) }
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
            val statusOk = when (statusFilter) {
                "all" -> true
                JOB_FILTER_UNPAID -> job.status == JobStatus.COMPLETED.name && item.paymentSummary.outstandingMinor > 0
                else -> job.status == statusFilter
            }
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
        add(JOB_FILTER_UNPAID to stringResource(R.string.jobs_filter_unpaid))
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
            item(key = "viewSwitch") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceChip(
                        label = stringResource(R.string.jobs_view_list),
                        selected = !weekView,
                        onClick = { vm.setJobsView("list") },
                    )
                    ChoiceChip(
                        label = stringResource(R.string.jobs_view_week),
                        selected = weekView,
                        onClick = {
                            // The week shows every job, so drop a filter that came from another screen.
                            clearFilters()
                            forceList = false
                            vm.setJobsView("week")
                        },
                    )
                }
            }
            if (weekView) {
                weekPlanner(
                    weekStart = weekStart,
                    jobs = jobs,
                    dateFormat = dateFormat,
                    locale = locale,
                    onWeekChange = { weekStart = it },
                    onOpenJob = onOpenJob,
                    onNewJobOn = onNewJobOn,
                )
            } else {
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
    val allSeries by vm.series.collectAsStateWithLifecycle()
    var showStopRepeat by remember { mutableStateOf(false) }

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
            val jobInvoices = invoices.filter { it.coversJob(job.id) }
            val status = job.status.asJobStatus()
            val jobIsSettled = status == JobStatus.COMPLETED && item.paymentSummary.outstandingMinor <= 0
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
                            if (status != JobStatus.COMPLETED) {
                                Spacer(Modifier.width(8.dp))
                                JobStatusBadge(status)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = formatMoney(job.totalMinor, job.currency, locale),
                                style = MaterialTheme.typography.headlineMedium,
                                modifier = Modifier.weight(1f),
                            )
                            if (status == JobStatus.COMPLETED) PaymentStatusBadge(item.paymentSummary.status)
                        }
                        if (status == JobStatus.COMPLETED) {
                            if (item.paymentSummary.outstandingMinor > 0) {
                                Spacer(Modifier.height(12.dp))
                                PrimaryButton(
                                    text = stringResource(R.string.payments_add),
                                    onClick = {
                                        editingPayment = null
                                        showPaymentDialog = true
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (item.unbilledMinor > 0) {
                                Spacer(Modifier.height(8.dp))
                                SecondaryButton(
                                    text = stringResource(R.string.invoice_create),
                                    onClick = { onOpenInvoiceBuilder(job.id) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }

                item { JobTeamCard(vm = vm, item = item, onAssign = { onEditJob(job.id) }) }

                if (status != JobStatus.COMPLETED) {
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

                val series = job.seriesId?.let { id -> allSeries.firstOrNull { it.id == id } }
                if (series != null) {
                    item {
                        InfoBanner(
                            text = stringResource(repeatSentenceRes(RepeatRule.fromName(series.rule))),
                            actionLabel = stringResource(R.string.repeat_stop),
                            onAction = { showStopRepeat = true },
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
                        if (job.vatMinor > 0) {
                            ThinDivider()
                            KeyValueRow(
                                label = stringResource(R.string.vat_before),
                                value = formatMoney(job.netMinor, job.currency, locale),
                            )
                            KeyValueRow(
                                label = stringResource(R.string.vat_rate_line, formatPercent(job.vatRatePercent, locale)),
                                value = formatMoney(job.vatMinor, job.currency, locale),
                            )
                        }
                        ThinDivider()
                        KeyValueRow(
                            label = stringResource(R.string.common_total),
                            value = formatMoney(job.totalMinor, job.currency, locale),
                            bold = true,
                            valueColor = MaterialTheme.colorScheme.primary,
                        )
                        if (item.workers.any { !it.isOwner && it.percentage > 0.0 }) {
                        KeyValueRow(
                            label = stringResource(R.string.jobs_split_base),
                            value = formatMoney(job.splitBaseMinor, job.currency, locale),
                        )
                        KeyValueRow(
                            label = stringResource(R.string.jobs_include_expenses_in_split),
                            value = stringResource(if (job.includeExpensesInSplit) R.string.common_yes else R.string.common_no),
                        )
                        }
                        if (job.distance > 0) {
                            val unit = DistanceUnit.fromName(settings.distanceUnit)
                            KeyValueRow(
                                label = stringResource(if (unit == DistanceUnit.KM) R.string.mileage_row_km else R.string.mileage_row_mi),
                                value = formatNumber(job.distance, locale, 1),
                            )
                        }
                    }
                }

                if (item.workers.any { !it.isOwner && it.percentage > 0.0 }) item {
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
                }

                item {
                    SectionHeading(
                        text = stringResource(R.string.payments_title),
                        actionLabel = if (jobIsSettled) stringResource(R.string.payments_add) else null,
                        onAction = if (jobIsSettled) {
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
                item(key = "photos") {
                    JobPhotosSection(
                        vm = vm,
                        jobId = job.id,
                        onMessage = { message -> scope.launch { snackbar.showSnackbar(message) } },
                    )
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

            if (showStopRepeat) {
                val stoppedText = stringResource(R.string.repeat_stopped)
                ConfirmDialog(
                    title = stringResource(R.string.repeat_stop_title),
                    text = stringResource(R.string.repeat_stop_message),
                    confirmLabel = stringResource(R.string.repeat_stop),
                    destructive = true,
                    onDismiss = { showStopRepeat = false },
                    onConfirm = {
                        showStopRepeat = false
                        scope.launch {
                            vm.stopRepeating(job.id)
                                .onSuccess { snackbar.showSnackbar(stoppedText) }
                                .onFailure { error -> snackbar.showSnackbar(error.errorText(context)) }
                        }
                    },
                )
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

/** Who does the job, and what the workers did: status, hours and collected money. */
@Composable
private fun JobTeamCard(vm: WorkLogViewModel, item: JobItem, onAssign: () -> Unit) {
    val session by vm.teamSession.collectAsStateWithLifecycle()
    val teamJobs by vm.teamJobs.collectAsStateWithLifecycle()
    val teamPayments by vm.teamPayments.collectAsStateWithLifecycle()
    val people = item.workers.filter { !it.isOwner }
    if (people.isEmpty() && session?.isOwner != true) return
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val shared = item.job.teamJobId?.let { id -> teamJobs.firstOrNull { it.job.id == id } }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.job_who_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    text = if (people.isEmpty()) stringResource(R.string.job_who_nobody) else people.joinToString(", ") { it.workerName },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            TextButton(onClick = onAssign) {
                Text(stringResource(if (people.isEmpty()) R.string.job_who_choose else R.string.job_who_change))
            }
        }
        if (shared != null) {
            val collected = teamPayments.filter { it.jobId == shared.job.id && it.currency == shared.job.currency }.sumOf { it.amountMinor }
            val facts = listOfNotNull(
                stringResource(teamStatusLabel(shared.job.status)),
                jobTimeText(shared.job, locale).ifBlank { null },
                shared.totalMinutes.takeIf { it > 0 }?.let { stringResource(R.string.team_hours_value, formatNumber(it / 60.0, locale)) },
                collected.takeIf { it != 0L }?.let { stringResource(R.string.job_who_collected, formatMoney(it, shared.job.currency, locale)) },
            )
            Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
        }
    }
}
