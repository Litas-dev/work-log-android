package com.worklog.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.List
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.data.database.WorkerEntity
import com.worklog.app.data.repository.ClientInput
import com.worklog.app.data.repository.JobInput
import com.worklog.app.data.repository.JobWorkerInput
import com.worklog.app.domain.calculator.FinancialCalculator
import com.worklog.app.domain.calculator.PercentageError
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.DistanceUnit
import com.worklog.app.domain.model.RepeatRule
import com.worklog.app.domain.model.JobItem
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.WorkedWith
import com.worklog.app.domain.usecase.JobSuggestions
import com.worklog.app.localisation.decimalToInput
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.formatNumber
import com.worklog.app.localisation.formatPercent
import com.worklog.app.localisation.moneyToInput
import com.worklog.app.localisation.parseHours
import com.worklog.app.localisation.parseMoneyToMinor
import com.worklog.app.localisation.parsePercentage
import com.worklog.app.localisation.todayEpochDay
import com.worklog.app.team.TeamJobDetails
import com.worklog.app.team.TeamMemberDto
import com.worklog.app.ui.components.AppDateField
import com.worklog.app.ui.components.AppDropdown
import com.worklog.app.ui.components.AppTextField
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.BannerTone
import com.worklog.app.ui.components.ChoiceChip
import com.worklog.app.ui.components.EmptyState
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.theme.LocalWorkLogColors
import java.math.BigDecimal
import kotlinx.coroutines.launch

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
    presetDate: Long? = null,
    onOpenTeam: () -> Unit = {},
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
        JobFormContent(vm, existing, presetClientId, presetDate, onBack, onSaved, onOpenTeam)
    }
}

private val quickHours = listOf("1", "2", "4", "8")

/** Stays above the keyboard, so the total and the Save button are always in view. */
@Composable
private fun JobSaveBar(total: String?, formula: String?, saving: Boolean, onSave: () -> Unit) {
    val extra = LocalWorkLogColors.current
    Surface(color = extra.card, shadowElevation = 8.dp) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                if (total != null) {
                    Text(total, style = MaterialTheme.typography.headlineSmall)
                    Text(formula.orEmpty(), style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                } else {
                    Text(
                        text = stringResource(R.string.jobs_total_preview_invalid),
                        style = MaterialTheme.typography.bodyMedium,
                        color = extra.secondaryText,
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            PrimaryButton(text = stringResource(R.string.jobs_save), onClick = onSave, loading = saving)
        }
    }
}

@Composable
private fun JobFormContent(
    vm: WorkLogViewModel,
    existing: JobItem?,
    presetClientId: Long?,
    presetDate: Long?,
    onBack: () -> Unit,
    onSaved: (Long) -> Unit,
    onOpenTeam: () -> Unit,
) {
    val clients by vm.clients.collectAsStateWithLifecycle()
    val workers by vm.workers.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val allSeries by vm.series.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    val currency = existing?.job?.currency ?: settings.currency
    val distanceUnit = DistanceUnit.fromName(settings.distanceUnit)
    val initialRepeat = existing?.job?.seriesId
        ?.let { id -> allSeries.firstOrNull { it.id == id }?.rule }
        ?: RepeatRule.NONE.name

    val initialClientId = existing?.job?.clientId ?: presetClientId?.takeIf { preset -> clients.any { it.id == preset } }
        // With only one client there is nothing to choose.
        ?: clients.filterNot { it.archived }.singleOrNull()?.id
    fun suggestedRateText(id: Long?): String = JobSuggestions
        .rateFor(jobs, id, clients.firstOrNull { it.id == id }?.defaultHourlyRateMinor, settings.defaultHourlyRateMinor)
        ?.let { moneyToInput(it) } ?: ""
    val initialRateText = if (existing != null) moneyToInput(existing.job.hourlyRateMinor) else suggestedRateText(initialClientId)
    val owner = workers.firstOrNull { it.isOwner }
    val initialRows: List<WorkerRow> = when {
        existing != null -> existing.workers.map { WorkerRow(it.workerId, decimalToInput(it.percentage)) }
        owner != null -> listOf(WorkerRow(owner.id, "100"))
        else -> emptyList()
    }

    var jobDate by rememberSaveable { mutableStateOf(existing?.job?.jobDate ?: presetDate ?: todayEpochDay()) }
    var clientId by rememberSaveable { mutableStateOf(initialClientId) }
    var address by rememberSaveable { mutableStateOf(existing?.job?.address ?: clients.firstOrNull { it.id == initialClientId }?.billingAddress ?: "") }
    var description by rememberSaveable { mutableStateOf(existing?.job?.description ?: "") }
    var status by rememberSaveable { mutableStateOf(
        existing?.job?.status
            ?: if ((presetDate ?: 0L) > todayEpochDay()) JobStatus.SCHEDULED.name else JobStatus.COMPLETED.name,
    ) }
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
    // The app fills these in for the user until they type their own value.
    var rateTyped by rememberSaveable { mutableStateOf(existing != null) }
    var addressTyped by rememberSaveable { mutableStateOf(existing != null) }
    var showMore by rememberSaveable { mutableStateOf(existing != null) }
    var repeat by rememberSaveable(initialRepeat) { mutableStateOf(initialRepeat) }
    var distanceText by rememberSaveable { mutableStateOf(existing?.job?.distance?.takeIf { it > 0.0 }?.let { decimalToInput(it) } ?: "") }
    val vatAvailable = settings.vatRegistered || (existing?.job?.vatMinor ?: 0L) > 0L
    var addVat by rememberSaveable { mutableStateOf(existing?.let { it.job.vatMinor > 0L } ?: settings.vatRegistered) }
    val vatRate = existing?.job?.vatRatePercent?.takeIf { it > 0.0 } ?: settings.vatRatePercent
    var saving by remember { mutableStateOf(false) }
    // Team: the people with an account in the app. The worker gets the job on the phone.
    val session by vm.teamSession.collectAsStateWithLifecycle()
    val teamJobs by vm.teamJobs.collectAsStateWithLifecycle()
    val teamDaysOff by vm.teamDaysOff.collectAsStateWithLifecycle()
    val hasTeam = session?.isOwner == true
    val sharedJob = existing?.job?.teamJobId?.let { id -> teamJobs.firstOrNull { it.job.id == id }?.job }
    var startText by rememberSaveable { mutableStateOf(sharedJob?.startMinute?.takeIf { it >= 0 }?.let { formatClock(it) }.orEmpty()) }
    var endText by rememberSaveable { mutableStateOf(sharedJob?.endMinute?.takeIf { it >= 0 }?.let { formatClock(it) }.orEmpty()) }
    var workerCollects by rememberSaveable { mutableStateOf((sharedJob?.amountToCollectMinor ?: 0L) > 0L) }
    var statusTyped by rememberSaveable { mutableStateOf(existing != null) }
    var splitOpen by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.syncTeam(silent = true) }

    LaunchedEffect(workers) {
        if (!rowsSeeded && workers.isNotEmpty()) {
            val ownerWorker = workers.firstOrNull { it.isOwner }
            rows = ownerWorker?.let { listOf(WorkerRow(it.id, "100")) } ?: emptyList()
            rowsSeeded = true
        }
    }

    val selectedClient = clients.firstOrNull { it.id == clientId }
    val suggestions = remember(jobs, clientId) { JobSuggestions.forClient(jobs, clientId) }
    fun chooseClient(id: Long) {
        clientId = id
        if (!rateTyped) rateText = suggestedRateText(id)
        if (!addressTyped) address = clients.firstOrNull { it.id == id }?.billingAddress ?: ""
    }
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
    val vatPreview: Long = if (vatAvailable && addVat && totalPreview != null && totalPreview > 0) {
        runCatching { FinancialCalculator.vatMinor(totalPreview, vatRate) }.getOrDefault(0L)
    } else {
        0L
    }
    val distanceValue: Double? = if (distanceText.isBlank()) 0.0 else distanceText.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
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

    val teamWorkers = workers.filter { !it.isOwner && it.teamUid.isNotEmpty() && !it.archived }
    // Old jobs can have colleagues without an account. They stay until the user removes them.
    val people = teamWorkers + workers.filter { worker ->
        !worker.isOwner && worker !in teamWorkers && rows.any { it.workerId == worker.id }
    }
    val sendsToTeam = hasTeam && teamWorkers.any { worker -> rows.any { it.workerId == worker.id } }
    // Team workers chosen for this job who marked the job date as a day off.
    val dayOffNames = if (hasTeam && status != JobStatus.CANCELLED.name) {
        offWorkerNames(
            workDate = jobDate,
            selectedUids = teamWorkers.filter { worker -> rows.any { it.workerId == worker.id } }.map { it.teamUid },
            daysOff = teamDaysOff,
            members = teamWorkers.map { TeamMemberDto(it.teamUid, it.name, "member") },
        )
    } else {
        emptyList()
    }
    val sharesMoney = rows.any { it.workerId != owner?.id && parsePercentage(it.percentageText)?.signum() != 0 }

    /** Adds [delta] percent to the owner's share, so the shares still add up to 100. */
    fun giveToOwner(list: List<WorkerRow>, delta: BigDecimal): List<WorkerRow> {
        val ownerId = owner?.id ?: return list
        val current = list.firstOrNull { it.workerId == ownerId }
            ?: return if (delta.signum() > 0) listOf(WorkerRow(ownerId, decimalToInput(delta))) + list else list
        val next = (parsePercentage(current.percentageText) ?: BigDecimal.ZERO).add(delta).max(BigDecimal.ZERO)
        return list.map { if (it.workerId == ownerId) it.copy(percentageText = decimalToInput(next)) else it }
    }

    fun removeRow(index: Int) {
        val share = parsePercentage(rows[index].percentageText) ?: BigDecimal.ZERO
        rows = giveToOwner(rows.filterIndexed { i, _ -> i != index }, share)
    }

    fun togglePerson(worker: WorkerEntity) {
        val index = rows.indexOfFirst { it.workerId == worker.id }
        if (index >= 0) {
            removeRow(index)
            return
        }
        // Without a default share the worker only does the job; the money stays with the owner.
        val share = worker.defaultPercentage?.let { BigDecimal.valueOf(it) } ?: BigDecimal.ZERO
        rows = giveToOwner(rows, share.negate()) + WorkerRow(worker.id, decimalToInput(share))
        // A job for somebody else is work to do, not work that is done.
        if (hasTeam && worker.teamUid.isNotEmpty() && !statusTyped && jobDate >= todayEpochDay()) status = JobStatus.SCHEDULED.name
    }

    fun validateAndSave() {
        val error: AppError? = when {
            clientId == null || selectedClient == null -> AppError.CLIENT_REQUIRED
            description.isBlank() -> AppError.DESCRIPTION_REQUIRED
            hoursValue == null -> AppError.INVALID_HOURS
            rateMinor == null || rateMinor < 0 -> AppError.INVALID_RATE
            expensesMinor == null || expensesMinor < 0 -> AppError.INVALID_EXPENSES
            totalPreview == null || totalPreview <= 0L -> AppError.JOB_TOTAL_ZERO
            distanceValue == null || distanceValue > 100_000.0 -> AppError.INVALID_DISTANCE
            rows.isEmpty() -> AppError.NO_WORKERS
            rows.any { it.workerId == null } -> AppError.WORKER_NOT_SELECTED
            rows.mapNotNull { it.workerId }.distinct().size != rows.size -> AppError.DUPLICATE_WORKER
            percentages.any { it == null } -> AppError.INVALID_PERCENTAGE
            percentageError == PercentageError.NOT_100 -> AppError.PERCENTAGES_NOT_100
            percentageError != PercentageError.NONE -> AppError.INVALID_PERCENTAGE
            else -> null
        }
        val startMinute = parseClock(startText)
        val endMinute = parseClock(endText)
        if (error == null && sendsToTeam) {
            val timeError = when {
                startMinute == null || endMinute == null -> R.string.team_job_invalid_time
                startMinute >= 0 && endMinute >= 0 && endMinute <= startMinute -> R.string.team_job_invalid_range
                else -> null
            }
            if (timeError != null) {
                scope.launch { snackbar.showSnackbar(context.getString(timeError)) }
                return
            }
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
            distance = distanceValue ?: 0.0,
            addVat = vatAvailable && addVat,
            repeat = RepeatRule.fromName(repeat),
        )
        saving = true
        scope.launch {
            val details = if (sendsToTeam) {
                TeamJobDetails(
                    startMinute = startMinute ?: -1,
                    endMinute = endMinute ?: -1,
                    amountToCollectMinor = if (workerCollects) (totalPreview ?: 0L) + vatPreview else 0L,
                )
            } else {
                null
            }
            vm.saveJob(input, existing?.job?.id, details)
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
        bottomBar = {
            JobSaveBar(
                total = totalPreview?.let { formatMoney(it + vatPreview, currency, locale) },
                formula = totalPreview?.let {
                    val base = stringResource(
                        R.string.jobs_formula_preview,
                        formatNumber(hoursValue?.toDouble() ?: 0.0, locale, 4),
                        formatMoney(rateMinor ?: 0L, currency, locale),
                        formatMoney(expensesMinor ?: 0L, currency, locale),
                    )
                    if (vatPreview > 0) stringResource(R.string.jobs_formula_with_vat, base, formatMoney(vatPreview, currency, locale)) else base
                },
                saving = saving,
                onSave = { validateAndSave() },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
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
                if (clients.any { !it.archived }) {
                    AppDropdown(
                        label = stringResource(R.string.jobs_client),
                        selectedText = selectedClientText,
                        options = clientOptions,
                        onSelected = { chooseClient(it) },
                    )
                    TextButton(onClick = { newClientName = ""; showNewClientDialog = true }) {
                        Text(stringResource(R.string.clients_add))
                    }
                } else {
                    SecondaryButton(
                        text = stringResource(R.string.clients_add),
                        onClick = { newClientName = ""; showNewClientDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                }
                AppTextField(
                    label = stringResource(R.string.jobs_description),
                    value = description,
                    onValueChange = { description = it },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
                if (existing == null && description.isBlank() && suggestions.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.jobs_same_as_before),
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.secondaryText,
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(suggestions) { suggestion ->
                            ChoiceChip(
                                label = suggestion.description.replace('\n', ' '),
                                selected = false,
                                onClick = {
                                    description = suggestion.description
                                    if (!rateTyped && suggestion.hourlyRateMinor > 0) rateText = moneyToInput(suggestion.hourlyRateMinor)
                                    if (!addressTyped && suggestion.address.isNotBlank()) address = suggestion.address
                                },
                                modifier = Modifier.widthIn(max = 260.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                AppDateField(
                    label = stringResource(R.string.jobs_date),
                    epochDay = jobDate,
                    onDateSelected = { jobDate = it },
                    dateFormat = dateFormat,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val today = todayEpochDay()
                    ChoiceChip(
                        label = stringResource(R.string.period_today),
                        selected = jobDate == today,
                        onClick = { jobDate = today },
                    )
                    ChoiceChip(
                        label = stringResource(R.string.period_yesterday),
                        selected = jobDate == today - 1,
                        onClick = { jobDate = today - 1 },
                    )
                }
                Spacer(Modifier.height(10.dp))
                AppDropdown(
                    label = stringResource(R.string.repeat_label),
                    selectedText = stringResource(repeatRuleRes(RepeatRule.fromName(repeat))),
                    options = RepeatRule.entries.map { it.name to stringResource(repeatRuleRes(it)) },
                    onSelected = { repeat = it },
                )
                if (repeat != RepeatRule.NONE.name) {
                    Text(
                        text = stringResource(R.string.repeat_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.secondaryText,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            SectionCard {
                Text(stringResource(R.string.job_who_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        when {
                            !hasTeam && teamWorkers.isEmpty() -> R.string.job_who_no_team
                            teamWorkers.isEmpty() -> R.string.job_who_no_members
                            else -> R.string.job_who_hint
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.secondaryText,
                )
                if (people.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        people.forEach { worker ->
                            ChoiceChip(
                                label = workerLabel(worker),
                                selected = rows.any { it.workerId == worker.id },
                                onClick = { togglePerson(worker) },
                            )
                        }
                    }
                }
                if (dayOffNames.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.team_job_dayoff_warning, dayOffNames.joinToString(", ")),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (teamWorkers.isEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton(
                        text = stringResource(if (hasTeam) R.string.team_invite_title else R.string.job_who_open_team),
                        onClick = onOpenTeam,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (sendsToTeam) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        AppTextField(
                            value = startText,
                            onValueChange = { startText = it },
                            label = stringResource(R.string.team_job_start_time),
                            placeholder = "09:00",
                            isError = parseClock(startText) == null,
                            modifier = Modifier.weight(1f),
                        )
                        AppTextField(
                            value = endText,
                            onValueChange = { endText = it },
                            label = stringResource(R.string.team_job_end_time),
                            placeholder = "11:00",
                            isError = parseClock(endText) == null,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().toggleable(value = workerCollects, role = Role.Switch, onValueChange = { workerCollects = it }),
                    ) {
                        Text(
                            text = if (totalPreview != null) {
                                stringResource(R.string.job_worker_collects_amount, formatMoney(totalPreview + vatPreview, currency, locale))
                            } else {
                                stringResource(R.string.job_worker_collects)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = workerCollects, onCheckedChange = null)
                    }
                }
                if (rows.size > 1 && !sharesMoney && !splitOpen) {
                    TextButton(onClick = { splitOpen = true }) { Text(stringResource(R.string.job_split_open)) }
                }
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
                        onValueChange = {
                            rateText = it
                            rateTyped = true
                        },
                        label = stringResource(R.string.jobs_hourly_rate_currency, currency),
                        keyboardType = KeyboardType.Decimal,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    quickHours.forEach { hours ->
                        ChoiceChip(
                            label = stringResource(R.string.jobs_hours_quick, hours),
                            selected = hoursText == hours,
                            onClick = { hoursText = hours },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                AppTextField(
                    value = expensesText,
                    onValueChange = { expensesText = it },
                    label = stringResource(R.string.jobs_additional_expenses_currency, currency),
                    keyboardType = KeyboardType.Decimal,
                )
                if (vatAvailable) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().toggleable(value = addVat, role = Role.Switch, onValueChange = { addVat = it }),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.vat_add_to_job, formatPercent(vatRate, locale)),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            if (vatPreview > 0) {
                                Text(
                                    text = stringResource(R.string.vat_amount_line, formatMoney(vatPreview, currency, locale)),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extra.secondaryText,
                                )
                            }
                        }
                        Switch(checked = addVat, onCheckedChange = null)
                    }
                }
            }

            if (sharesMoney || (splitOpen && rows.size > 1) || rows.any { it.workerId == null }) {
            SectionCard {
                Text(stringResource(R.string.job_section_split), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                if (rows.size > 1) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().toggleable(value = includeExpenses, role = Role.Switch, onValueChange = { includeExpenses = it }),
                    ) {
                        Text(
                            text = stringResource(R.string.jobs_include_expenses_in_split),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = includeExpenses, onCheckedChange = null)
                    }
                    Spacer(Modifier.height(6.dp))
                }

                rows.forEachIndexed { index, row ->
                    key(index) {
                        val selectedWorker = workers.firstOrNull { it.id == row.workerId }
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
                                Text(
                                    text = selectedWorker?.let { workerLabel(it) } ?: stringResource(R.string.jobs_select_worker),
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { removeRow(index) },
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
            }
            }

            SecondaryButton(
                text = stringResource(if (showMore) R.string.common_fewer_options else R.string.common_more_options),
                onClick = { showMore = !showMore },
                modifier = Modifier.fillMaxWidth(),
            )
            if (showMore) {
                SectionCard {
                    AppTextField(
                        label = stringResource(R.string.jobs_address),
                        value = address,
                        onValueChange = {
                            address = it
                            addressTyped = true
                        },
                    )
                    Spacer(Modifier.height(10.dp))
                    AppTextField(
                        label = stringResource(if (distanceUnit == DistanceUnit.KM) R.string.mileage_field_km else R.string.mileage_field_mi),
                        value = distanceText,
                        onValueChange = { distanceText = it },
                        keyboardType = KeyboardType.Decimal,
                        isError = distanceValue == null,
                        supportingText = stringResource(R.string.mileage_field_hint),
                    )
                    Spacer(Modifier.height(10.dp))
                    AppDropdown(
                        label = stringResource(R.string.jobs_status_label),
                        selectedText = stringResource(jobStatusRes(status)),
                        options = JobStatus.entries.map { it to stringResource(jobStatusRes(it)) },
                        onSelected = {
                            status = it.name
                            statusTyped = true
                        },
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
            }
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
                                        chooseClient(id)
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
