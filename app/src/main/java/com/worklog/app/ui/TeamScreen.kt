package com.worklog.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.BuildConfig
import com.worklog.app.R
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
import com.worklog.app.team.TeamMemberDto
import com.worklog.app.team.TeamSession
import com.worklog.app.ui.components.AppDateField
import com.worklog.app.ui.components.AppTextField
import com.worklog.app.ui.components.AppTopBar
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
)

private data class TeamEntryFormState(
    val id: String? = null,
    val jobId: String,
    val workDate: Long = todayEpochDay(),
    val hoursText: String = "",
    val expenseText: String = "",
    val note: String = "",
)

@Composable
fun TeamScreen(vm: WorkLogViewModel, onBack: () -> Unit) {
    val session by vm.teamSession.collectAsStateWithLifecycle()
    val jobs by vm.teamJobs.collectAsStateWithLifecycle()
    val members by vm.teamMembers.collectAsStateWithLifecycle()
    val syncing by vm.teamSyncing.collectAsStateWithLifecycle()
    val syncError by vm.teamSyncError.collectAsStateWithLifecycle()
    val savedUrl by vm.teamServerUrl.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val extra = LocalWorkLogColors.current

    LaunchedEffect(session?.teamId) {
        if (session == null) return@LaunchedEffect
        // Pull at once on open, then keep the open Team screen close to live.
        vm.syncTeam()
        while (isActive) {
            delay(20_000)
            vm.syncTeam(silent = true)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { AppTopBar(title = stringResource(R.string.team_title), onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (session == null) {
            TeamJoinContent(
                vm = vm,
                savedUrl = savedUrl,
                syncError = syncError,
                snackbar = snackbar,
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        } else {
            TeamHomeContent(
                vm = vm,
                session = session!!,
                jobs = jobs,
                members = members,
                syncing = syncing,
                syncError = syncError,
                currency = settings.currency,
                snackbar = snackbar,
                modifier = Modifier.fillMaxSize().padding(padding),
            )
        }
    }
}

@Composable
private fun TeamJoinContent(
    vm: WorkLogViewModel,
    savedUrl: String,
    syncError: TeamError?,
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extra = LocalWorkLogColors.current
    var serverUrl by rememberSaveable { mutableStateOf("") }
    var serverUrlEdited by rememberSaveable { mutableStateOf(false) }
    var teamName by rememberSaveable { mutableStateOf("") }
    var ownerName by rememberSaveable { mutableStateOf("") }
    var inviteCode by rememberSaveable { mutableStateOf("") }
    var memberName by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(savedUrl) {
        if (!serverUrlEdited) serverUrl = savedUrl.ifBlank { BuildConfig.TEAM_SERVER_URL }
    }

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
                AppTextField(
                    label = stringResource(R.string.team_server_url),
                    value = serverUrl,
                    onValueChange = { serverUrl = it; serverUrlEdited = true },
                    keyboardType = KeyboardType.Uri,
                    supportingText = stringResource(R.string.team_server_url_hint),
                    enabled = !busy,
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
                PrimaryButton(
                    text = if (busy) stringResource(R.string.team_working) else stringResource(R.string.team_create_button),
                    onClick = {
                        if (busy) return@PrimaryButton
                        busy = true
                        scope.launch {
                            val result = vm.createTeam(serverUrl, teamName, ownerName)
                            if (result.isFailure) showError(result.exceptionOrNull()!!)
                            busy = false
                        }
                    },
                    enabled = !busy && teamName.isNotBlank() && ownerName.isNotBlank(),
                    loading = busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        item {
            SectionCard {
                Text(stringResource(R.string.team_join_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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
                SecondaryButton(
                    text = if (busy) stringResource(R.string.team_working) else stringResource(R.string.team_join_button),
                    onClick = {
                        if (busy) return@SecondaryButton
                        busy = true
                        scope.launch {
                            val result = vm.joinTeam(serverUrl, inviteCode, memberName)
                            if (result.isFailure) showError(result.exceptionOrNull()!!)
                            busy = false
                        }
                    },
                    enabled = !busy && inviteCode.isNotBlank() && memberName.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun TeamHomeContent(
    vm: WorkLogViewModel,
    session: TeamSession,
    jobs: List<TeamJobItem>,
    members: List<TeamMemberDto>,
    syncing: Boolean,
    syncError: TeamError?,
    currency: String,
    snackbar: SnackbarHostState,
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

    fun showError(error: Throwable) {
        val text = context.getString(teamErrorRes((error as? TeamException)?.error ?: TeamError.NETWORK))
        scope.launch { snackbar.showSnackbar(text) }
    }

    fun canEdit(authorId: String): Boolean = session.isOwner || authorId == session.memberId
    val memberList = members.ifEmpty {
        listOf(TeamMemberDto(session.memberId, session.memberName, session.role))
    }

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
                    if (session.isOwner) {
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

        item { SectionHeading(text = stringResource(R.string.team_members_title)) }
        item {
            SectionCard {
                memberList.forEachIndexed { index, member ->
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

        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                SectionHeading(text = stringResource(R.string.team_jobs_title), modifier = Modifier.weight(1f))
            }
        }
        if (jobs.isEmpty()) {
            item {
                SectionCard {
                    Text(stringResource(R.string.team_jobs_empty), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                    Spacer(Modifier.height(10.dp))
                    PrimaryButton(
                        text = stringResource(R.string.team_add_job),
                        onClick = { jobForm = TeamJobFormState() },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            item {
                PrimaryButton(
                    text = stringResource(R.string.team_add_job),
                    onClick = { jobForm = TeamJobFormState() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            items(jobs, key = { it.job.id }) { item ->
                val job = item.job
                SectionCard {
                    Text(job.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = formatDate(job.workDate, DateFormatOption.SYSTEM, locale) +
                            if (job.createdByName.isNotBlank()) " · ${job.createdByName}" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.secondaryText,
                    )
                    if (job.description.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(job.description, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (job.address.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(job.address, style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                    }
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
                        if (canEdit(job.createdBy)) {
                            SecondaryButton(
                                text = stringResource(R.string.team_edit_job),
                                onClick = {
                                    jobForm = TeamJobFormState(
                                        id = job.id,
                                        title = job.title,
                                        description = job.description,
                                        address = job.address,
                                        workDate = job.workDate,
                                    )
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    if (canEdit(job.createdBy)) {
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
    }

    jobForm?.let { form ->
        TeamJobDialog(
            state = form,
            onDismiss = { jobForm = null },
            onSave = { title, description, address, workDate ->
                scope.launch {
                    val result = vm.saveTeamJob(form.id, title, description, address, workDate, currency)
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
        AlertDialog(
            onDismissRequest = { memberToRemove = null },
            title = { Text(stringResource(R.string.team_remove_member_confirm_title, member.name)) },
            text = { Text(stringResource(R.string.team_remove_member_confirm_message)) },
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
}

@Composable
private fun TeamJobDialog(
    state: TeamJobFormState,
    onDismiss: () -> Unit,
    onSave: (title: String, description: String, address: String, workDate: Long) -> Unit,
) {
    var title by remember(state) { mutableStateOf(state.title) }
    var description by remember(state) { mutableStateOf(state.description) }
    var address by remember(state) { mutableStateOf(state.address) }
    var workDate by remember(state) { mutableStateOf(state.workDate) }
    val context = LocalContext.current
    var error by remember(state) { mutableStateOf<String?>(null) }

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
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (title.isBlank()) {
                    error = context.getString(R.string.team_editor_hint_job)
                } else {
                    onSave(title, description, address, workDate)
                }
            }) { Text(stringResource(R.string.team_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.team_cancel)) }
        },
    )
}

@Composable
private fun TeamEntryDialog(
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

private fun teamErrorRes(error: TeamError): Int = when (error) {
    TeamError.INVALID_INPUT -> R.string.team_error_invalid_input
    TeamError.INVALID_SERVER_URL -> R.string.team_error_invalid_server_url
    TeamError.INVITE_INVALID -> R.string.team_error_invite_invalid
    TeamError.UNAUTHORIZED -> R.string.team_error_unauthorized
    TeamError.FORBIDDEN -> R.string.team_error_forbidden
    TeamError.NOT_FOUND -> R.string.team_error_not_found
    TeamError.OWNER_CANNOT_LEAVE -> R.string.team_error_owner_cannot_leave
    TeamError.TEAM_FULL -> R.string.team_error_team_full
    TeamError.NETWORK -> R.string.team_error_network
    TeamError.SERVER -> R.string.team_error_server
}
