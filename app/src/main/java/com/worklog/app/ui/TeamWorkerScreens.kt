package com.worklog.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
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
import com.worklog.app.R
import com.worklog.app.data.database.TeamDayOffEntity
import com.worklog.app.data.database.TeamJobEntity
import com.worklog.app.data.database.TeamPaymentEntity
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.localisation.decimalToInput
import com.worklog.app.localisation.epochDayToPickerMillis
import com.worklog.app.localisation.formatDate
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.formatNumber
import com.worklog.app.localisation.moneyToInput
import com.worklog.app.localisation.parseHours
import com.worklog.app.localisation.parseMoneyToMinor
import com.worklog.app.localisation.pickerMillisToEpochDay
import com.worklog.app.localisation.todayEpochDay
import com.worklog.app.team.FirebaseTeamApi
import com.worklog.app.team.TeamError
import com.worklog.app.team.TeamException
import com.worklog.app.team.TeamJobItem
import com.worklog.app.team.TeamJobStatus
import com.worklog.app.team.TeamPaymentMethod
import com.worklog.app.team.TeamSession
import com.worklog.app.team.assignedList
import com.worklog.app.team.outstandingCashByCurrency
import com.worklog.app.team.plannedMinutes
import com.worklog.app.team.timedMinutes
import com.worklog.app.ui.components.AppTextField
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.BannerTone
import com.worklog.app.ui.components.ChoiceChip
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.PillTag
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.SectionHeading
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// ---------------------------------------------------------------------------
// My jobs
// ---------------------------------------------------------------------------

/** Finished and forgotten jobs stay in the list this many days. */
private const val RECENT_DAYS = 14

/** The jobs of one worker, in the order in which the worker needs them. */
internal data class WorkerJobGroups(
    /** The started job, or else the next open job of today. */
    val main: TeamJobItem?,
    val today: List<TeamJobItem>,
    val unfinished: List<TeamJobItem>,
    val nextDays: List<TeamJobItem>,
    val finished: List<TeamJobItem>,
) {
    val isEmpty: Boolean
        get() = main == null && today.isEmpty() && unfinished.isEmpty() && nextDays.isEmpty() && finished.isEmpty()
}

internal fun groupWorkerJobs(jobs: List<TeamJobItem>, memberId: String, today: Long): WorkerJobGroups {
    val order = compareBy<TeamJobItem>(
        { it.job.workDate },
        { if (it.job.startMinute >= 0) it.job.startMinute else 5000 },
        { it.job.title },
    )
    val mine = jobs.filter { !it.job.deleted && memberId in it.job.assignedList() }.sortedWith(order)
    val open = mine.filter { it.job.status == TeamJobStatus.PLANNED || it.job.status == TeamJobStatus.STARTED }
    val started = open.filter { it.job.status == TeamJobStatus.STARTED }
    val main = started.lastOrNull { it.job.workDate <= today }
        ?: started.firstOrNull()
        ?: open.firstOrNull { it.job.workDate == today }
    // A cancelled job stays visible until its day is over, so the worker does not go there.
    val listed = mine.filter { it.job.id != main?.job?.id && it.job.status != TeamJobStatus.DONE }
    return WorkerJobGroups(
        main = main,
        today = listed.filter { it.job.workDate == today },
        unfinished = listed.filter {
            it.job.workDate < today && it.job.status != TeamJobStatus.CANCELLED &&
                (it.job.status == TeamJobStatus.STARTED || it.job.workDate >= today - RECENT_DAYS)
        },
        nextDays = listed.filter { it.job.workDate > today },
        finished = mine.filter { it.job.status == TeamJobStatus.DONE && it.job.workDate >= today - RECENT_DAYS }.reversed(),
    )
}

@Composable
private fun SettingsIcon(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.nav_settings))
    }
}

@Composable
internal fun WorkerJobsScreen(
    vm: WorkLogViewModel,
    session: TeamSession,
    jobs: List<TeamJobItem>,
    payments: List<TeamPaymentEntity>,
    syncError: TeamError?,
    onOpenJob: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val extra = LocalWorkLogColors.current
    val groups = groupWorkerJobs(jobs, session.memberId, todayEpochDay())

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { AppTopBar(title = stringResource(R.string.nav_my_jobs), actions = { SettingsIcon(onOpenSettings) }) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (syncError != null) {
                item { InfoBanner(text = stringResource(R.string.team_offline_banner), tone = BannerTone.WARNING) }
            }
            val main = groups.main
            if (main != null) {
                item(key = "main") {
                    SectionCard(onClick = { onOpenJob(main.job.id) }) {
                        Text(
                            stringResource(if (main.job.status == TeamJobStatus.STARTED) R.string.team_jobs_now else R.string.team_today_next_job),
                            style = MaterialTheme.typography.labelMedium,
                            color = extra.secondaryText,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(main.job.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        TeamJobInfoRows(main.job, main.job.currency)
                        WorkerJobActions(vm = vm, session = session, item = main, payments = payments)
                    }
                }
            } else {
                item {
                    SectionCard {
                        Text(
                            stringResource(if (groups.isEmpty) R.string.team_jobs_none else R.string.team_today_no_jobs),
                            style = MaterialTheme.typography.bodyMedium,
                            color = extra.secondaryText,
                        )
                    }
                }
            }
            jobRows(R.string.team_today_other_jobs, groups.today, onOpenJob, showDate = false)
            jobRows(R.string.team_jobs_unfinished, groups.unfinished, onOpenJob)
            jobRows(R.string.team_jobs_next_days, groups.nextDays, onOpenJob)
            jobRows(R.string.team_jobs_finished, groups.finished, onOpenJob)
        }
    }
}

private fun LazyListScope.jobRows(
    title: Int,
    jobs: List<TeamJobItem>,
    onOpenJob: (String) -> Unit,
    showDate: Boolean = true,
) {
    if (jobs.isEmpty()) return
    item(key = "title-$title") { SectionHeading(text = stringResource(title)) }
    items(jobs, key = { it.job.id }) { item ->
        SectionCard(onClick = { onOpenJob(item.job.id) }) { WorkerJobRow(item.job, showDate) }
    }
}

/** Short job line: when, what, where and how much to collect. All details are on the job screen. */
@Composable
private fun WorkerJobRow(job: TeamJobEntity, showDate: Boolean) {
    val locale = LocalConfiguration.current.locales[0]
    val extra = LocalWorkLogColors.current
    val time = listOf(
        if (showDate) formatDate(job.workDate, DateFormatOption.SYSTEM, locale) else "",
        jobTimeText(job, locale),
    ).filter { it.isNotBlank() }.joinToString(" · ")
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(job.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (time.isNotBlank()) Text(time, style = MaterialTheme.typography.bodyMedium)
            if (job.address.isNotBlank()) {
                Text(job.address, style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
            }
        }
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 8.dp)) {
            if (job.amountToCollectMinor > 0) {
                Text(
                    formatMoney(job.amountToCollectMinor, job.currency, locale),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (job.status != TeamJobStatus.PLANNED) PillTag(stringResource(teamStatusLabel(job.status)))
        }
    }
}

private fun teamErrorOf(error: Throwable): Int = teamErrorRes((error as? TeamException)?.error ?: TeamError.NETWORK)

/** Directions, Call and the one main button: Start job, then Finish job. */
@Composable
internal fun WorkerJobActions(
    vm: WorkLogViewModel,
    session: TeamSession,
    item: TeamJobItem,
    payments: List<TeamPaymentEntity>,
) {
    val job = item.job
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalWorkerSnackbar.current
    var finishing by rememberSaveable(job.id) { mutableStateOf(false) }
    var busy by remember(job.id) { mutableStateOf(false) }

    Spacer(Modifier.height(10.dp))
    if (job.address.isNotBlank() || job.contactPhone.isNotBlank()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            if (job.address.isNotBlank()) {
                SecondaryButton(
                    text = stringResource(R.string.team_directions),
                    onClick = { openDirections(context, job.address) },
                    modifier = Modifier.weight(1f),
                )
            }
            if (job.contactPhone.isNotBlank()) {
                SecondaryButton(
                    text = stringResource(R.string.team_call),
                    onClick = { openDialer(context, job.contactPhone) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }
    when (job.status) {
        TeamJobStatus.PLANNED -> PrimaryButton(
            text = stringResource(R.string.team_job_start),
            onClick = {
                busy = true
                scope.launch {
                    val result = vm.startTeamJob(job.id)
                    busy = false
                    result.onFailure { snackbar.showSnackbar(context.getString(teamErrorOf(it))) }
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        )
        TeamJobStatus.STARTED -> PrimaryButton(
            text = stringResource(R.string.team_job_finish),
            onClick = { finishing = true },
            modifier = Modifier.fillMaxWidth(),
        )
    }

    if (finishing) {
        val startedAt = remember(job.id) { vm.teamJobStartedAt(job.id) }
        WorkerFinishDialog(
            job = job,
            startedAt = startedAt,
            savedMinutes = item.entries.filter { it.memberId == session.memberId && !it.deleted }.sumOf { it.minutes },
            collectedMinor = payments
                .filter { it.jobId == job.id && it.workerUid == session.memberId && it.currency == job.currency }
                .sumOf { it.amountMinor },
            busy = busy,
            onDismiss = { if (!busy) finishing = false },
            onSave = { minutes, paymentMinor, method ->
                if (busy) return@WorkerFinishDialog
                busy = true
                // Not the dialog: the list may drop this card as soon as the job is done.
                scope.launch {
                    val workDate = when {
                        startedAt > 0 -> Instant.ofEpochMilli(startedAt).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
                        else -> minOf(job.workDate, todayEpochDay())
                    }
                    val result = vm.completeTeamJob(job.id, workDate, minutes, paymentMinor, method)
                    busy = false
                    finishing = false
                    result.onFailure { snackbar.showSnackbar(context.getString(teamErrorOf(it))) }
                }
            },
        )
    }
}

private const val NOT_PAID = "none"

/** One short step at the end of a job: the hours, and how the client paid. */
@Composable
private fun WorkerFinishDialog(
    job: TeamJobEntity,
    startedAt: Long,
    savedMinutes: Int,
    collectedMinor: Long,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (minutes: Int, paymentMinor: Long, method: String) -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val timed = remember(job.id) { timedMinutes(startedAt, System.currentTimeMillis()) }
    val suggested = if (savedMinutes > 0) null else timed ?: plannedMinutes(job)
    val toCollect = (job.amountToCollectMinor - collectedMinor).coerceAtLeast(0L)
    var hoursText by rememberSaveable(job.id) { mutableStateOf(suggested?.let { decimalToInput(it / 60.0) }.orEmpty()) }
    var method by rememberSaveable(job.id) { mutableStateOf("") }
    var amountText by rememberSaveable(job.id) { mutableStateOf(moneyToInput(toCollect)) }
    var hoursError by remember { mutableStateOf<String?>(null) }
    var moneyError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.team_job_finish)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(job.title, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                AppTextField(
                    label = stringResource(R.string.team_work_hours),
                    value = hoursText,
                    onValueChange = { hoursText = it; hoursError = null },
                    keyboardType = KeyboardType.Decimal,
                    isError = hoursError != null,
                    supportingText = hoursError ?: when {
                        savedMinutes > 0 -> stringResource(R.string.team_finish_hours_existing, formatNumber(savedMinutes / 60.0, locale))
                        timed != null -> stringResource(R.string.team_finish_hours_timed)
                        suggested != null -> stringResource(R.string.team_finish_hours_planned)
                        else -> null
                    },
                )
                if (toCollect > 0) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        stringResource(R.string.team_finish_collect, formatMoney(toCollect, job.currency, locale)),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        (TeamPaymentMethod.ALL + NOT_PAID).forEach { option ->
                            ChoiceChip(
                                label = stringResource(if (option == NOT_PAID) R.string.team_finish_not_paid else teamPaymentMethodLabel(option)),
                                selected = method == option,
                                onClick = { method = option; moneyError = null },
                            )
                        }
                    }
                    if (method.isNotEmpty() && method != NOT_PAID) {
                        Spacer(Modifier.height(8.dp))
                        AppTextField(
                            label = stringResource(R.string.team_payment_amount, job.currency),
                            value = amountText,
                            onValueChange = { amountText = it; moneyError = null },
                            keyboardType = KeyboardType.Decimal,
                            isError = moneyError != null,
                        )
                    }
                    moneyError?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    val clean = hoursText.trim()
                    val hours = if (clean.isEmpty()) BigDecimal.ZERO else parseHours(clean)
                    val minutes = hours?.multiply(BigDecimal(60))?.setScale(0, RoundingMode.HALF_UP)
                    if (minutes == null || minutes > BigDecimal(24 * 60)) {
                        hoursError = context.getString(R.string.team_editor_invalid_hours)
                        return@TextButton
                    }
                    var payment = 0L
                    if (toCollect > 0) {
                        if (method.isEmpty()) {
                            moneyError = context.getString(R.string.team_finish_choose)
                            return@TextButton
                        }
                        if (method != NOT_PAID) {
                            val amount = parseMoneyToMinor(amountText)
                            if (amount == null || amount <= 0 || amount > FirebaseTeamApi.MAX_AMOUNT_MINOR) {
                                moneyError = context.getString(R.string.team_payment_invalid_amount)
                                return@TextButton
                            }
                            payment = amount
                        }
                    }
                    onSave(minutes.toInt(), payment, if (payment > 0) method else TeamPaymentMethod.CASH)
                },
            ) { Text(stringResource(R.string.team_finish_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(stringResource(R.string.team_cancel)) }
        },
    )
}

// ---------------------------------------------------------------------------
// Days off
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkerDaysOffScreen(
    vm: WorkLogViewModel,
    daysOff: List<TeamDayOffEntity>,
    syncError: TeamError?,
    onOpenSettings: () -> Unit,
) {
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalWorkerSnackbar.current
    var showPicker by remember { mutableStateOf(false) }
    val today = todayEpochDay()
    // Today and future days only: old days off are history and need no removal button.
    val marked = daysOff.filter { !it.deleted && it.workDate >= today }.sortedBy { it.workDate }

    fun showError(error: Throwable) {
        scope.launch {
            snackbar.showSnackbar(context.getString(teamErrorOf(error)))
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { AppTopBar(title = stringResource(R.string.nav_days_off), actions = { SettingsIcon(onOpenSettings) }) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (syncError != null) {
                item { InfoBanner(text = stringResource(R.string.team_offline_banner), tone = BannerTone.WARNING) }
            }
            item {
                SectionCard {
                    Text(stringResource(R.string.team_days_off_hint), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                    Spacer(Modifier.height(10.dp))
                    PrimaryButton(
                        text = stringResource(R.string.team_days_off_add),
                        onClick = { showPicker = true },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            item { SectionHeading(text = stringResource(R.string.team_days_off_mine)) }
            if (marked.isEmpty()) {
                item {
                    SectionCard {
                        Text(stringResource(R.string.team_days_off_empty), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                    }
                }
            } else {
                items(marked, key = { it.id }) { day ->
                    SectionCard {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = formatDate(day.workDate, DateFormatOption.SYSTEM, locale),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = {
                                scope.launch {
                                    val result = vm.unmarkTeamDayOff(day.workDate)
                                    if (result.isFailure) showError(result.exceptionOrNull()!!)
                                }
                            }) {
                                Text(stringResource(R.string.team_delete), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = epochDayToPickerMillis(today),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = pickerMillisToEpochDay(utcTimeMillis) >= today
            },
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        val picked = pickerMillisToEpochDay(millis)
                        scope.launch {
                            val result = vm.markTeamDayOff(picked)
                            if (result.isFailure) showError(result.exceptionOrNull()!!)
                        }
                    }
                    showPicker = false
                }) { Text(stringResource(R.string.action_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showPicker = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        ) {
            DatePicker(state = pickerState, showModeToggle = false)
        }
    }
}

// ---------------------------------------------------------------------------
// My money
// ---------------------------------------------------------------------------

@Composable
internal fun WorkerMoneyScreen(
    session: TeamSession,
    jobs: List<TeamJobItem>,
    payments: List<TeamPaymentEntity>,
    onOpenJob: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val myPayments = payments.filter { it.workerUid == session.memberId }.sortedByDescending { it.paidAt }
    val jobsById = jobs.filter { !it.job.deleted }.associate { it.job.id to it.job }
    val hoursByJob = jobs
        .filter { !it.job.deleted }
        .map { item -> item.job to item.entries.filter { it.memberId == session.memberId && !it.deleted } }
        .filter { (_, entries) -> entries.isNotEmpty() }
        .sortedByDescending { (job, _) -> job.workDate }
    val today = LocalDate.ofEpochDay(todayEpochDay())
    val weekStart = today.toEpochDay() - (today.dayOfWeek.value - 1)
    val weekMinutes = hoursByJob.sumOf { (_, entries) ->
        entries.filter { it.workDate in weekStart..weekStart + 6 }.sumOf { it.minutes }
    }
    val cash = outstandingCashByCurrency(payments, session.memberId)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { AppTopBar(title = stringResource(R.string.nav_my_money), actions = { SettingsIcon(onOpenSettings) }) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SectionCard {
                    Text(stringResource(R.string.team_money_cash), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                    if (cash.isEmpty()) {
                        Text(stringResource(R.string.team_money_cash_none), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    } else {
                        cash.forEach { (currency, amount) ->
                            Text(formatMoney(amount, currency, locale), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            item {
                SectionCard {
                    Text(stringResource(R.string.team_money_hours_week), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                    Text(
                        stringResource(R.string.team_money_hours_value, formatNumber(weekMinutes / 60.0, locale)),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            item { SectionHeading(text = stringResource(R.string.team_payment_recorded)) }
            if (myPayments.isEmpty()) {
                item {
                    SectionCard {
                        Text(stringResource(R.string.team_payment_empty), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                    }
                }
            }
            items(myPayments, key = { "pay-${it.id}" }) { payment ->
                val job = jobsById[payment.jobId]
                SectionCard(onClick = job?.let { { onOpenJob(it.id) } }) {
                    Text(
                        text = job?.title ?: stringResource(R.string.team_payment_recorded),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(teamPaymentLine(payment), style = MaterialTheme.typography.bodyMedium)
                    Text(teamPaymentStatusLine(payment, payments), style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                }
            }
            if (hoursByJob.isNotEmpty()) {
                item { SectionHeading(text = stringResource(R.string.team_money_hours_jobs)) }
                items(hoursByJob, key = { (job, _) -> "hours-${job.id}" }) { (job, entries) ->
                    SectionCard(onClick = { onOpenJob(job.id) }) {
                        Text(job.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            formatDate(job.workDate, DateFormatOption.SYSTEM, locale),
                            style = MaterialTheme.typography.bodySmall,
                            color = extra.secondaryText,
                        )
                        Text(
                            stringResource(
                                R.string.team_my_payments_job_line,
                                formatNumber(entries.sumOf { it.minutes } / 60.0, locale),
                                formatMoney(entries.sumOf { it.expenseMinor }, job.currency, locale),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}
