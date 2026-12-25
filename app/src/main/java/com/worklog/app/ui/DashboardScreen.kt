package com.worklog.app.ui

import androidx.compose.runtime.remember
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.worklog.app.domain.usecase.NextStep
import com.worklog.app.domain.usecase.NextStepKind
import com.worklog.app.localisation.formatDate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.PeriodPreset
import com.worklog.app.localisation.formatMoney
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.JobSummaryCard
import com.worklog.app.ui.components.PeriodFilterRow
import com.worklog.app.ui.components.PaymentListCard
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.SectionHeading
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.theme.LocalWorkLogColors
import androidx.compose.material.icons.Icons
import java.util.Locale

private val dashboardPresets = listOf(
    PeriodPreset.TODAY,
    PeriodPreset.THIS_WEEK,
    PeriodPreset.THIS_MONTH,
    PeriodPreset.THIS_YEAR,
    PeriodPreset.CUSTOM,
)

@Composable
fun DashboardScreen(
    vm: WorkLogViewModel,
    onOpenJobs: (status: String?, clientId: Long?, from: Long?, to: Long?) -> Unit,
    onOpenPayments: (jobId: Long?, from: Long?, to: Long?) -> Unit,
    onOpenInvoices: (filter: String?, from: Long?, to: Long?) -> Unit,
    onOpenEarnings: (from: Long?, to: Long?) -> Unit,
    onOpenJob: (Long) -> Unit,
    onOpenInvoice: (Long) -> Unit,
    onNewJob: () -> Unit,
    onOpenBusinessDetails: () -> Unit,
) {
    val data by vm.dashboard.collectAsStateWithLifecycle()
    val filter by vm.dashboardFilter.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val workers by vm.workers.collectAsStateWithLifecycle()
    val hasColleagues = workers.any { !it.isOwner }
    var showMore by rememberSaveable { mutableStateOf(false) }
    var showAllSteps by rememberSaveable { mutableStateOf(false) }
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    val hasAnything = data.recentJobs.isNotEmpty() || data.recentPayments.isNotEmpty()

    val steps = if (showAllSteps) data.nextSteps else data.nextSteps.take(VISIBLE_STEPS)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            val todayLabel = remember(locale) {
                java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM", locale))
                    .replaceFirstChar { it.titlecase(locale) }
            }
            AppTopBar(title = stringResource(R.string.dashboard_title), subtitle = todayLabel)
        },
        floatingActionButton = {
            if (hasAnything) {
                ExtendedFloatingActionButton(
                    onClick = onNewJob,
                    containerColor = extra.accent,
                    contentColor = extra.onAccent,
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.jobs_new), fontWeight = FontWeight.SemiBold) },
                )
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!data.loaded) return@LazyColumn
            if (!hasAnything) {
                item {
                    WelcomeCard(onNewJob = onNewJob, onOpenBusinessDetails = onOpenBusinessDetails)
                }
                return@LazyColumn
            }

            item {
                OwedCard(
                    amount = formatMoney(data.totalOwedMinor, data.currency, locale),
                    unpaidJobs = data.unpaidJobsCount,
                    onClick = { onOpenJobs(if (data.unpaidJobsCount > 0) JOB_FILTER_UNPAID else null, null, null, null) },
                )
            }

            if (steps.isNotEmpty()) {
                item {
                    SectionHeading(
                        text = stringResource(R.string.dashboard_todo),
                        actionLabel = when {
                            data.nextSteps.size <= VISIBLE_STEPS -> null
                            showAllSteps -> stringResource(R.string.common_fewer_options)
                            else -> stringResource(R.string.dashboard_todo_show_all, data.nextSteps.size)
                        },
                        onAction = { showAllSteps = !showAllSteps },
                    )
                }
                items(steps, key = { "step:${it.key}" }) { step ->
                    NextStepCard(
                        step = step,
                        dateFormat = dateFormat,
                        locale = locale,
                        onClick = {
                            when (step.kind) {
                                NextStepKind.INVOICE_OVERDUE, NextStepKind.SEND_INVOICE -> onOpenInvoice(step.targetId)
                                NextStepKind.JOB_UNPAID, NextStepKind.FINISH_JOB -> onOpenJob(step.targetId)
                                NextStepKind.BUSINESS_DETAILS -> onOpenBusinessDetails()
                            }
                        },
                    )
                }
            }

            item { SectionHeading(text = stringResource(R.string.dashboard_figures)) }
            item {
                PeriodFilterRow(
                    filter = filter,
                    presets = dashboardPresets,
                    onPresetSelected = vm::setDashboardPreset,
                    onCustomRangeSelected = vm::setDashboardCustomRange,
                    dateFormat = dateFormat,
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    MetricCard(
                        title = stringResource(R.string.dashboard_my_earnings),
                        value = formatMoney(data.myEarningsMinor, data.currency, locale),
                        modifier = Modifier.weight(1f),
                        containerColor = extra.successContainer,
                        valueColor = extra.onSuccessContainer,
                        onClick = { onOpenEarnings(data.range.startDay, data.range.endDay) },
                    )
                    MetricCard(
                        title = stringResource(R.string.dashboard_payments_received),
                        value = formatMoney(data.receivedMinor, data.currency, locale),
                        modifier = Modifier.weight(1f),
                        onClick = { onOpenPayments(null, data.range.startDay, data.range.endDay) },
                    )
                }
            }
            item {
                MetricCard(
                    title = stringResource(R.string.dashboard_unpaid_invoices),
                    value = data.unpaidInvoicesCount.toString(),
                    subtitle = stringResource(R.string.dashboard_unpaid_invoices_hint),
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = if (data.unpaidInvoicesCount > 0) extra.accentSoft else extra.card,
                    onClick = { onOpenInvoices("unpaid", data.range.startDay, data.range.endDay) },
                )
            }
            item {
                SecondaryButton(
                    text = stringResource(if (showMore) R.string.dashboard_show_less else R.string.dashboard_show_more),
                    onClick = { showMore = !showMore },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (showMore) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        MetricCard(
                            title = stringResource(R.string.dashboard_total_jobs),
                            value = data.jobsCount.toString(),
                            modifier = Modifier.weight(1f),
                            onClick = { onOpenJobs("completed", null, data.range.startDay, data.range.endDay) },
                        )
                        MetricCard(
                            title = stringResource(R.string.dashboard_total_value),
                            value = formatMoney(data.totalJobValueMinor, data.currency, locale),
                            modifier = Modifier.weight(1f),
                            onClick = { onOpenJobs("completed", null, data.range.startDay, data.range.endDay) },
                        )
                    }
                }
                if (hasColleagues) {
                    item {
                        MetricCard(
                            title = stringResource(R.string.dashboard_colleagues_earnings),
                            value = formatMoney(data.colleagueEarningsMinor, data.currency, locale),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { onOpenEarnings(data.range.startDay, data.range.endDay) },
                        )
                    }
                }
            }

            item {
                SectionHeading(
                    text = stringResource(R.string.dashboard_recent_jobs),
                    actionLabel = stringResource(R.string.action_view_all),
                    onAction = { onOpenJobs(null, null, null, null) },
                )
            }
            items(data.recentJobs, key = { "recentJob:${it.job.id}" }) { item ->
                JobSummaryCard(
                    item = item,
                    dateFormat = dateFormat,
                    locale = locale,
                    onClick = { onOpenJob(item.job.id) },
                )
            }

            if (data.recentPayments.isNotEmpty()) {
                item {
                    SectionHeading(
                        text = stringResource(R.string.dashboard_recent_payments),
                        actionLabel = stringResource(R.string.action_view_all),
                        onAction = { onOpenPayments(null, null, null) },
                    )
                }
                items(data.recentPayments, key = { "recentPayment:${it.payment.id}" }) { row ->
                    PaymentListCard(
                        payment = row.payment,
                        job = row.job,
                        dateFormat = dateFormat,
                        locale = locale,
                        onClick = row.job?.let { { onOpenJob(it.job.id) } },
                    )
                }
            }
        }
    }
}

private const val VISIBLE_STEPS = 3

@Composable
private fun WelcomeCard(onNewJob: () -> Unit, onOpenBusinessDetails: () -> Unit) {
    val extra = LocalWorkLogColors.current
    SectionCard(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 28.dp)) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = extra.accentSoft,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_work),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(18.dp).size(36.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.jobs_empty_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.dashboard_get_started),
            style = MaterialTheme.typography.bodyLarge,
            color = extra.secondaryText,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(20.dp))
        PrimaryButton(
            text = stringResource(R.string.dashboard_add_first_job),
            onClick = onNewJob,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        SecondaryButton(
            text = stringResource(R.string.dashboard_add_business),
            onClick = onOpenBusinessDetails,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun OwedCard(amount: String, unpaidJobs: Int, onClick: () -> Unit) {
    val extra = LocalWorkLogColors.current
    val shape = RoundedCornerShape(20.dp)
    Surface(
        onClick = onClick,
        shape = shape,
        color = extra.topBar,
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
      Column(
        modifier = Modifier
            .background(Brush.linearGradient(listOf(extra.topBar, extra.heroEnd)))
            .padding(22.dp),
      ) {
        Text(
            text = stringResource(R.string.dashboard_outstanding),
            style = MaterialTheme.typography.bodyLarge,
            color = extra.onTopBar.copy(alpha = 0.85f),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = amount,
            color = extra.onTopBar,
            fontSize = 38.sp,
            lineHeight = 44.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (unpaidJobs > 0) {
                stringResource(R.string.dashboard_unpaid_jobs, unpaidJobs)
            } else {
                stringResource(R.string.dashboard_nothing_owed)
            },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = extra.heroAccent,
        )
      }
    }
}

@Composable
private fun NextStepCard(step: NextStep, dateFormat: DateFormatOption, locale: Locale, onClick: () -> Unit) {
    val extra = LocalWorkLogColors.current
    val scheme = MaterialTheme.colorScheme
    val name = step.clientName.ifBlank { stringResource(R.string.common_no_client) }
    val money = formatMoney(step.amountMinor, step.currency.ifBlank { "GBP" }, locale)
    val day = formatDate(step.day, dateFormat, locale)
    val title = when (step.kind) {
        NextStepKind.INVOICE_OVERDUE -> stringResource(R.string.step_overdue, name)
        NextStepKind.SEND_INVOICE -> stringResource(R.string.step_send, name)
        NextStepKind.JOB_UNPAID -> stringResource(R.string.step_unpaid, name, money)
        NextStepKind.FINISH_JOB -> stringResource(R.string.step_finish)
        NextStepKind.BUSINESS_DETAILS -> stringResource(R.string.step_business)
    }
    val detail = when (step.kind) {
        NextStepKind.INVOICE_OVERDUE -> stringResource(R.string.step_overdue_detail, step.detail, money, day)
        NextStepKind.SEND_INVOICE -> stringResource(R.string.step_send_detail, step.detail, money)
        NextStepKind.JOB_UNPAID -> stringResource(R.string.step_unpaid_detail, step.detail)
        NextStepKind.FINISH_JOB -> stringResource(R.string.step_finish_detail, name, step.detail)
        NextStepKind.BUSINESS_DETAILS -> stringResource(R.string.step_business_detail)
    }
    val (tileColor, iconColor) = when (step.kind) {
        NextStepKind.INVOICE_OVERDUE -> scheme.errorContainer to scheme.onErrorContainer
        NextStepKind.JOB_UNPAID -> extra.warningContainer to extra.onWarningContainer
        else -> extra.accentSoft to scheme.onSurface
    }
    val icon: Painter = when (step.kind) {
        NextStepKind.INVOICE_OVERDUE -> rememberVectorPainter(Icons.Default.Warning)
        NextStepKind.SEND_INVOICE -> rememberVectorPainter(Icons.Default.Email)
        NextStepKind.JOB_UNPAID -> painterResource(R.drawable.ic_wallet)
        NextStepKind.FINISH_JOB -> rememberVectorPainter(Icons.Default.CheckCircle)
        NextStepKind.BUSINESS_DETAILS -> rememberVectorPainter(Icons.Default.Edit)
    }
    SectionCard(onClick = onClick, contentPadding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Surface(shape = RoundedCornerShape(12.dp), color = tileColor) {
                Icon(painter = icon, contentDescription = null, tint = iconColor, modifier = Modifier.padding(10.dp).size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = extra.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = extra.secondaryText)
        }
    }
}

@Composable
private fun MetricCard(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    containerColor: Color = LocalWorkLogColors.current.card,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null,
) {
    val extra = LocalWorkLogColors.current
    SectionCard(modifier = modifier, onClick = onClick, containerColor = containerColor) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            color = if (containerColor == extra.card) extra.secondaryText else valueColor.copy(alpha = 0.85f),
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = value,
            color = valueColor,
            fontSize = 22.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
        )
        if (subtitle != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (containerColor == extra.card) extra.secondaryText else valueColor.copy(alpha = 0.85f),
            )
        }
    }
}
