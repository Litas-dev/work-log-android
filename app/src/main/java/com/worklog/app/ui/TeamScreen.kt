package com.worklog.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.data.database.TeamDayOffEntity
import com.worklog.app.data.database.TeamJobEntity
import com.worklog.app.data.database.TeamWorkEntryEntity
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.localisation.decimalToInput
import com.worklog.app.localisation.formatDate
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.formatNumber
import com.worklog.app.localisation.moneyToInput
import com.worklog.app.localisation.parseHours
import com.worklog.app.localisation.parseMoneyToMinor
import com.worklog.app.localisation.todayEpochDay
import com.worklog.app.team.TeamError
import com.worklog.app.team.TeamException
import com.worklog.app.team.TeamJobItem
import com.worklog.app.team.TeamJobStatus
import com.worklog.app.team.TeamMemberDto
import com.worklog.app.team.TeamMemberStatus
import com.worklog.app.team.TeamSession
import com.worklog.app.team.assignedList
import com.worklog.app.team.outstandingCashByCurrency
import com.worklog.app.ui.components.AppDateField
import com.worklog.app.ui.components.AppTextField
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.ChoiceChip
import com.worklog.app.ui.components.DangerButton
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.SectionHeading
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode

private data class TeamJobFormState(
    val id: String? = null,
    val title: String = "",
    val description: String = "",
    val address: String = "",
    val workDate: Long = todayEpochDay(),
    val startText: String = "",
    val endText: String = "",
    val contactName: String = "",
    val contactPhone: String = "",
    val amountText: String = "",
    val assignedUids: Set<String> = emptySet(),
    val status: String = TeamJobStatus.PLANNED,
)

internal data class TeamEntryFormState(
    val id: String? = null,
    val jobId: String,
    val workDate: Long = todayEpochDay(),
    val hoursText: String = "",
    val expenseText: String = "",
    val note: String = "",
)

@Composable
fun TeamScreen(
    vm: WorkLogViewModel,
    onBack: (() -> Unit)? = null,
    onNewJob: () -> Unit = {},
    onEditOwnJob: (Long) -> Unit = {},
) {
    val ownJobs by vm.jobs.collectAsStateWithLifecycle()
    val session by vm.teamSession.collectAsStateWithLifecycle()
    val teamlessEmail by vm.teamlessAccountEmail.collectAsStateWithLifecycle()
    val jobs by vm.teamJobs.collectAsStateWithLifecycle()
    val teamPayments by vm.teamPayments.collectAsStateWithLifecycle()
    val daysOff by vm.teamDaysOff.collectAsStateWithLifecycle()
    val privatePayments by vm.payments.collectAsStateWithLifecycle()
    val members by vm.teamMembers.collectAsStateWithLifecycle()
    val syncing by vm.teamSyncing.collectAsStateWithLifecycle()
    val syncError by vm.teamSyncError.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val extra = LocalWorkLogColors.current
    var showCalendar by rememberSaveable { mutableStateOf(false) }
    var showCash by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(session?.teamId) {
        if (session == null) return@LaunchedEffect
        // Pull at once on open, then keep the open Team screen close to live.
        vm.syncTeam()
        while (isActive) {
            delay(20_000)
            vm.syncTeam(silent = true)
        }
    }

    val context = LocalContext.current
    val currentSession = session
    if (currentSession != null && currentSession.isOwner && showCash) {
        CashToCollectScreen(
            payments = teamPayments,
            jobs = jobs.map { it.job },
            members = members,
            privatePayments = privatePayments,
            snackbar = snackbar,
            onBack = { showCash = false },
            onMarkHandedOver = { payment ->
                scope.launch {
                    val result = vm.markTeamPaymentHandedOver(payment.id)
                    if (result.isFailure) {
                        snackbar.showSnackbar(
                            context.getString(teamErrorRes((result.exceptionOrNull() as? TeamException)?.error ?: TeamError.NETWORK)),
                        )
                    }
                }
            },
            onLink = { payment, privateId ->
                scope.launch {
                    val result = vm.linkTeamPaymentToPrivate(payment.id, privateId)
                    if (result.isFailure) {
                        snackbar.showSnackbar(
                            context.getString(teamErrorRes((result.exceptionOrNull() as? TeamException)?.error ?: TeamError.NETWORK)),
                        )
                    }
                }
            },
        )
        return
    }
    if (currentSession != null && currentSession.isOwner && showCalendar) {
        BackHandler { showCalendar = false }
        TeamCalendarScreen(
            title = stringResource(R.string.team_calendar_title),
            jobs = jobs.map { it.job },
            members = members.filter { it.status != TeamMemberStatus.PENDING },
            showWorkers = true,
            onBack = { showCalendar = false },
            onOpenJob = { showCalendar = false },
        )
        return
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { AppTopBar(title = stringResource(R.string.team_title), onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (currentSession == null) {
            TeamJoinContent(
                vm = vm,
                syncError = syncError,
                teamlessEmail = teamlessEmail,
                snackbar = snackbar,
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else if (currentSession.pending) {
            TeamPendingContent(
                vm = vm,
                session = currentSession,
                syncing = syncing,
                syncError = syncError,
                snackbar = snackbar,
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else {
            TeamHomeContent(
                vm = vm,
                session = currentSession,
                jobs = jobs,
                payments = teamPayments,
                privatePayments = privatePayments,
                members = members,
                daysOff = daysOff,
                syncing = syncing,
                syncError = syncError,
                currency = settings.currency,
                snackbar = snackbar,
                onOpenCalendar = { showCalendar = true },
                onOpenCash = { showCash = true },
                ownJobIds = ownJobs.mapNotNull { item -> item.job.teamJobId?.let { it to item.job.id } }.toMap(),
                onNewJob = onNewJob,
                onEditOwnJob = onEditOwnJob,
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        }
    }
}

@Composable
private fun TeamJoinContent(
    vm: WorkLogViewModel,
    syncError: TeamError?,
    teamlessEmail: String?,
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extra = LocalWorkLogColors.current
    var teamName by rememberSaveable { mutableStateOf("") }
    var ownerName by rememberSaveable { mutableStateOf("") }
    var inviteCode by rememberSaveable { mutableStateOf("") }
    var memberName by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var showDeleteAccount by remember { mutableStateOf(false) }

    fun showError(error: Throwable) {
        val text = context.getString(teamErrorRes((error as? TeamException)?.error ?: TeamError.NETWORK))
        scope.launch { snackbar.showSnackbar(text) }
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionCard {
                Text(stringResource(R.string.team_intro_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.team_intro_desc), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
            }
        }
        // Read this before creating or joining a team: what leaves the phone and where it goes.
        item { TeamPrivacyNoticeCard() }
        if (syncError != null) {
            item {
                SectionCard {
                    Text(
                        text = stringResource(
                            if (syncError == TeamError.UNAUTHORIZED) R.string.team_sync_unauthorized else teamErrorRes(syncError),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        item {
            SectionCard {
                Text(stringResource(R.string.team_join_with_code), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.team_join_hint), style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_invite_code),
                    value = inviteCode,
                    onValueChange = { inviteCode = it.uppercase() },
                    enabled = !busy,
                )
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_your_name),
                    value = memberName,
                    onValueChange = { memberName = it },
                    enabled = !busy,
                )
                Spacer(Modifier.height(10.dp))
                PrimaryButton(
                    text = if (busy) stringResource(R.string.team_working) else stringResource(R.string.team_join_button),
                    onClick = {
                        if (busy) return@PrimaryButton
                        busy = true
                        scope.launch {
                            val result = vm.joinTeam(inviteCode, memberName)
                            if (result.isFailure) showError(result.exceptionOrNull()!!)
                            busy = false
                        }
                    },
                    enabled = !busy && inviteCode.isNotBlank() && memberName.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        item {
            SectionCard {
                Text(stringResource(R.string.team_create_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_create_name),
                    value = teamName,
                    onValueChange = { teamName = it },
                    enabled = !busy,
                )
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_your_name),
                    value = ownerName,
                    onValueChange = { ownerName = it },
                    enabled = !busy,
                )
                Spacer(Modifier.height(10.dp))
                SecondaryButton(
                    text = if (busy) stringResource(R.string.team_working) else stringResource(R.string.team_create_button),
                    onClick = {
                        if (busy) return@SecondaryButton
                        busy = true
                        scope.launch {
                            val result = vm.createTeam(teamName, ownerName)
                            if (result.isFailure) showError(result.exceptionOrNull()!!)
                            busy = false
                        }
                    },
                    enabled = !busy && teamName.isNotBlank() && ownerName.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        item { TeamSignInCard(vm = vm, session = null, snackbar = snackbar) }
        // A signed-in email account without a team can still delete the account and sign-in.
        if (teamlessEmail != null) {
            item {
                SectionCard {
                    Text(
                        text = stringResource(R.string.team_account_teamless_title, teamlessEmail),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.team_account_delete_teamless_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.secondaryText,
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { showDeleteAccount = true }) {
                        Text(stringResource(R.string.team_account_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    if (showDeleteAccount && teamlessEmail != null) {
        DeleteTeamlessAccountDialog(vm = vm, email = teamlessEmail, onDismiss = { showDeleteAccount = false })
    }
}

/** Shown after a worker asked to join: the owner must accept the request first. */
@Composable
private fun TeamPendingContent(
    vm: WorkLogViewModel,
    session: TeamSession,
    syncing: Boolean,
    syncError: TeamError?,
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extra = LocalWorkLogColors.current
    var confirmCancel by remember { mutableStateOf(false) }
    var showDeleteAccount by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionCard {
                Text(
                    text = stringResource(R.string.team_pending_heading),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (session.teamName.isBlank()) {
                        stringResource(R.string.team_pending_message_generic)
                    } else {
                        stringResource(R.string.team_pending_message, session.teamName)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = extra.secondaryText,
                )
                Spacer(Modifier.height(12.dp))
                PrimaryButton(
                    text = if (syncing) stringResource(R.string.team_pending_checking) else stringResource(R.string.team_pending_check),
                    onClick = { scope.launch { vm.syncTeam() } },
                    enabled = !syncing,
                    loading = syncing,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                SecondaryButton(
                    text = stringResource(R.string.team_pending_cancel),
                    onClick = { confirmCancel = true },
                    enabled = !syncing,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = { showDeleteAccount = true },
                    enabled = !syncing,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.team_account_delete), color = MaterialTheme.colorScheme.error) }
                if (syncError != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(
                            when (syncError) {
                                TeamError.NETWORK, TeamError.SERVER -> R.string.team_pending_offline
                                else -> teamErrorRes(syncError)
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }

    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text(stringResource(R.string.team_pending_cancel_title)) },
            text = { Text(stringResource(R.string.team_pending_cancel_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmCancel = false
                    scope.launch {
                        val result = vm.leaveTeam()
                        if (result.isFailure) {
                            snackbar.showSnackbar(
                                context.getString(teamErrorRes((result.exceptionOrNull() as? TeamException)?.error ?: TeamError.NETWORK)),
                            )
                        }
                    }
                }) { Text(stringResource(R.string.team_pending_cancel), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancel = false }) { Text(stringResource(R.string.team_cancel)) }
            },
        )
    }

    if (showDeleteAccount) {
        DeleteTeamAccountDialog(vm = vm, session = session, onDismiss = { showDeleteAccount = false })
    }
}

@Composable
private fun TeamHomeContent(
    vm: WorkLogViewModel,
    session: TeamSession,
    jobs: List<TeamJobItem>,
    payments: List<com.worklog.app.data.database.TeamPaymentEntity>,
    privatePayments: List<com.worklog.app.data.database.PaymentEntity>,
    members: List<TeamMemberDto>,
    daysOff: List<TeamDayOffEntity>,
    syncing: Boolean,
    syncError: TeamError?,
    currency: String,
    snackbar: SnackbarHostState,
    onOpenCalendar: () -> Unit,
    onOpenCash: () -> Unit,
    ownJobIds: Map<String, Long>,
    onNewJob: () -> Unit,
    onEditOwnJob: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]

    var jobForm by remember { mutableStateOf<TeamJobFormState?>(null) }
    var jobToDelete by remember { mutableStateOf<TeamJobEntity?>(null) }
    var entryForm by remember { mutableStateOf<TeamEntryFormState?>(null) }
    var entryToDelete by remember { mutableStateOf<TeamWorkEntryEntity?>(null) }
    var memberToRemove by remember { mutableStateOf<TeamMemberDto?>(null) }
    var confirmRotate by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var confirmDeleteTeam by remember { mutableStateOf(false) }
    var showDeleteAccount by remember { mutableStateOf(false) }

    fun showError(error: Throwable) {
        val text = context.getString(teamErrorRes((error as? TeamException)?.error ?: TeamError.NETWORK))
        scope.launch { snackbar.showSnackbar(text) }
    }

    fun canEdit(authorId: String): Boolean = session.isOwner || authorId == session.memberId
    val memberList = members.ifEmpty {
        listOf(TeamMemberDto(session.memberId, session.memberName, session.role))
    }
    // People who asked to join are listed separately until the owner accepts them.
    val activeMembers = memberList.filter { it.status != TeamMemberStatus.PENDING }
    val pendingMembers = memberList.filter { it.status == TeamMemberStatus.PENDING }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionCard {
                Text(session.teamName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.team_you,
                        session.memberName,
                        stringResource(if (session.isOwner) R.string.team_role_owner else R.string.team_role_member),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = extra.secondaryText,
                )
                if (session.isOwner) {
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.team_invite_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(stringResource(R.string.team_invite_desc), style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                    Spacer(Modifier.height(8.dp))
                    Text(session.inviteCode, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SecondaryButton(
                            text = stringResource(R.string.team_copy_code),
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("invite", session.inviteCode))
                                scope.launch { snackbar.showSnackbar(context.getString(R.string.team_code_copied)) }
                            },
                            modifier = Modifier.weight(1f),
                        )
                        SecondaryButton(
                            text = stringResource(R.string.team_rotate_code),
                            onClick = { confirmRotate = true },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    PrimaryButton(
                        text = if (syncing) stringResource(R.string.team_syncing) else stringResource(R.string.team_sync_now),
                        onClick = { scope.launch { vm.syncTeam() } },
                        enabled = !syncing,
                        loading = syncing,
                        modifier = Modifier.weight(1f),
                    )
                    if (!session.isOwner) {
                        DangerButton(
                            text = stringResource(R.string.team_leave),
                            onClick = { confirmLeave = true },
                            enabled = !syncing,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (syncError != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(
                            when (syncError) {
                                TeamError.NETWORK, TeamError.SERVER -> R.string.team_sync_offline
                                TeamError.UNAUTHORIZED -> R.string.team_sync_unauthorized
                                else -> teamErrorRes(syncError)
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        if (session.isOwner) {
            item {
                SecondaryButton(
                    text = stringResource(R.string.team_cash_open),
                    onClick = onOpenCash,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item { SectionHeading(text = stringResource(R.string.team_members_title)) }
        item {
            SectionCard {
                activeMembers.forEachIndexed { index, member ->
                    if (index > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text(member.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = stringResource(if (member.role == "owner") R.string.team_role_owner else R.string.team_role_member),
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.secondaryText,
                            )
                        }
                        if (session.isOwner && member.id != session.memberId) {
                            TextButton(onClick = { memberToRemove = member }) {
                                Text(stringResource(R.string.team_remove_member), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }

        if (session.isOwner && pendingMembers.isNotEmpty()) {
            item { SectionHeading(text = stringResource(R.string.team_requests_title)) }
            item {
                SectionCard {
                    Text(
                        text = stringResource(R.string.team_requests_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.secondaryText,
                    )
                    pendingMembers.forEachIndexed { index, member ->
                        if (index > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(member.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    text = stringResource(R.string.team_role_member),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extra.secondaryText,
                                )
                            }
                            TextButton(onClick = {
                                scope.launch {
                                    val result = vm.acceptTeamMember(member.id)
                                    if (result.isFailure) showError(result.exceptionOrNull()!!)
                                }
                            }) { Text(stringResource(R.string.team_accept)) }
                            TextButton(onClick = {
                                scope.launch {
                                    val result = vm.declineTeamMember(member.id)
                                    if (result.isFailure) showError(result.exceptionOrNull()!!)
                                }
                            }) { Text(stringResource(R.string.team_decline), color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                SectionHeading(
                    text = stringResource(R.string.team_jobs_title),
                    modifier = Modifier.weight(1f),
                    actionLabel = if (session.isOwner) stringResource(R.string.team_calendar_title) else null,
                    onAction = if (session.isOwner) onOpenCalendar else null,
                )
            }
        }
        if (jobs.isEmpty()) {
            item {
                SectionCard {
                    Text(stringResource(R.string.team_jobs_empty), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                    if (session.isOwner) {
                        Spacer(Modifier.height(10.dp))
                        PrimaryButton(
                            text = stringResource(R.string.team_add_job),
                            onClick = onNewJob,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        } else {
            if (session.isOwner) {
                item {
                    PrimaryButton(
                        text = stringResource(R.string.team_add_job),
                        onClick = onNewJob,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            val memberNames = activeMembers.associate { it.id to it.name }
            items(jobs, key = { it.job.id }) { item ->
                val job = item.job
                SectionCard {
                    Text(job.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    TeamJobInfoRows(job, job.currency, memberNames)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.team_total_hours) + ": " +
                            stringResource(R.string.team_hours_value, formatNumber(item.totalMinutes / 60.0, locale)) +
                            " · " + stringResource(R.string.team_total_expenses) + ": " +
                            formatMoney(item.totalExpenseMinor, job.currency, locale),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    if (item.entries.isEmpty()) {
                        Text(stringResource(R.string.team_work_empty), style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                    } else {
                        item.entries.forEach { entry ->
                            val expense = formatMoney(entry.expenseMinor, job.currency, locale)
                            val line = if (entry.expenseMinor > 0) {
                                stringResource(
                                    R.string.team_work_by_with_expense,
                                    entry.memberName,
                                    formatNumber(entry.minutes / 60.0, locale),
                                    expense,
                                )
                            } else {
                                stringResource(
                                    R.string.team_work_by,
                                    entry.memberName,
                                    formatNumber(entry.minutes / 60.0, locale),
                                )
                            }
                            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.weight(1f)) {
                                        Text(line, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            text = formatDate(entry.workDate, DateFormatOption.SYSTEM, locale) +
                                                if (entry.note.isNotBlank()) " · ${entry.note}" else "",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = extra.secondaryText,
                                        )
                                    }
                                    if (canEdit(entry.memberId)) {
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
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SecondaryButton(
                            text = stringResource(R.string.team_add_work),
                            onClick = { entryForm = TeamEntryFormState(jobId = job.id) },
                            modifier = Modifier.weight(1f),
                        )
                        if (session.isOwner) {
                            SecondaryButton(
                                text = stringResource(R.string.team_edit_job),
                                onClick = {
                                    val ownId = ownJobIds[job.id]
                                    if (ownId != null) onEditOwnJob(ownId) else jobForm = TeamJobFormState(
                                        id = job.id,
                                        title = job.title,
                                        description = job.description,
                                        address = job.address,
                                        workDate = job.workDate,
                                        startText = if (job.startMinute >= 0) formatClock(job.startMinute) else "",
                                        endText = if (job.endMinute >= 0) formatClock(job.endMinute) else "",
                                        contactName = job.contactName,
                                        contactPhone = job.contactPhone,
                                        amountText = if (job.amountToCollectMinor > 0) moneyToInput(job.amountToCollectMinor) else "",
                                        assignedUids = job.assignedList().toSet(),
                                        status = job.status,
                                    )
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    // A job from the Jobs screen is deleted there, together with its own record.
                    if (session.isOwner && job.id !in ownJobIds) {
                        Spacer(Modifier.height(6.dp))
                        DangerButton(
                            text = stringResource(R.string.team_delete_job),
                            onClick = { jobToDelete = job },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        item { TeamSignInCard(vm = vm, session = session, snackbar = snackbar) }
        item { TeamPrivacyNoticeCard() }
        if (session.isOwner) {
            item {
                SectionCard {
                    DangerButton(
                        text = stringResource(R.string.team_delete_team),
                        onClick = { confirmDeleteTeam = true },
                        enabled = !syncing,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        item {
            SectionCard {
                DangerButton(
                    text = stringResource(
                        if (session.isOwner) R.string.team_account_delete_owner else R.string.team_account_delete,
                    ),
                    onClick = { showDeleteAccount = true },
                    enabled = !syncing,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(
                        if (session.isOwner) R.string.team_account_delete_owner_hint else R.string.team_account_delete_hint,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.secondaryText,
                )
            }
        }
    }

    if (confirmDeleteTeam) {
        AlertDialog(
            onDismissRequest = { confirmDeleteTeam = false },
            title = { Text(stringResource(R.string.team_delete_team_confirm_title)) },
            text = { Text(stringResource(R.string.team_delete_team_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteTeam = false
                    scope.launch {
                        val result = vm.deleteTeam()
                        if (result.isFailure) showError(result.exceptionOrNull()!!)
                    }
                }) { Text(stringResource(R.string.team_delete_team), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteTeam = false }) { Text(stringResource(R.string.team_cancel)) }
            },
        )
    }

    jobForm?.let { form ->
        TeamJobDialog(
            state = form,
            currency = currency,
            members = activeMembers,
            daysOff = daysOff,
            allJobs = jobs.map { it.job },
            onDismiss = { jobForm = null },
            onSave = { draft ->
                scope.launch {
                    val result = vm.saveTeamJob(
                        form.id, draft.title, draft.description, draft.address, draft.workDate, currency,
                        assignedUids = draft.assignedUids,
                        startMinute = draft.startMinute,
                        endMinute = draft.endMinute,
                        contactName = draft.contactName,
                        contactPhone = draft.contactPhone,
                        amountToCollectMinor = draft.amountToCollectMinor,
                        status = draft.status,
                    )
                    if (result.isSuccess) jobForm = null else showError(result.exceptionOrNull()!!)
                }
            },
        )
    }

    jobToDelete?.let { job ->
        AlertDialog(
            onDismissRequest = { jobToDelete = null },
            title = { Text(stringResource(R.string.team_delete_job_confirm_title)) },
            text = { Text(stringResource(R.string.team_delete_job_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    jobToDelete = null
                    scope.launch {
                        val result = vm.deleteTeamJob(job.id)
                        if (result.isFailure) showError(result.exceptionOrNull()!!)
                    }
                }) { Text(stringResource(R.string.team_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { jobToDelete = null }) { Text(stringResource(R.string.team_cancel)) }
            },
        )
    }

    entryForm?.let { form ->
        val job = jobs.firstOrNull { it.job.id == form.jobId }?.job
        TeamEntryDialog(
            state = form,
            currency = job?.currency ?: currency,
            onDismiss = { entryForm = null },
            onSave = { workDate, minutes, expenseMinor, note ->
                scope.launch {
                    val result = vm.saveTeamEntry(form.id, form.jobId, workDate, minutes, expenseMinor, note)
                    if (result.isSuccess) entryForm = null else showError(result.exceptionOrNull()!!)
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
                        if (result.isFailure) showError(result.exceptionOrNull()!!)
                    }
                }) { Text(stringResource(R.string.team_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { entryToDelete = null }) { Text(stringResource(R.string.team_cancel)) }
            },
        )
    }

    memberToRemove?.let { member ->
        val cashWarnings = outstandingCashByCurrency(payments, member.id).map { (currency, amount) ->
            stringResource(
                R.string.team_remove_warning_cash,
                member.name,
                formatMoney(amount, currency, locale),
            )
        }
        AlertDialog(
            onDismissRequest = { memberToRemove = null },
            title = { Text(stringResource(R.string.team_remove_member_confirm_title, member.name)) },
            text = {
                Column {
                    cashWarnings.forEach { warning ->
                        Text(warning, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(stringResource(R.string.team_remove_member_confirm_message))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    memberToRemove = null
                    scope.launch {
                        val result = vm.removeTeamMember(member.id)
                        if (result.isFailure) showError(result.exceptionOrNull()!!)
                    }
                }) { Text(stringResource(R.string.team_remove_member), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { memberToRemove = null }) { Text(stringResource(R.string.team_cancel)) }
            },
        )
    }

    if (confirmRotate) {
        AlertDialog(
            onDismissRequest = { confirmRotate = false },
            title = { Text(stringResource(R.string.team_rotate_confirm_title)) },
            text = { Text(stringResource(R.string.team_rotate_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRotate = false
                    scope.launch {
                        val result = vm.rotateTeamInvite()
                        if (result.isFailure) showError(result.exceptionOrNull()!!)
                    }
                }) { Text(stringResource(R.string.team_rotate_code)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRotate = false }) { Text(stringResource(R.string.team_cancel)) }
            },
        )
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.team_leave_confirm_title)) },
            text = { Text(stringResource(R.string.team_leave_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmLeave = false
                    scope.launch {
                        val result = vm.leaveTeam()
                        if (result.isFailure) showError(result.exceptionOrNull()!!)
                    }
                }) { Text(stringResource(R.string.team_leave), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.team_cancel)) }
            },
        )
    }

    if (showDeleteAccount) {
        DeleteTeamAccountDialog(vm = vm, session = session, onDismiss = { showDeleteAccount = false })
    }
}

private data class TeamJobDraft(
    val title: String,
    val description: String,
    val address: String,
    val workDate: Long,
    val startMinute: Int,
    val endMinute: Int,
    val contactName: String,
    val contactPhone: String,
    val amountToCollectMinor: Long,
    val assignedUids: List<String>,
    val status: String,
)

@Composable
private fun TeamJobDialog(
    state: TeamJobFormState,
    currency: String,
    members: List<TeamMemberDto>,
    daysOff: List<TeamDayOffEntity>,
    allJobs: List<TeamJobEntity>,
    onDismiss: () -> Unit,
    onSave: (TeamJobDraft) -> Unit,
) {
    var title by remember(state) { mutableStateOf(state.title) }
    var description by remember(state) { mutableStateOf(state.description) }
    var address by remember(state) { mutableStateOf(state.address) }
    var workDate by remember(state) { mutableStateOf(state.workDate) }
    var startText by remember(state) { mutableStateOf(state.startText) }
    var endText by remember(state) { mutableStateOf(state.endText) }
    var contactName by remember(state) { mutableStateOf(state.contactName) }
    var contactPhone by remember(state) { mutableStateOf(state.contactPhone) }
    var amountText by remember(state) { mutableStateOf(state.amountText) }
    var assigned by remember(state) { mutableStateOf(state.assignedUids) }
    var status by remember(state) { mutableStateOf(state.status) }
    val context = LocalContext.current
    val extra = LocalWorkLogColors.current
    var error by remember(state) { mutableStateOf<String?>(null) }
    val workers = members.filter { it.role != "owner" }
    val startMinute = parseClock(startText) ?: -1
    val endMinute = parseClock(endText) ?: -1
    val overlapNames = if (parseClock(startText) != null && parseClock(endText) != null) {
        overlappingWorkerNames(state.id, workDate, startMinute, endMinute, status, assigned.toList(), allJobs, members)
    } else {
        emptyList()
    }
    val offNames = if (status == TeamJobStatus.CANCELLED) {
        emptyList()
    } else {
        offWorkerNames(workDate, assigned.toList(), daysOff, members)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (state.id == null) R.string.team_add_job else R.string.team_edit_job,
                ),
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AppTextField(
                    label = stringResource(R.string.team_job_title),
                    value = title,
                    onValueChange = { title = it; error = null },
                    isError = error != null,
                    supportingText = error,
                )
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_job_description),
                    value = description,
                    onValueChange = { description = it },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_job_address),
                    value = address,
                    onValueChange = { address = it },
                )
                Spacer(Modifier.height(8.dp))
                AppDateField(
                    label = stringResource(R.string.team_job_date),
                    epochDay = workDate,
                    onDateSelected = { workDate = it },
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    AppTextField(
                        label = stringResource(R.string.team_job_start_time),
                        value = startText,
                        onValueChange = { startText = it; error = null },
                        placeholder = stringResource(R.string.team_job_time_hint),
                        modifier = Modifier.weight(1f),
                    )
                    AppTextField(
                        label = stringResource(R.string.team_job_end_time),
                        value = endText,
                        onValueChange = { endText = it; error = null },
                        placeholder = stringResource(R.string.team_job_time_hint),
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_job_contact_name),
                    value = contactName,
                    onValueChange = { contactName = it; error = null },
                )
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_job_contact_phone),
                    value = contactPhone,
                    onValueChange = { contactPhone = it; error = null },
                    keyboardType = KeyboardType.Phone,
                )
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_job_amount_collect, currency),
                    value = amountText,
                    onValueChange = { amountText = it; error = null },
                    keyboardType = KeyboardType.Decimal,
                )
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.team_job_assigned), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                if (workers.isEmpty()) {
                    Text(stringResource(R.string.team_job_assigned_none), style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                } else {
                    workers.forEach { member ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            ChoiceChip(
                                label = member.name,
                                selected = member.id in assigned,
                                onClick = {
                                    assigned = if (member.id in assigned) assigned - member.id else assigned + member.id
                                },
                            )
                        }
                    }
                }
                if (overlapNames.any { it.isNotBlank() }) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.team_job_overlap_warning, overlapNames.filter { it.isNotBlank() }.joinToString(", ")),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (overlapNames.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.team_job_overlap_warning_generic),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (offNames.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.team_job_dayoff_warning, offNames.joinToString(", ")),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.team_job_status), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TeamJobStatus.ALL.chunked(2).forEach { rowStatuses ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            rowStatuses.forEach { option ->
                                ChoiceChip(
                                    label = stringResource(teamStatusLabel(option)),
                                    selected = status == option,
                                    onClick = { status = option; error = null },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (title.isBlank()) {
                    error = context.getString(R.string.team_editor_hint_job)
                    return@TextButton
                }
                val start = parseClock(startText)
                val end = parseClock(endText)
                if (start == null || end == null) {
                    error = context.getString(R.string.team_job_invalid_time)
                    return@TextButton
                }
                if (start >= 0 && end >= 0 && end < start) {
                    error = context.getString(R.string.team_job_invalid_range)
                    return@TextButton
                }
                val amount = if (amountText.isBlank()) 0L else parseMoneyToMinor(amountText)
                if (amount == null || amount < 0 || amount > com.worklog.app.team.FirebaseTeamApi.MAX_AMOUNT_MINOR) {
                    error = context.getString(R.string.team_job_invalid_amount)
                    return@TextButton
                }
                if (contactName.trim().length > 80 || contactPhone.trim().length > 40) {
                    error = context.getString(R.string.team_job_invalid_contact)
                    return@TextButton
                }
                onSave(
                    TeamJobDraft(
                        title = title,
                        description = description,
                        address = address,
                        workDate = workDate,
                        startMinute = start,
                        endMinute = end,
                        contactName = contactName,
                        contactPhone = contactPhone,
                        amountToCollectMinor = amount,
                        assignedUids = assigned.toList(),
                        status = status,
                    ),
                )
            }) { Text(stringResource(R.string.team_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.team_cancel)) }
        },
    )
}

@Composable
internal fun TeamEntryDialog(
    state: TeamEntryFormState,
    currency: String,
    onDismiss: () -> Unit,
    onSave: (workDate: Long, minutes: Int, expenseMinor: Long, note: String) -> Unit,
) {
    var workDate by remember(state) { mutableStateOf(state.workDate) }
    var hoursText by remember(state) { mutableStateOf(state.hoursText) }
    var expenseText by remember(state) { mutableStateOf(state.expenseText) }
    var note by remember(state) { mutableStateOf(state.note) }
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    var error by remember(state) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (state.id == null) R.string.team_add_work else R.string.team_edit_work))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AppDateField(
                    label = stringResource(R.string.team_work_date),
                    epochDay = workDate,
                    onDateSelected = { workDate = it },
                )
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_work_hours),
                    value = hoursText,
                    onValueChange = { hoursText = it; error = null },
                    keyboardType = KeyboardType.Decimal,
                    isError = error != null,
                    supportingText = error,
                )
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_work_expense, currency),
                    value = expenseText,
                    onValueChange = { expenseText = it; error = null },
                    keyboardType = KeyboardType.Decimal,
                    isError = error != null,
                )
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_work_note),
                    value = note,
                    onValueChange = { note = it },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = formatMoney(parseMoneyToMinor(expenseText).takeIf { expenseText.isNotBlank() } ?: 0L, currency, locale),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalWorkLogColors.current.secondaryText,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val hours = if (hoursText.isBlank()) BigDecimal.ZERO else parseHours(hoursText)
                if (hours == null) {
                    error = context.getString(R.string.team_editor_invalid_hours)
                    return@TextButton
                }
                val minutes = hours.multiply(BigDecimal(60)).setScale(0, RoundingMode.HALF_UP).toInt()
                if (minutes > 24 * 60) {
                    error = context.getString(R.string.team_editor_invalid_hours)
                    return@TextButton
                }
                val expense = if (expenseText.isBlank()) 0L else parseMoneyToMinor(expenseText)
                if (expense == null) {
                    error = context.getString(R.string.team_editor_invalid_expense)
                    return@TextButton
                }
                if (minutes == 0 && expense == 0L) {
                    error = context.getString(R.string.team_editor_invalid_hours)
                    return@TextButton
                }
                if (workDate < 0 || workDate > 3_000_000) {
                    error = context.getString(R.string.team_editor_invalid_date)
                    return@TextButton
                }
                onSave(workDate, minutes, expense, note)
            }) { Text(stringResource(R.string.team_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.team_cancel)) }
        },
    )
}

/**
 * Deletes the team account after a confirmation. A linked email account must enter its password
 * (checked by the server before any data changes). A worker keeps the team; an owner deletes it.
 */
@Composable
internal fun DeleteTeamAccountDialog(
    vm: WorkLogViewModel,
    session: TeamSession,
    onDismiss: () -> Unit,
) {
    val messageRes = when {
        session.pending -> R.string.team_account_delete_pending_message
        session.isOwner -> R.string.team_account_delete_owner_message
        else -> R.string.team_account_delete_member_message
    }
    val confirmRes = if (session.isOwner) R.string.team_account_delete_owner else R.string.team_account_delete
    DeleteAccountDialog(vm, session.email, messageRes, confirmRes, onDismiss)
}

/** Deletes a signed-in email account that has no team (after leaving or deleting a team). */
@Composable
internal fun DeleteTeamlessAccountDialog(
    vm: WorkLogViewModel,
    email: String,
    onDismiss: () -> Unit,
) {
    DeleteAccountDialog(
        vm = vm,
        email = email,
        messageRes = R.string.team_account_delete_teamless_message,
        confirmRes = R.string.team_account_delete,
        onDismiss = onDismiss,
    )
}

@Composable
private fun DeleteAccountDialog(
    vm: WorkLogViewModel,
    email: String,
    messageRes: Int,
    confirmRes: Int,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extra = LocalWorkLogColors.current
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val needsPassword = email.isNotBlank()

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.team_account_delete_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(messageRes), style = MaterialTheme.typography.bodyMedium)
                if (needsPassword) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.team_account_delete_password_hint, email),
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.secondaryText,
                    )
                    Spacer(Modifier.height(6.dp))
                    AppTextField(
                        label = stringResource(R.string.team_account_delete_password),
                        value = password,
                        onValueChange = { password = it; error = null },
                        keyboardType = KeyboardType.Password,
                        enabled = !busy,
                        isError = error != null,
                    )
                }
                error?.let { text ->
                    Spacer(Modifier.height(6.dp))
                    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    if (busy) return@TextButton
                    if (needsPassword && password.isEmpty()) {
                        error = context.getString(R.string.team_account_delete_password_required)
                        return@TextButton
                    }
                    busy = true
                    error = null
                    scope.launch {
                        val result = vm.deleteTeamAccount(if (needsPassword) password else null)
                        busy = false
                        if (result.isFailure) {
                            error = context.getString(
                                teamErrorRes((result.exceptionOrNull() as? TeamException)?.error ?: TeamError.NETWORK),
                            )
                        } else {
                            onDismiss()
                        }
                    }
                },
            ) {
                Text(
                    text = stringResource(if (busy) R.string.team_working else confirmRes),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(R.string.team_cancel)) }
        },
    )
}

/** Short notice about team data in Firebase. Shown before joining or creating and in Team. */
@Composable
internal fun TeamPrivacyNoticeCard(modifier: Modifier = Modifier) {
    val extra = LocalWorkLogColors.current
    val uriHandler = LocalUriHandler.current
    SectionCard(modifier = modifier) {
        Text(
            text = stringResource(R.string.team_privacy_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.team_privacy_notice),
            style = MaterialTheme.typography.bodySmall,
            color = extra.secondaryText,
        )
        Spacer(Modifier.height(4.dp))
        TextButton(
            onClick = { runCatching { uriHandler.openUri(PRIVACY_POLICY_URL) } },
            contentPadding = PaddingValues(0.dp),
        ) { Text(stringResource(R.string.settings_privacy_policy)) }
    }
}

internal fun teamErrorRes(error: TeamError): Int = when (error) {
    TeamError.INVALID_INPUT -> R.string.team_error_invalid_input
    TeamError.INVITE_INVALID -> R.string.team_error_invite_invalid
    TeamError.UNAUTHORIZED -> R.string.team_error_unauthorized
    TeamError.FORBIDDEN -> R.string.team_error_forbidden
    TeamError.NOT_FOUND -> R.string.team_error_not_found
    TeamError.OWNER_CANNOT_LEAVE -> R.string.team_error_owner_cannot_leave
    TeamError.TEAM_FULL -> R.string.team_error_team_full
    TeamError.NETWORK -> R.string.team_error_network
    TeamError.SERVER -> R.string.team_error_server
    TeamError.EMAIL_IN_USE -> R.string.team_error_email_in_use
    TeamError.BAD_CREDENTIALS -> R.string.team_error_bad_credentials
    TeamError.NO_TEAM -> R.string.team_error_no_team
    TeamError.REQUEST_DECLINED -> R.string.team_error_request_declined
    TeamError.DELETE_REFUSED -> R.string.team_error_delete_refused
}
