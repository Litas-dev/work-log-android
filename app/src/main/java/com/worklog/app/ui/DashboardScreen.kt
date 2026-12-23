package com.worklog.app.ui

import androidx.compose.foundation.background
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
import com.worklog.app.ui.components.EmptyState
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.JobSummaryCard
import com.worklog.app.ui.components.PeriodFilterRow
import com.worklog.app.ui.components.PaymentListCard
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.SectionHeading
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.theme.LocalWorkLogColors
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.ShoppingCart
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
    onOpenClients: () -> Unit,
    onOpenWorkers: () -> Unit,
) {
    val data by vm.dashboard.collectAsStateWithLifecycle()
    val filter by vm.dashboardFilter.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    val hasAnything = data.recentJobs.isNotEmpty() || data.recentPayments.isNotEmpty()

    Column(modifier = Modifier.fillMaxSize().background(extra.background)) {
        AppTopBar(title = stringResource(R.string.dashboard_title))
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                PeriodFilterRow(
                    filter = filter,
                    presets = dashboardPresets,
                    onPresetSelected = vm::setDashboardPreset,
                    onCustomRangeSelected = vm::setDashboardCustomRange,
                    dateFormat = dateFormat,
                )
            }

            if (!hasAnything) {
                item {
                    InfoBanner(
                        text = stringResource(R.string.dashboard_get_started),
                        actionLabel = stringResource(R.string.dashboard_add_first_job),
                        onAction = { onOpenJobs("all", null, null, null) },
                    )
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    SecondaryButton(
                        text = stringResource(R.string.dashboard_clients),
                        onClick = onOpenClients,
                        modifier = Modifier.weight(1f),
                    )
                    SecondaryButton(
                        text = stringResource(R.string.dashboard_colleagues),
                        onClick = onOpenWorkers,
                        modifier = Modifier.weight(1f),
                    )
                    SecondaryButton(
                        text = stringResource(R.string.dashboard_earnings),
                        onClick = { onOpenEarnings(null, null) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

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
                        title = stringResource(R.string.dashboard_colleagues_earnings),
                        value = formatMoney(data.colleagueEarningsMinor, data.currency, locale),
                        modifier = Modifier.weight(1f),
                        onClick = { onOpenEarnings(data.range.startDay, data.range.endDay) },
                    )
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    MetricCard(
                        title = stringResource(R.string.dashboard_payments_received),
                        value = formatMoney(data.receivedMinor, data.currency, locale),
                        modifier = Modifier.weight(1f),
                        onClick = { onOpenPayments(null, data.range.startDay, data.range.endDay) },
                    )
                    MetricCard(
                        title = stringResource(R.string.dashboard_outstanding),
                        value = formatMoney(data.outstandingMinor, data.currency, locale),
                        modifier = Modifier.weight(1f),
                        containerColor = if (data.outstandingMinor > 0) extra.warningContainer else extra.card,
                        valueColor = if (data.outstandingMinor > 0) extra.onWarningContainer else MaterialTheme.colorScheme.onSurface,
                        onClick = { onOpenJobs("completed", null, data.range.startDay, data.range.endDay) },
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
                SectionHeading(
                    text = stringResource(R.string.dashboard_recent_jobs),
                    actionLabel = stringResource(R.string.action_view_all),
                    onAction = { onOpenJobs(null, null, null, null) },
                )
            }
            if (data.recentJobs.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Default.List,
                        title = stringResource(R.string.jobs_empty_title),
                        message = stringResource(R.string.jobs_empty_message),
                        actionLabel = stringResource(R.string.jobs_new),
                        onAction = { onOpenJobs(null, null, null, null) },
                    )
                }
            } else {
                items(data.recentJobs, key = { "recentJob:${it.job.id}" }) { item ->
                    JobSummaryCard(
                        item = item,
                        dateFormat = dateFormat,
                        locale = locale,
                        onClick = { onOpenJob(item.job.id) },
                    )
                }
            }

            item {
                SectionHeading(
                    text = stringResource(R.string.dashboard_recent_payments),
                    actionLabel = stringResource(R.string.action_view_all),
                    onAction = { onOpenPayments(null, null, null) },
                )
            }
            if (data.recentPayments.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Default.ShoppingCart,
                        title = stringResource(R.string.payments_empty_title),
                        message = stringResource(R.string.payments_empty_message),
                        actionLabel = stringResource(R.string.payments_add),
                        onAction = { onOpenPayments(null, null, null) },
                    )
                }
            } else {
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
