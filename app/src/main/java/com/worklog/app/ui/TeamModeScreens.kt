package com.worklog.app.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.worklog.app.R
import com.worklog.app.data.database.TeamJobEntity
import com.worklog.app.data.database.TeamPaymentEntity
import com.worklog.app.data.database.TeamWorkEntryEntity
import com.worklog.app.domain.model.AppLanguage
import com.worklog.app.domain.model.AppTheme
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.localisation.decimalToInput
import com.worklog.app.localisation.formatDate
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.formatNumber
import com.worklog.app.localisation.moneyToInput
import com.worklog.app.localisation.parseMoneyToMinor
import com.worklog.app.localisation.todayEpochDay
import com.worklog.app.team.TeamJobItem
import com.worklog.app.team.TeamJobStatus
import com.worklog.app.team.TeamMemberDto
import com.worklog.app.team.TeamPaymentKind
import com.worklog.app.team.TeamSession
import com.worklog.app.team.assignedList
import com.worklog.app.team.correctablePart
import com.worklog.app.team.outstandingCashByCurrency
import com.worklog.app.ui.components.AppDropdown
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.ChoiceChip
import com.worklog.app.ui.components.DangerButton
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.PillTag
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.SectionHeading
import com.worklog.app.ui.components.languageLabel
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.TextStyle

// ---------------------------------------------------------------------------
// Shared job helpers (team mode)
// ---------------------------------------------------------------------------

internal fun teamStatusLabel(status: String): Int = when (status) {
    TeamJobStatus.STARTED -> R.string.team_status_started
    TeamJobStatus.DONE -> R.string.team_status_done
    TeamJobStatus.CANCELLED -> R.string.team_status_cancelled
    else -> R.string.team_status_planned
}

internal fun formatClock(minute: Int): String = "%02d:%02d".format(minute / 60, minute % 60)

/** "9:30", "09:30" or "930"? Only HH:MM (1 or 2 digits for the hour). Returns minutes, or null. */
internal fun parseClock(text: String): Int? {
    val value = text.trim()
    if (value.isEmpty()) return -1
    val parts = value.split(':')
    if (parts.size != 2) return null
    val hour = parts[0].toIntOrNull() ?: return null
    val minute = parts[1].toIntOrNull() ?: return null
    if (hour !in 0..24 || minute !in 0..59) return null
    if (parts[1].length != 2) return null
    val total = hour * 60 + minute
    return total.takeIf { it in 0..1440 }
}

/** Whole-day overlap when a job has no time window. Cancelled and deleted jobs never overlap. */
internal fun teamJobsOverlap(a: TeamJobEntity, b: TeamJobEntity): Boolean {
    if (a.id == b.id || a.workDate != b.workDate) return false
    if (a.status == TeamJobStatus.CANCELLED || b.status == TeamJobStatus.CANCELLED) return false
    val aStart = a.startMinute.takeIf { it >= 0 }
    val aEnd = a.endMinute.takeIf { it >= 0 } ?: aStart
    val bStart = b.startMinute.takeIf { it >= 0 }
    val bEnd = b.endMinute.takeIf { it >= 0 } ?: bStart
    if (aStart == null || bStart == null) return true
    val aFinish = aEnd ?: aStart
    val bFinish = bEnd ?: bStart
    return aStart < bFinish && bStart < aFinish || aStart == bStart
}

/**
 * Names of assigned workers who already have another job at the same time (for the owner's
 * overlap warning while editing). Empty when there is no clash.
 */
internal fun overlappingWorkerNames(
    jobId: String?,
    workDate: Long,
    startMinute: Int,
    endMinute: Int,
    status: String,
    selectedUids: List<String>,
    allJobs: List<TeamJobEntity>,
    members: List<TeamMemberDto>,
): List<String> {
    if (selectedUids.isEmpty() || status == TeamJobStatus.CANCELLED) return emptyList()
    val candidate = TeamJobEntity(
        id = jobId ?: "__new__",
        teamId = "",
        title = "",
        createdBy = "",
        createdByName = "",
        workDate = workDate,
        updatedAt = 0,
        startMinute = startMinute,
        endMinute = endMinute,
        status = status,
    )
    val busy = allJobs.filter { existing ->
        existing.id != candidate.id && !existing.deleted && teamJobsOverlap(candidate, existing)
    }
    if (busy.isEmpty()) return emptyList()
    val busyUids = busy.flatMap { it.assignedList() }.toSet()
    return selectedUids.filter { it in busyUids }.map { uid ->
        members.firstOrNull { it.id == uid }?.name ?: ""
    }
}

@Composable
internal fun TeamJobInfoRows(
    job: TeamJobEntity,
    currency: String,
    memberNames: Map<String, String>? = null,
) {
    val locale = LocalConfiguration.current.locales[0]
    val extra = LocalWorkLogColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        PillTag(stringResource(teamStatusLabel(job.status)))
    }
    Spacer(Modifier.height(6.dp))
    Text(
        text = formatDate(job.workDate, DateFormatOption.SYSTEM, locale) + " · " + jobTimeText(job, locale),
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
    )
    if (job.description.isNotBlank()) {
        Spacer(Modifier.height(4.dp))
        Text(job.description, style = MaterialTheme.typography.bodyMedium)
    }
    if (job.address.isNotBlank()) {
        Spacer(Modifier.height(2.dp))
        Text(job.address, style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
    }
    if (job.contactName.isNotBlank() || job.contactPhone.isNotBlank()) {
        Spacer(Modifier.height(4.dp))
        Text(
            text = listOf(job.contactName, job.contactPhone).filter { it.isNotBlank() }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = extra.secondaryText,
        )
    }
    if (job.amountToCollectMinor > 0) {
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.team_job_amount_collect, currency) + ": " +
                formatMoney(job.amountToCollectMinor, job.currency, locale),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
    if (memberNames != null) {
        val names = job.assignedList().map { memberNames[it] ?: it }
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.team_job_assigned) + ": " +
                if (names.isEmpty()) stringResource(R.string.team_job_assigned_none) else names.joinToString(", "),
            style = MaterialTheme.typography.bodySmall,
            color = extra.secondaryText,
        )
    }
}

internal fun jobTimeText(job: TeamJobEntity, locale: java.util.Locale): String {
    val start = job.startMinute.takeIf { it >= 0 }
    val end = job.endMinute.takeIf { it >= 0 }
    return when {
        start != null && end != null -> "${formatClock(start)} – ${formatClock(end)}"
        start != null -> formatClock(start)
        else -> ""
    }
}

private fun openDirections(context: android.content.Context, address: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(address))))
    }
}

private fun openDialer(context: android.content.Context, phone: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(phone))))
    }
}

// ---------------------------------------------------------------------------
// Shared calendar (worker Calendar tab and owner Team calendar)
// ---------------------------------------------------------------------------

@Composable
fun TeamCalendarScreen(
    title: String,
    jobs: List<TeamJobEntity>,
    members: List<TeamMemberDto>,
    showWorkers: Boolean,
    onBack: (() -> Unit)?,
    onOpenJob: (String) -> Unit,
) {
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val today = todayEpochDay()
    var weekStart by rememberSaveable { mutableStateOf(today - (LocalDate.now().dayOfWeek.value - 1)) }
    var selectedDay by rememberSaveable { mutableStateOf(today) }
    val memberNames = members.associate { it.id to it.name }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { AppTopBar(title = title, onBack = onBack) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = { weekStart -= 7; selectedDay = weekStart }) { Text("‹") }
                        Text(
                            text = stringResource(
                                R.string.team_calendar_week,
                                formatDate(weekStart, DateFormatOption.SYSTEM, locale),
                                formatDate(weekStart + 6, DateFormatOption.SYSTEM, locale),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { weekStart += 7; selectedDay = weekStart }) { Text("›") }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        for (offset in 0..6) {
                            val day = weekStart + offset
                            val count = jobs.count { !it.deleted && it.workDate == day }
                            val date = LocalDate.ofEpochDay(day)
                            CalendarDayCell(
                                date = date,
                                hasJobs = count > 0,
                                selected = selectedDay == day,
                                onClick = { selectedDay = day },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = formatDate(selectedDay, DateFormatOption.SYSTEM, locale) + " · " +
                            LocalDate.ofEpochDay(selectedDay).dayOfWeek.getDisplayName(TextStyle.FULL, locale),
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.secondaryText,
                    )
                }
            }
            val dayJobs = jobs
                .filter { !it.deleted && it.workDate == selectedDay }
                .sortedWith(compareBy({ if (it.startMinute >= 0) it.startMinute else 2000 }, { it.title }))
            if (dayJobs.isEmpty()) {
                item {
                    SectionCard {
                        Text(stringResource(R.string.team_calendar_empty), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                    }
                }
            } else {
                items(dayJobs, key = { it.id }) { job ->
                    SectionCard(onClick = { onOpenJob(job.id) }) {
                        Text(job.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(2.dp))
                        TeamJobInfoRows(job, job.currency, if (showWorkers) memberNames else null)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Worker team mode (role == member): Today, Calendar, My payments, Settings
// ---------------------------------------------------------------------------

@Composable
fun WorkerTeamApp(vm: WorkLogViewModel) {
    val session by vm.teamSession.collectAsStateWithLifecycle()
    val jobs by vm.teamJobs.collectAsStateWithLifecycle()
    val teamPayments by vm.teamPayments.collectAsStateWithLifecycle()
    val members by vm.teamMembers.collectAsStateWithLifecycle()
    val syncing by vm.teamSyncing.collectAsStateWithLifecycle()
    val syncError by vm.teamSyncError.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val current = session ?: return
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val route = backStackEntry?.destination?.route ?: WTODAY
    val extra = LocalWorkLogColors.current

    LaunchedEffect(current.teamId) {
        vm.syncTeam()
        while (isActive) {
            delay(20_000)
            vm.syncTeam(silent = true)
        }
    }

    // Android 13+: ask once for the notification permission so job alerts can show.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        LaunchedEffect(Unit) {
            runCatching { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    val topLevel = route in setOf(WTODAY, WCALENDAR, WPAYMENTS, WSETTINGS)
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (topLevel) {
                val items = listOf(
                    Triple(WTODAY, R.string.nav_today, rememberVectorPainter(Icons.Default.Home)),
                    Triple(WCALENDAR, R.string.nav_calendar, rememberVectorPainter(Icons.Default.DateRange)),
                    Triple(WPAYMENTS, R.string.nav_my_payments, rememberVectorPainter(Icons.Default.List)),
                    Triple(WSETTINGS, R.string.nav_settings, rememberVectorPainter(Icons.Default.Settings)),
                )
                NavigationBar(containerColor = extra.card, tonalElevation = 0.dp) {
                    items.forEach { (target, labelRes, icon) ->
                        val selected = route == target
                        val label = stringResource(labelRes)
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(target) {
                                    popUpTo(WTODAY) { inclusive = target == WTODAY }
                                    launchSingleTop = true
                                }
                            },
                            icon = { Icon(painter = icon, contentDescription = label, modifier = Modifier.size(24.dp)) },
                            label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = extra.onBrandSoft,
                                selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                indicatorColor = extra.brandSoft,
                                unselectedIconColor = extra.secondaryText,
                                unselectedTextColor = extra.secondaryText,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = WTODAY,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            composable(WTODAY) {
                WorkerTodayScreen(
                    vm = vm,
                    session = current,
                    jobs = jobs,
                    syncing = syncing,
                    syncError = syncError,
                    currency = settings.currency,
                    onOpenJob = { navController.navigate("wjob/$it") },
                )
            }
            composable(WCALENDAR) {
                TeamCalendarScreen(
                    title = stringResource(R.string.nav_calendar),
                    jobs = jobs.map { it.job },
                    members = members,
                    showWorkers = false,
                    onBack = null,
                    onOpenJob = { navController.navigate("wjob/$it") },
                )
            }
            composable(
                route = "wjob/{jobId}",
                arguments = listOf(navArgument("jobId") { type = NavType.StringType }),
            ) { entry ->
                val jobId = entry.arguments?.getString("jobId").orEmpty()
                WorkerJobScreen(
                    vm = vm,
                    session = current,
                    item = jobs.firstOrNull { it.job.id == jobId },
                    payments = teamPayments,
                    onBack = { navController.popBackStack() },
                )
            }
            composable(WPAYMENTS) {
                WorkerPaymentsScreen(session = current, jobs = jobs, payments = teamPayments)
            }
            composable(WSETTINGS) {
                WorkerTeamSettingsScreen(vm = vm, session = current)
            }
        }
    }
}

private const val WTODAY = "wtoday"
private const val WCALENDAR = "wcalendar"
private const val WPAYMENTS = "wpayments"
private const val WSETTINGS = "wsettings"

private fun workerVisible(job: TeamJobItem, memberId: String): Boolean =
    !job.job.deleted && memberId in job.job.assignedList() &&
        job.job.status != TeamJobStatus.CANCELLED && job.job.status != TeamJobStatus.DONE

@Composable
private fun WorkerTodayScreen(
    vm: WorkLogViewModel,
    session: TeamSession,
    jobs: List<TeamJobItem>,
    syncing: Boolean,
    syncError: com.worklog.app.team.TeamError?,
    currency: String,
    onOpenJob: (String) -> Unit,
) {
    val extra = LocalWorkLogColors.current
    val today = todayEpochDay()
    val todayJobs = jobs
        .filter { it.job.workDate == today && session.memberId in it.job.assignedList() && !it.job.deleted && it.job.status != TeamJobStatus.CANCELLED && it.job.status != TeamJobStatus.DONE }
        .sortedWith(compareBy({ if (it.job.startMinute >= 0) it.job.startMinute else 5000 }, { it.job.title }))
    val next = todayJobs.firstOrNull()

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { SectionHeading(text = stringResource(R.string.nav_today)) }
        if (syncError != null) {
            item {
                InfoBanner(
                    text = stringResource(R.string.team_offline_banner),
                    tone = com.worklog.app.ui.components.BannerTone.WARNING,
                )
            }
        }
        if (next == null) {
            item {
                SectionCard {
                    Text(stringResource(R.string.team_today_no_jobs), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                }
            }
        } else {
            item {
                SectionCard {
                    Text(stringResource(R.string.team_today_next_job), style = MaterialTheme.typography.labelMedium, color = extra.secondaryText)
                    Spacer(Modifier.height(2.dp))
                    Text(next.job.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    TeamJobInfoRows(next.job, currency)
                    WorkerJobActions(
                        vm = vm,
                        job = next.job,
                        onOpenJob = { onOpenJob(next.job.id) },
                    )
                }
            }
            val others = todayJobs.drop(1)
            if (others.isNotEmpty()) {
                item { SectionHeading(text = stringResource(R.string.team_today_other_jobs)) }
                items(others, key = { it.job.id }) { item ->
                    SectionCard(onClick = { onOpenJob(item.job.id) }) {
                        Text(item.job.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(2.dp))
                        TeamJobInfoRows(item.job, currency)
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkerJobActions(
    vm: WorkLogViewModel,
    job: TeamJobEntity,
    onOpenJob: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalWorkerSnackbar.current
    val extra = LocalWorkLogColors.current
    fun errorText(error: Throwable): String =
        context.getString(teamErrorRes((error as? com.worklog.app.team.TeamException)?.error ?: com.worklog.app.team.TeamError.NETWORK))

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
                scope.launch {
                    vm.startTeamJob(job.id).onFailure { error -> scope.launch { snackbar.showSnackbar(errorText(error)) } }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        TeamJobStatus.STARTED -> PrimaryButton(
            text = stringResource(R.string.team_job_finish),
            onClick = {
                scope.launch {
                    vm.finishTeamJob(job.id).onFailure { error -> scope.launch { snackbar.showSnackbar(errorText(error)) } }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        else -> Text(
            text = stringResource(teamStatusLabel(job.status)),
            style = MaterialTheme.typography.bodySmall,
            color = extra.secondaryText,
        )
    }
}

/** The worker app host provides one snackbar for all worker screens. */
internal val LocalWorkerSnackbar = androidx.compose.runtime.staticCompositionLocalOf { SnackbarHostState() }

@Composable
private fun WorkerJobScreen(
    vm: WorkLogViewModel,
    session: TeamSession,
    item: TeamJobItem?,
    payments: List<TeamPaymentEntity>,
    onBack: () -> Unit,
) {
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var entryForm by remember { mutableStateOf<TeamEntryFormState?>(null) }
    var entryToDelete by remember { mutableStateOf<TeamWorkEntryEntity?>(null) }
    var paymentForm by remember { mutableStateOf(false) }
    var correctionTarget by remember { mutableStateOf<TeamPaymentEntity?>(null) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        // No bottom bar on this screen, so keep the last button above the system navigation bar.
        contentWindowInsets = WindowInsets.navigationBars,
        topBar = { AppTopBar(title = stringResource(R.string.team_title), onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        androidx.compose.runtime.CompositionLocalProvider(LocalWorkerSnackbar provides snackbar) {
            if (item == null) {
                SectionCard(Modifier.padding(padding).padding(16.dp)) {
                    Text(stringResource(R.string.team_error_not_found), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                }
                return@CompositionLocalProvider
            }
            val job = item.job
            val myEntries = item.entries.filter { it.memberId == session.memberId && !it.deleted }
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    SectionCard {
                        Text(job.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        TeamJobInfoRows(job, job.currency)
                        WorkerJobActions(vm = vm, job = job, onOpenJob = {})
                    }
                }
                item { SectionHeading(text = stringResource(R.string.team_my_work_title)) }
                item {
                    SectionCard {
                        if (myEntries.isEmpty()) {
                            Text(stringResource(R.string.team_my_payments_empty), style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                        } else {
                            myEntries.forEach { entry ->
                                val expense = formatMoney(entry.expenseMinor, job.currency, locale)
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.team_my_hours_line, formatNumber(entry.minutes / 60.0, locale), expense),
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Text(
                                            text = formatDate(entry.workDate, DateFormatOption.SYSTEM, locale) +
                                                if (entry.note.isNotBlank()) " · ${entry.note}" else "",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = extra.secondaryText,
                                        )
                                    }
                                    TextButton(onClick = {
                                        entryForm = TeamEntryFormState(
                                            id = entry.id,
                                            jobId = job.id,
                                            workDate = entry.workDate,
                                            hoursText = decimalToInput(entry.minutes / 60.0),
                                            expenseText = if (entry.expenseMinor > 0) moneyToInput(entry.expenseMinor) else "",
                                            note = entry.note,
                                        )
                                    }) { Text(stringResource(R.string.team_edit_work)) }
                                    TextButton(onClick = { entryToDelete = entry }) {
                                        Text(stringResource(R.string.team_delete), color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        SecondaryButton(
                            text = stringResource(R.string.team_add_work),
                            onClick = { entryForm = TeamEntryFormState(jobId = job.id, workDate = job.workDate) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                item { SectionHeading(text = stringResource(R.string.team_payment_for_job)) }
                item {
                    val myPayments = payments.filter { it.jobId == job.id && it.workerUid == session.memberId }
                    SectionCard {
                        if (myPayments.isEmpty()) {
                            Text(stringResource(R.string.team_payment_empty), style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                        } else {
                            myPayments.sortedByDescending { it.paidAt }.forEach { payment ->
                                Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                        Column(Modifier.weight(1f)) {
                                            Text(teamPaymentLine(payment), style = MaterialTheme.typography.bodyMedium)
                                            Text(teamPaymentStatusLine(payment, payments), style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                                        }
                                        if (payment.kind == TeamPaymentKind.PAYMENT && correctablePart(payment, payments) > 0) {
                                            TextButton(onClick = { correctionTarget = payment }) {
                                                Text(stringResource(R.string.team_payment_correct))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        PrimaryButton(
                            text = stringResource(R.string.team_payment_record),
                            onClick = { paymentForm = true },
                            enabled = job.status != TeamJobStatus.CANCELLED && !job.deleted,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            if (paymentForm) {
                TeamPaymentDialog(
                    job = job,
                    onDismiss = { paymentForm = false },
                    onSave = { amountMinor, method, note ->
                        scope.launch {
                            val result = vm.recordTeamPayment(job.id, amountMinor, method, note)
                            if (result.isSuccess) paymentForm = false else launch {
                                snackbar.showSnackbar(
                                    context.getString(teamErrorRes((result.exceptionOrNull() as? com.worklog.app.team.TeamException)?.error ?: com.worklog.app.team.TeamError.NETWORK)),
                                )
                            }
                        }
                    },
                )
            }
            correctionTarget?.let { original ->
                TeamCorrectionDialog(
                    original = original,
                    remainingMinor = correctablePart(original, payments),
                    onDismiss = { correctionTarget = null },
                    onSave = { amountMinor, note ->
                        scope.launch {
                            val result = vm.correctTeamPayment(original.id, amountMinor, note)
                            if (result.isSuccess) correctionTarget = null else launch {
                                snackbar.showSnackbar(
                                    context.getString(teamErrorRes((result.exceptionOrNull() as? com.worklog.app.team.TeamException)?.error ?: com.worklog.app.team.TeamError.NETWORK)),
                                )
                            }
                        }
                    },
                )
            }

            entryForm?.let { form ->
                TeamEntryDialog(
                    state = form,
                    currency = job.currency,
                    onDismiss = { entryForm = null },
                    onSave = { workDate, minutes, expenseMinor, note ->
                        scope.launch {
                            val result = vm.saveTeamEntry(form.id, form.jobId, workDate, minutes, expenseMinor, note)
                            if (result.isSuccess) entryForm = null else launch {
                                snackbar.showSnackbar(
                                    context.getString(teamErrorRes((result.exceptionOrNull() as? com.worklog.app.team.TeamException)?.error ?: com.worklog.app.team.TeamError.NETWORK)),
                                )
                            }
                        }
                    },
                )
            }
            entryToDelete?.let { entry ->
                AlertDialog(
                    onDismissRequest = { entryToDelete = null },
                    title = { Text(stringResource(R.string.team_work_delete_confirm_title)) },
                    text = { Text(stringResource(R.string.team_work_delete_confirm_message)) },
                    confirmButton = {
                        TextButton(onClick = {
                            entryToDelete = null
                            scope.launch {
                                val result = vm.deleteTeamEntry(entry.id)
                                if (result.isFailure) {
                                    snackbar.showSnackbar(
                                        context.getString(teamErrorRes((result.exceptionOrNull() as? com.worklog.app.team.TeamException)?.error ?: com.worklog.app.team.TeamError.NETWORK)),
                                    )
                                }
                            }
                        }) { Text(stringResource(R.string.team_delete), color = MaterialTheme.colorScheme.error) }
                    },
                    dismissButton = {
                        TextButton(onClick = { entryToDelete = null }) { Text(stringResource(R.string.team_cancel)) }
                    },
                )
            }
        }
    }
}

@Composable
private fun WorkerPaymentsScreen(session: TeamSession, jobs: List<TeamJobItem>, payments: List<TeamPaymentEntity>) {
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val myPayments = payments.filter { it.workerUid == session.memberId }.sortedByDescending { it.paidAt }
    val jobsById = jobs.associate { it.job.id to it.job }
    val mine = jobs.filter { item ->
        !item.job.deleted && item.entries.any { it.memberId == session.memberId && !it.deleted && (it.minutes > 0 || it.expenseMinor > 0) }
    }.sortedByDescending { it.job.workDate }
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { SectionHeading(text = stringResource(R.string.team_my_payments_title)) }
        item {
            InfoBanner(text = stringResource(R.string.team_notifications_hint), tone = com.worklog.app.ui.components.BannerTone.INFO)
        }
        item { SectionHeading(text = stringResource(R.string.team_payment_recorded)) }
        if (myPayments.isEmpty()) {
            item {
                SectionCard {
                    Text(stringResource(R.string.team_payment_empty), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                }
            }
        } else {
            items(myPayments, key = { "pay-${it.id}" }) { payment ->
                SectionCard {
                    Text(
                        text = jobsById[payment.jobId]?.title ?: stringResource(R.string.team_payment_recorded),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(teamPaymentLine(payment), style = MaterialTheme.typography.bodyMedium)
                    Text(teamPaymentStatusLine(payment, payments), style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                }
            }
        }
        if (mine.isNotEmpty()) {
            item { SectionHeading(text = stringResource(R.string.team_my_work_title)) }
        }
        if (mine.isEmpty()) {
            item {
                SectionCard {
                    Text(stringResource(R.string.team_my_payments_empty), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                }
            }
        } else {
            items(mine, key = { it.job.id }) { item ->
                val myEntries = item.entries.filter { it.memberId == session.memberId && !it.deleted }
                val minutes = myEntries.sumOf { it.minutes }
                val expenses = myEntries.sumOf { it.expenseMinor }
                SectionCard {
                    Text(item.job.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = formatDate(item.job.workDate, DateFormatOption.SYSTEM, locale),
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.secondaryText,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            R.string.team_my_payments_job_line,
                            formatNumber(minutes / 60.0, locale),
                            formatMoney(expenses, item.job.currency, locale),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkerTeamSettingsScreen(vm: WorkLogViewModel, session: TeamSession) {
    val extra = LocalWorkLogColors.current
    val context = LocalContext.current
    val prefs by vm.preferences.collectAsStateWithLifecycle()
    val teamPayments by vm.teamPayments.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val locale = LocalConfiguration.current.locales[0]
    var reminderMinutes by remember { mutableStateOf(vm.teamReminderMinutes()) }
    var confirmLeave by remember { mutableStateOf(false) }
    var leaveWarnings by remember { mutableStateOf<List<String>>(emptyList()) }
    val languageTag = prefs?.languageTag ?: AppLanguage.ENGLISH.tag
    val themeKey = prefs?.themeKey ?: AppTheme.SYSTEM.key

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { AppTopBar(title = stringResource(R.string.nav_settings)) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SectionCard {
                    Text(session.teamName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.team_you, session.memberName, stringResource(R.string.team_role_member)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = extra.secondaryText,
                    )
                }
            }
            item { TeamSignInCard(vm = vm, session = session, snackbar = snackbar) }
            item {
                SectionCard {
                    Text(stringResource(R.string.team_reminder_section), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        com.worklog.app.notifications.TeamAlertPrefs.LEAD_CHOICES.forEach { minutes ->
                            ChoiceChip(
                                label = stringResource(R.string.team_reminder_option, minutes),
                                selected = reminderMinutes == minutes,
                                onClick = {
                                    reminderMinutes = minutes
                                    vm.setTeamReminderMinutes(minutes)
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.team_notifications_hint), style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                }
            }
            item {
                SectionCard {
                    AppDropdown(
                        label = stringResource(R.string.settings_language_title),
                        selectedText = languageLabel(languageTag),
                        options = AppLanguage.entries.map { it.tag to languageLabel(it.tag) },
                        onSelected = { vm.setLanguage(it) },
                    )
                }
            }
            item {
                SectionCard {
                    Text(stringResource(R.string.settings_theme_title), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        AppTheme.entries.forEach { theme ->
                            ChoiceChip(
                                label = stringResource(
                                    when (theme) {
                                        AppTheme.SYSTEM -> R.string.theme_system
                                        AppTheme.LIGHT -> R.string.theme_light
                                        AppTheme.DARK -> R.string.theme_dark
                                    },
                                ),
                                selected = themeKey == theme.key,
                                onClick = { vm.setTheme(theme.key) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
            item {
                SectionCard {
                    DangerButton(
                        text = stringResource(R.string.team_leave),
                        onClick = {
                            scope.launch {
                                val warnings = mutableListOf<String>()
                                val unsynced = vm.teamUnsyncedCount()
                                if (unsynced > 0) warnings += context.getString(R.string.team_leave_warning_unsynced, unsynced)
                                outstandingCashByCurrency(teamPayments, session.memberId).forEach { (currency, amount) ->
                                    warnings += context.getString(
                                        R.string.team_leave_warning_cash,
                                        formatMoney(amount, currency, locale),
                                    )
                                }
                                leaveWarnings = warnings
                                confirmLeave = true
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.team_leave_confirm_message), style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                }
            }
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(if (leaveWarnings.isEmpty()) R.string.team_leave_confirm_title else R.string.team_leave_warning_title)) },
            text = {
                Column {
                    leaveWarnings.forEach { warning ->
                        Text(warning, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(
                        stringResource(R.string.team_leave_confirm_message),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmLeave = false
                    scope.launch {
                        val result = vm.leaveTeam()
                        if (result.isFailure) {
                            snackbar.showSnackbar(
                                context.getString(
                                    teamErrorRes((result.exceptionOrNull() as? com.worklog.app.team.TeamException)?.error ?: com.worklog.app.team.TeamError.NETWORK),
                                ),
                            )
                        }
                    }
                }) {
                    Text(
                        stringResource(if (leaveWarnings.isEmpty()) R.string.team_leave else R.string.team_leave_anyway),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.team_cancel)) }
            },
        )
    }
}

/** One day of the week row: weekday letter, day number and a dot when there are jobs. */
@Composable
private fun CalendarDayCell(
    date: LocalDate,
    hasJobs: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val scheme = MaterialTheme.colorScheme
    val content = if (selected) scheme.onPrimary else scheme.onSurface
    androidx.compose.material3.Surface(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
        color = if (selected) scheme.primary else LocalWorkLogColors.current.card,
        contentColor = content,
        border = androidx.compose.foundation.BorderStroke(1.dp, LocalWorkLogColors.current.cardBorder),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 8.dp)) {
            Text(
                date.dayOfWeek.getDisplayName(java.time.format.TextStyle.NARROW_STANDALONE, locale),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
            )
            Text(
                date.dayOfMonth.toString(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(if (hasJobs) "•" else " ", style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}
