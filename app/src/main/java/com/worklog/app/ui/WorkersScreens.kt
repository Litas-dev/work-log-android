package com.worklog.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.worklog.app.data.database.WorkerEntity
import com.worklog.app.data.repository.WorkerInput
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.toAppError
import com.worklog.app.localisation.decimalToInput
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.formatPercent
import com.worklog.app.localisation.formatShortMonth
import com.worklog.app.localisation.parsePercentage
import com.worklog.app.ui.components.AppTextField
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.ConfirmDialog
import com.worklog.app.ui.components.DangerButton
import com.worklog.app.ui.components.EmptyState
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.JobSummaryCard
import com.worklog.app.ui.components.KeyValueRow
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.SectionHeading
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch
import java.time.LocalDate

private fun Throwable.workerErrorText(context: Context): String = context.getString(appErrorRes(this.toAppError()))

@Composable
fun WorkersScreen(
    vm: WorkLogViewModel,
    onBack: () -> Unit,
    onOpenWorker: (Long) -> Unit,
    onOpenTeam: () -> Unit,
) {
    val workers by vm.workers.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    var search by rememberSaveable { mutableStateOf("") }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    val colleagues = remember(workers) { workers.filterNot { it.isOwner } }
    val earningsByWorker = remember(jobs) {
        jobs.filter { it.job.status == JobStatus.COMPLETED.name }
            .flatMap { it.workers }
            .filter { !it.isOwner && it.workerId != null }
            .groupBy { it.workerId!! }
            .mapValues { entry -> entry.value.sumOf { it.earningsMinor } }
    }
    val archivedSuffix = stringResource(R.string.worker_archived_suffix)
    val filtered = remember(colleagues, search, showArchived, locale) {
        val query = search.trim().lowercase(locale)
        colleagues.filter { worker ->
            (showArchived || !worker.archived) && (
                query.isEmpty() ||
                    worker.name.lowercase(locale).contains(query) ||
                    worker.contact.lowercase(locale).contains(query)
                )
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = { AppTopBar(title = stringResource(R.string.workers_title), onBack = onBack) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onOpenTeam,
                containerColor = extra.accent,
                contentColor = extra.onAccent,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.team_invite_title), fontWeight = FontWeight.SemiBold) },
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
                    label = stringResource(R.string.workers_search),
                    placeholder = stringResource(R.string.workers_search_hint),
                )
            }
            item {
                SecondaryButton(
                    text = if (showArchived) stringResource(R.string.workers_hide_archived) else stringResource(R.string.workers_show_archived),
                    onClick = { showArchived = !showArchived },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (colleagues.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Default.Person,
                        title = stringResource(R.string.workers_empty_title),
                        message = stringResource(R.string.workers_empty_message),
                        actionLabel = stringResource(R.string.team_invite_title),
                        onAction = onOpenTeam,
                    )
                }
            } else if (filtered.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Default.Person,
                        title = stringResource(R.string.workers_no_matches_title),
                        message = stringResource(R.string.workers_no_matches_message),
                    )
                }
            } else {
                items(filtered, key = { "worker:${it.id}" }) { worker ->
                    SectionCard(onClick = { onOpenWorker(worker.id) }) {
                        Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = if (worker.archived) "${worker.name} $archivedSuffix" else worker.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (worker.contact.isNotBlank()) {
                                    Text(
                                        text = worker.contact,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extra.secondaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = stringResource(if (worker.teamUid.isNotEmpty()) R.string.workers_has_account else R.string.workers_no_account),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extra.secondaryText,
                                )
                                worker.defaultPercentage?.let {
                                    Text(
                                        text = stringResource(R.string.workers_default_share, formatPercent(it, locale)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extra.secondaryText,
                                    )
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = stringResource(R.string.workers_earnings_label),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extra.secondaryText,
                                )
                                Text(
                                    text = formatMoney(earningsByWorker[worker.id] ?: 0L, settings.currency, locale),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ownerDisplayName(vm: WorkLogViewModel, worker: WorkerEntity): String {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val fallback = stringResource(R.string.worker_me)
    return if (worker.isOwner) settings.ownerName.ifBlank { fallback } else worker.name
}

@Composable
fun WorkerDetailScreen(
    vm: WorkLogViewModel,
    workerId: Long,
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    onOpenJob: (Long) -> Unit,
) {
    val workers by vm.workers.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val worker = workers.firstOrNull { it.id == workerId }
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showArchiveOffer by remember { mutableStateOf(false) }

    val allocations = remember(jobs, workerId) {
        jobs.filter { it.job.status == JobStatus.COMPLETED.name }
            .flatMap { item -> item.workers.filter { it.workerId == workerId }.map { item to it } }
            .sortedByDescending { it.first.job.jobDate }
    }
    val totalEarnings = allocations.sumOf { it.second.earningsMinor }
    val monthly = remember(allocations) {
        allocations.groupBy { LocalDate.ofEpochDay(it.first.job.jobDate).let { d -> d.year * 100 + d.monthValue } }
            .map { (key, rows) -> Triple(key / 100, key % 100, rows.sumOf { it.second.earningsMinor }) }
            .sortedWith(compareByDescending<Triple<Int, Int, Long>> { it.first }.thenByDescending { it.second })
    }
    val jobItems = allocations.map { it.first }.distinctBy { it.job.id }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = {
            AppTopBar(
                title = stringResource(R.string.worker_detail_title),
                onBack = onBack,
                actions = {
                    if (worker != null && !worker.isOwner) {
                        IconButton(onClick = { onEdit(worker.id) }) {
                            Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.action_edit))
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (worker == null) {
            Column(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    icon = Icons.Default.Person,
                    title = stringResource(R.string.worker_not_found_title),
                    message = stringResource(R.string.worker_not_found_message),
                    actionLabel = stringResource(R.string.action_back),
                    onAction = onBack,
                )
            }
        } else {
            val displayName = ownerDisplayName(vm, worker)
            val archivedSuffix = stringResource(R.string.worker_archived_suffix)
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    SectionCard {
                        Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(if (worker.archived) "$displayName $archivedSuffix" else displayName, style = MaterialTheme.typography.titleLarge)
                                if (worker.contact.isNotBlank()) {
                                    Text(worker.contact, style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                                }
                            }
                            if (worker.archived) {
                                InfoBanner(text = stringResource(R.string.clients_archived_badge), modifier = Modifier.fillMaxWidth(0.42f))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        worker.defaultPercentage?.let {
                            KeyValueRow(stringResource(R.string.workers_default_share_label), formatPercent(it, locale))
                        }
                        if (worker.notes.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(stringResource(R.string.common_notes), style = MaterialTheme.typography.titleSmall)
                            Text(worker.notes, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                item {
                    InfoBanner(text = stringResource(R.string.worker_history_note))
                }
                item {
                    SectionCard {
                        Text(stringResource(R.string.worker_earnings_summary), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        KeyValueRow(stringResource(R.string.workers_total_earnings), formatMoney(totalEarnings, settings.currency, locale), bold = true)
                        KeyValueRow(stringResource(R.string.workers_completed_jobs), allocations.size.toString())
                    }
                }
                if (monthly.isNotEmpty()) {
                    item {
                        SectionCard {
                            Text(stringResource(R.string.worker_monthly_earnings), style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(6.dp))
                            monthly.forEach { (year, month, amount) ->
                                KeyValueRow(
                                    label = formatShortMonth(year, month, locale),
                                    value = formatMoney(amount, settings.currency, locale),
                                )
                            }
                        }
                    }
                }
                if (!worker.isOwner) {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            SecondaryButton(
                                text = if (worker.archived) stringResource(R.string.action_restore) else stringResource(R.string.action_archive),
                                onClick = {
                                    scope.launch {
                                        vm.setWorkerArchived(worker.id, !worker.archived).onFailure { error ->
                                            snackbar.showSnackbar(error.workerErrorText(context))
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                            DangerButton(
                                text = stringResource(R.string.action_delete),
                                onClick = { showDeleteConfirm = true },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                item { SectionHeading(text = stringResource(R.string.worker_jobs_title)) }
                if (jobItems.isEmpty()) {
                    item {
                        Text(stringResource(R.string.worker_no_jobs), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                    }
                } else {
                    items(jobItems, key = { "workerJob:${it.job.id}" }) { jobItem ->
                        JobSummaryCard(
                            item = jobItem,
                            dateFormat = dateFormat,
                            locale = locale,
                            onClick = { onOpenJob(jobItem.job.id) },
                        )
                    }
                }
            }
        }
    }

    if (worker != null && !worker.isOwner && showDeleteConfirm) {
        ConfirmDialog(
            title = stringResource(R.string.workers_delete_title),
            text = stringResource(R.string.workers_delete_message, worker.name),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onDismiss = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                scope.launch {
                    vm.deleteWorker(worker.id)
                        .onSuccess { onBack() }
                        .onFailure { error ->
                            if (error.toAppError() == AppError.WORKER_HAS_RECORDS) {
                                showArchiveOffer = true
                            } else {
                                snackbar.showSnackbar(error.workerErrorText(context))
                            }
                        }
                }
            },
        )
    }
    if (worker != null && !worker.isOwner && showArchiveOffer) {
        ConfirmDialog(
            title = stringResource(R.string.workers_has_records_title),
            text = stringResource(R.string.workers_has_records_message),
            confirmLabel = stringResource(R.string.action_archive),
            onDismiss = { showArchiveOffer = false },
            onConfirm = {
                showArchiveOffer = false
                scope.launch {
                    vm.setWorkerArchived(worker.id, true)
                        .onSuccess { snackbar.showSnackbar(context.getString(R.string.workers_archived_done)) }
                        .onFailure { error -> snackbar.showSnackbar(error.workerErrorText(context)) }
                }
            },
        )
    }
}

@Composable
fun WorkerFormScreen(
    vm: WorkLogViewModel,
    workerId: Long?,
    onBack: () -> Unit,
    onSaved: (Long) -> Unit,
) {
    val workers by vm.workers.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val existing = if (workerId != null) workers.firstOrNull { it.id == workerId } else null
    if (workerId != null && (existing == null || existing.isOwner)) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = extra.background,
            topBar = { AppTopBar(title = stringResource(R.string.workers_edit_title), onBack = onBack) },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    icon = Icons.Default.Person,
                    title = stringResource(R.string.worker_not_found_title),
                    message = stringResource(R.string.worker_not_found_message),
                    actionLabel = stringResource(R.string.action_back),
                    onAction = onBack,
                )
            }
        }
    } else {
        WorkerFormContent(vm, existing, onBack, onSaved)
    }
}

@Composable
private fun WorkerFormContent(
    vm: WorkLogViewModel,
    existing: WorkerEntity?,
    onBack: () -> Unit,
    onSaved: (Long) -> Unit,
) {
    val extra = LocalWorkLogColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var contact by rememberSaveable { mutableStateOf(existing?.contact ?: "") }
    var percentageText by rememberSaveable { mutableStateOf(existing?.defaultPercentage?.let { decimalToInput(it) } ?: "") }
    var notes by rememberSaveable { mutableStateOf(existing?.notes ?: "") }
    var saving by remember { mutableStateOf(false) }

    fun save() {
        if (name.isBlank()) {
            scope.launch { snackbar.showSnackbar(context.getString(R.string.error_name_required)) }
            return
        }
        val pct = if (percentageText.isBlank()) null else parsePercentage(percentageText)
        if (percentageText.isNotBlank() && pct == null) {
            scope.launch { snackbar.showSnackbar(context.getString(R.string.error_invalid_worker_default_percentage)) }
            return
        }
        val input = WorkerInput(name = name, contact = contact, defaultPercentage = pct, notes = notes)
        saving = true
        scope.launch {
            vm.saveWorker(input, existing?.id)
                .onSuccess { id ->
                    onMain {
                        saving = false
                        onSaved(id)
                    }
                }
                .onFailure { error ->
                    onMain { saving = false }
                    snackbar.showSnackbar(error.workerErrorText(context))
                }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = {
            AppTopBar(
                title = stringResource(R.string.workers_edit_title),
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
            InfoBanner(text = stringResource(R.string.worker_form_history_note))
            SectionCard {
                AppTextField(label = stringResource(R.string.workers_name) + " *", value = name, onValueChange = { name = it })
                Spacer(Modifier.height(10.dp))
                AppTextField(
                    label = stringResource(R.string.workers_contact),
                    value = contact,
                    onValueChange = { contact = it },
                    singleLine = false,
                    maxLines = 3,
                )
                Spacer(Modifier.height(10.dp))
                AppTextField(
                    label = stringResource(R.string.workers_default_share_input),
                    value = percentageText,
                    onValueChange = { percentageText = it },
                    keyboardType = KeyboardType.Decimal,
                    supportingText = stringResource(R.string.workers_default_share_hint),
                )
                Spacer(Modifier.height(10.dp))
                AppTextField(
                    label = stringResource(R.string.common_notes),
                    value = notes,
                    onValueChange = { notes = it },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 5,
                )
            }
            PrimaryButton(text = stringResource(R.string.workers_save), onClick = { save() }, loading = saving)
            SecondaryButton(text = stringResource(R.string.action_cancel), onClick = onBack, enabled = !saving)
        }
    }
}
