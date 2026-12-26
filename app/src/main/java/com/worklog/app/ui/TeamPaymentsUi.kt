package com.worklog.app.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.worklog.app.data.database.PaymentEntity
import com.worklog.app.data.database.TeamJobEntity
import com.worklog.app.data.database.TeamPaymentEntity
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.localisation.formatDate
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.moneyToInput
import com.worklog.app.localisation.parseMoneyToMinor
import com.worklog.app.team.TeamError
import com.worklog.app.team.TeamException
import com.worklog.app.team.TeamJobStatus
import com.worklog.app.team.TeamMemberDto
import com.worklog.app.team.TeamPaymentKind
import com.worklog.app.team.TeamPaymentMethod
import com.worklog.app.team.TeamSession
import com.worklog.app.team.doneJobHasNoPayment
import com.worklog.app.team.isCashHandedOver
import com.worklog.app.team.jobAmountDiffers
import com.worklog.app.team.outstandingCashByCurrency
import com.worklog.app.ui.components.AppTextField
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.ChoiceChip
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.SectionHeading
import com.worklog.app.ui.components.BannerTone
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

// ---------------------------------------------------------------------------
// Email sign-in card (link an email to the current account, or sign in)
// ---------------------------------------------------------------------------

internal fun teamAuthErrorText(error: Throwable): Int {
    val code = (error as? TeamException)?.error ?: TeamError.NETWORK
    return when (code) {
        TeamError.EMAIL_IN_USE -> R.string.team_error_email_in_use
        TeamError.BAD_CREDENTIALS -> R.string.team_error_bad_credentials
        TeamError.NO_TEAM -> R.string.team_error_no_team
        else -> teamErrorRes(code)
    }
}

/**
 * When [session] is null this card signs in with email and password on a new phone.
 * When [session] is set it links an email and password to the existing account (same user).
 */
@Composable
internal fun TeamSignInCard(
    vm: WorkLogViewModel,
    session: TeamSession?,
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extra = LocalWorkLogColors.current
    val linking = session != null
    var email by remember(session?.memberId) { mutableStateOf("") }
    var password by remember(session?.memberId) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    SectionCard(modifier = modifier) {
        Text(stringResource(R.string.team_sign_in_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        if (linking && session.email.isNotBlank()) {
            Text(
                text = stringResource(R.string.team_sign_in_linked, session.email),
                style = MaterialTheme.typography.bodyMedium,
                color = extra.secondaryText,
            )
        } else {
            Text(
                text = if (linking) stringResource(R.string.team_sign_in_not_linked) else stringResource(R.string.team_sign_in_desc),
                style = MaterialTheme.typography.bodySmall,
                color = extra.secondaryText,
            )
            Spacer(Modifier.height(8.dp))
            AppTextField(
                label = stringResource(R.string.team_email_label),
                value = email,
                onValueChange = { email = it; localError = null },
                enabled = !busy,
                keyboardType = KeyboardType.Email,
            )
            Spacer(Modifier.height(8.dp))
            AppTextField(
                label = stringResource(R.string.team_password_label),
                value = password,
                onValueChange = { password = it; localError = null },
                enabled = !busy,
                keyboardType = KeyboardType.Password,
            )
            localError?.let { message ->
                Spacer(Modifier.height(4.dp))
                Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(10.dp))
            if (linking) {
                PrimaryButton(
                    text = stringResource(R.string.team_link_email_button),
                    onClick = {
                        if (busy) return@PrimaryButton
                        val clean = email.trim()
                        if (!clean.contains('@') || password.length < 6) {
                            localError = context.getString(R.string.team_email_invalid)
                            return@PrimaryButton
                        }
                        busy = true
                        scope.launch {
                            val result = vm.linkTeamEmail(clean, password)
                            busy = false
                            if (result.isSuccess) {
                                email = ""
                                password = ""
                                snackbar.showSnackbar(context.getString(R.string.team_email_saved))
                            } else {
                                localError = context.getString(teamAuthErrorText(result.exceptionOrNull()!!))
                            }
                        }
                    },
                    enabled = !busy && email.isNotBlank() && password.isNotBlank(),
                    loading = busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                SecondaryButton(
                    text = if (busy) stringResource(R.string.team_working) else stringResource(R.string.team_sign_in_button),
                    onClick = {
                        if (busy) return@SecondaryButton
                        val clean = email.trim()
                        if (!clean.contains('@') || password.isEmpty()) {
                            localError = context.getString(R.string.team_email_invalid)
                            return@SecondaryButton
                        }
                        busy = true
                        scope.launch {
                            val result = vm.signInTeamEmail(clean, password)
                            busy = false
                            if (result.isFailure) {
                                localError = context.getString(teamAuthErrorText(result.exceptionOrNull()!!))
                            }
                        }
                    },
                    enabled = !busy && email.isNotBlank() && password.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    onClick = {
                        val clean = email.trim()
                        if (!clean.contains('@')) {
                            localError = context.getString(R.string.team_password_reset_email_first)
                            return@TextButton
                        }
                        busy = true
                        scope.launch {
                            val result = vm.sendTeamPasswordReset(clean)
                            busy = false
                            if (result.isSuccess) {
                                snackbar.showSnackbar(context.getString(R.string.team_password_reset_sent))
                            } else {
                                localError = context.getString(teamAuthErrorText(result.exceptionOrNull()!!))
                            }
                        }
                    },
                    enabled = !busy,
                ) { Text(stringResource(R.string.team_password_forgot)) }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Payment dialogs (worker)
// ---------------------------------------------------------------------------

@Composable
internal fun TeamPaymentDialog(
    job: TeamJobEntity,
    onDismiss: () -> Unit,
    onSave: (amountMinor: Long, method: String, note: String) -> Unit,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    var amountText by remember(job.id) {
        mutableStateOf(if (job.amountToCollectMinor > 0) moneyToInput(job.amountToCollectMinor) else "")
    }
    var method by remember(job.id) { mutableStateOf(TeamPaymentMethod.CASH) }
    var note by remember(job.id) { mutableStateOf("") }
    var error by remember(job.id) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.team_payment_record)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AppTextField(
                    label = stringResource(R.string.team_payment_amount, job.currency),
                    value = amountText,
                    onValueChange = { amountText = it; error = null },
                    keyboardType = KeyboardType.Decimal,
                    isError = error != null,
                )
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.team_payment_method), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    TeamPaymentMethod.ALL.forEach { option ->
                        ChoiceChip(
                            label = stringResource(teamPaymentMethodLabel(option)),
                            selected = method == option,
                            onClick = { method = option },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_payment_note),
                    value = note,
                    onValueChange = { note = it; error = null },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
                error?.let { message ->
                    Spacer(Modifier.height(4.dp))
                    Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val amount = parseMoneyToMinor(amountText)
                if (amount == null || amount <= 0 || amount > com.worklog.app.team.FirebaseTeamApi.MAX_AMOUNT_MINOR) {
                    error = context.getString(R.string.team_payment_invalid_amount)
                    return@TextButton
                }
                if (note.trim().length > 500) {
                    error = context.getString(R.string.team_payment_invalid_note)
                    return@TextButton
                }
                onSave(amount, method, note)
            }) { Text(stringResource(R.string.team_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.team_cancel)) }
        },
    )
}

@Composable
internal fun TeamCorrectionDialog(
    original: TeamPaymentEntity,
    remainingMinor: Long,
    onDismiss: () -> Unit,
    onSave: (negativeAmountMinor: Long, note: String) -> Unit,
) {
    val context = LocalContext.current
    var amountText by remember(original.id) { mutableStateOf("") }
    var note by remember(original.id) { mutableStateOf("") }
    var error by remember(original.id) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.team_payment_correct_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.team_payment_correct_desc), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_payment_correct_amount, original.currency),
                    value = amountText,
                    onValueChange = { amountText = it; error = null },
                    keyboardType = KeyboardType.Decimal,
                    isError = error != null,
                )
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = stringResource(R.string.team_payment_note),
                    value = note,
                    onValueChange = { note = it; error = null },
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                )
                error?.let { message ->
                    Spacer(Modifier.height(4.dp))
                    Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val amount = parseMoneyToMinor(amountText)
                if (amount == null || amount <= 0 || amount > remainingMinor) {
                    error = context.getString(R.string.team_payment_invalid_amount)
                    return@TextButton
                }
                if (note.trim().length > 500) {
                    error = context.getString(R.string.team_payment_invalid_note)
                    return@TextButton
                }
                onSave(-amount, note)
            }) { Text(stringResource(R.string.team_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.team_cancel)) }
        },
    )
}

internal fun teamPaymentMethodLabel(method: String): Int = when (method) {
    TeamPaymentMethod.CARD -> R.string.team_payment_method_card
    TeamPaymentMethod.TRANSFER -> R.string.team_payment_method_transfer
    else -> R.string.team_payment_method_cash
}

/** Short line for one payment record: amount, method, time and note. */
@Composable
internal fun teamPaymentLine(payment: TeamPaymentEntity): String {
    val locale = LocalConfiguration.current.locales[0]
    val method = stringResource(teamPaymentMethodLabel(payment.method))
    val kind = if (payment.kind == TeamPaymentKind.CORRECTION) {
        stringResource(R.string.team_payment_kind_correction) + " · "
    } else {
        ""
    }
    val date = formatDate(
        Instant.ofEpochMilli(payment.paidAt).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay(),
        DateFormatOption.SYSTEM,
        locale,
    )
    val note = if (payment.note.isNotBlank()) " · ${payment.note}" else ""
    return kind + formatMoney(payment.amountMinor, payment.currency, locale) + " · " + method + " · " + date + note
}

/** Cash status line for a payment, or the method line for card and transfer. */
@Composable
internal fun teamPaymentStatusLine(payment: TeamPaymentEntity, payments: List<TeamPaymentEntity>): String = when {
    payment.method != TeamPaymentMethod.CASH -> stringResource(R.string.team_payment_non_cash, stringResource(teamPaymentMethodLabel(payment.method)))
    isCashHandedOver(payment, payments) -> stringResource(R.string.team_payment_cash_status_done)
    else -> stringResource(R.string.team_payment_cash_status_pending)
}

// ---------------------------------------------------------------------------
// Owner screen: Cash to collect
// ---------------------------------------------------------------------------

@Composable
internal fun CashToCollectScreen(
    payments: List<TeamPaymentEntity>,
    jobs: List<TeamJobEntity>,
    members: List<TeamMemberDto>,
    privatePayments: List<PaymentEntity>,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onMarkHandedOver: (TeamPaymentEntity) -> Unit,
    onLink: (TeamPaymentEntity, Long?) -> Unit,
) {
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val jobsById = jobs.associateBy { it.id }
    BackHandler(onBack = onBack)
    var linkTarget by remember { mutableStateOf<TeamPaymentEntity?>(null) }
    val workerIds = members.filter { it.role != "owner" }.map { it.id } +
        payments.map { it.workerUid }.distinct().filter { uid -> members.none { it.id == uid } }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { AppTopBar(title = stringResource(R.string.team_cash_title), onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (payments.isEmpty()) {
                item {
                    SectionCard {
                        Text(stringResource(R.string.team_cash_no_payments), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                    }
                }
            }
            item { SectionHeading(text = stringResource(R.string.team_members_title)) }
            items(workerIds, key = { "worker-$it" }) { uid ->
                val name = members.firstOrNull { it.id == uid }?.name
                    ?: payments.firstOrNull { it.workerUid == uid }?.workerName.orEmpty()
                val mine = payments.filter { it.workerUid == uid }
                if (mine.isNotEmpty()) {
                    val outstanding = outstandingCashByCurrency(payments, uid)
                    SectionCard {
                        Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        if (outstanding.isEmpty()) {
                            Text(stringResource(R.string.team_cash_handed), style = MaterialTheme.typography.bodySmall, color = extra.secondaryText)
                        } else {
                            outstanding.forEach { (currency, amount) ->
                                Text(
                                    text = stringResource(R.string.team_cash_worker_total, formatMoney(amount, currency, locale)),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        val collected = mine.groupBy { it.currency }
                            .mapValues { (_, rows) -> rows.sumOf { it.amountMinor } }
                        collected.forEach { (currency, amount) ->
                            Text(
                                text = stringResource(R.string.team_cash_collected, formatMoney(amount, currency, locale)),
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.secondaryText,
                            )
                        }
                    }
                }
            }

            item { SectionHeading(text = stringResource(R.string.team_jobs_title)) }
            if (payments.isNotEmpty()) {
                val jobIds = payments.map { it.jobId }.distinct()
                items(jobIds, key = { "job-$it" }) { jobId ->
                    // The job may be deleted; the collected money must stay visible.
                    val job = jobsById[jobId]
                    val rows = payments.filter { it.jobId == jobId }.sortedByDescending { it.paidAt }
                    val collected = rows.groupBy { it.currency }.entries.joinToString(" + ") { (currency, list) ->
                        formatMoney(list.sumOf { it.amountMinor }, currency, locale)
                    }
                    SectionCard {
                        Text(
                            job?.title ?: stringResource(R.string.team_cash_deleted_job),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (job != null && job.amountToCollectMinor > 0) {
                                stringResource(
                                    R.string.team_cash_job_collected,
                                    collected,
                                    formatMoney(job.amountToCollectMinor, job.currency, locale),
                                )
                            } else {
                                stringResource(R.string.team_cash_collected, collected)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (job != null && jobAmountDiffers(job, payments)) {
                            Spacer(Modifier.height(4.dp))
                            InfoBanner(
                                text = stringResource(
                                    R.string.team_cash_differs,
                                    collected,
                                    formatMoney(job.amountToCollectMinor, job.currency, locale),
                                ),
                                tone = BannerTone.WARNING,
                            )
                        }
                        val corrections = rows.count { it.kind == TeamPaymentKind.CORRECTION }
                        if (corrections > 0) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.team_cash_corrections, corrections),
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.secondaryText,
                            )
                        }
                        rows.forEach { payment ->
                            Spacer(Modifier.height(6.dp))
                            Text(teamPaymentLine(payment), style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = (members.firstOrNull { it.id == payment.workerUid }?.name ?: payment.workerName) + " · " + teamPaymentStatusLine(payment, payments),
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.secondaryText,
                            )
                            if (payment.cashHandedOverAt == 0L && payment.kind == TeamPaymentKind.PAYMENT && payment.method == TeamPaymentMethod.CASH) {
                                Spacer(Modifier.height(4.dp))
                                SecondaryButton(
                                    text = stringResource(R.string.team_cash_mark_handed),
                                    onClick = { onMarkHandedOver(payment) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            val linked = payment.linkedPaymentId?.let { id -> privatePayments.firstOrNull { it.id == id } }
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                if (linked != null) {
                                    Text(
                                        text = stringResource(
                                            R.string.team_cash_linked,
                                            "#" + linked.id.toString() + " · " + formatMoney(linked.amountMinor, linked.currency, locale),
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extra.secondaryText,
                                        modifier = Modifier.weight(1f),
                                    )
                                } else {
                                    Spacer(Modifier.weight(1f))
                                }
                                TextButton(onClick = { linkTarget = payment }) { Text(stringResource(R.string.team_cash_link)) }
                            }
                        }
                    }
                }
            }
            val finishedWithoutPayment = jobs.filter { doneJobHasNoPayment(it, payments) }
            if (finishedWithoutPayment.isNotEmpty()) {
                item { SectionHeading(text = stringResource(R.string.team_status_done)) }
                items(finishedWithoutPayment, key = { "nopay-${it.id}" }) { job ->
                    SectionCard {
                        Text(job.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        InfoBanner(text = stringResource(R.string.team_cash_done_no_payment), tone = BannerTone.WARNING)
                    }
                }
            }
        }
    }

    linkTarget?.let { payment ->
        AlertDialog(
            onDismissRequest = { linkTarget = null },
            title = { Text(stringResource(R.string.team_cash_link_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextButton(onClick = {
                        linkTarget = null
                        onLink(payment, null)
                    }) { Text(stringResource(R.string.team_cash_link_none)) }
                    if (privatePayments.isEmpty()) {
                        Text(stringResource(R.string.team_cash_link_empty), style = MaterialTheme.typography.bodySmall)
                    } else {
                        privatePayments.sortedByDescending { it.date }.take(20).forEach { privatePayment ->
                            TextButton(onClick = {
                                linkTarget = null
                                onLink(payment, privatePayment.id)
                            }) {
                                Text(
                                    "#" + privatePayment.id.toString() + " · " +
                                        formatMoney(privatePayment.amountMinor, privatePayment.currency, locale) + " · " +
                                        formatDate(privatePayment.date, DateFormatOption.SYSTEM, locale),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { linkTarget = null }) { Text(stringResource(R.string.team_cancel)) }
            },
        )
    }
}
