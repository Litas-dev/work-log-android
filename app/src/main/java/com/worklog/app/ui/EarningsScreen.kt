package com.worklog.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.DateRangeFilter
import com.worklog.app.domain.model.PeriodPreset
import com.worklog.app.domain.model.toAppError
import com.worklog.app.localisation.formatDate
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.formatShortMonth
import com.worklog.app.ui.components.AppTopBar
import com.worklog.app.ui.components.EmptyState
import com.worklog.app.ui.components.InfoBanner
import com.worklog.app.ui.components.KeyValueRow
import com.worklog.app.ui.components.PeriodFilterRow
import com.worklog.app.ui.components.PrimaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.components.SectionHeading
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.ThinDivider
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.launch
import java.time.LocalDate
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List

private val earningsPresets = listOf(
    PeriodPreset.THIS_MONTH,
    PeriodPreset.THIS_YEAR,
    PeriodPreset.ALL_TIME,
    PeriodPreset.CUSTOM,
)

@Composable
fun EarningsScreen(
    vm: WorkLogViewModel,
    initialFrom: Long?,
    initialTo: Long?,
    onBack: () -> Unit,
    onOpenJob: (Long) -> Unit,
) {
    val report by vm.earningsReport.collectAsStateWithLifecycle()
    val filter by vm.earningsFilter.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val extra = LocalWorkLogColors.current
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val dateFormat = DateFormatOption.fromName(settings.dateFormat)
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(initialFrom, initialTo) {
        if (initialFrom != null && initialTo != null) {
            vm.setEarningsDateRange(
                DateRangeFilter(
                    preset = PeriodPreset.CUSTOM,
                    customFrom = minOf(initialFrom, initialTo),
                    customTo = maxOf(initialFrom, initialTo),
                ),
            )
        }
    }

    val fileBase = "work-log-earnings-${LocalDate.now().toString().replace("-", "")}"
    val csvSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                vm.exportEarningsCsv(uri)
                    .onSuccess { snackbar.showSnackbar(context.getString(R.string.earnings_csv_saved)) }
                    .onFailure { snackbar.showSnackbar(context.getString(appErrorRes(it.toAppError()))) }
                busy = false
            }
        }
    }
    val pdfSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                vm.exportEarningsPdf(uri)
                    .onSuccess { snackbar.showSnackbar(context.getString(R.string.earnings_pdf_saved)) }
                    .onFailure { snackbar.showSnackbar(context.getString(appErrorRes(it.toAppError()))) }
                busy = false
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = extra.background,
        topBar = { AppTopBar(title = stringResource(R.string.earnings_title), onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SectionCard {
                    PeriodFilterRow(
                        filter = filter,
                        presets = earningsPresets,
                        onPresetSelected = vm::setEarningsPreset,
                        onCustomRangeSelected = vm::setEarningsCustomRange,
                        dateFormat = dateFormat,
                    )
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    SecondaryButton(
                        text = stringResource(R.string.earnings_export_csv),
                        onClick = { csvSaver.launch("$fileBase.csv") },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    )
                    SecondaryButton(
                        text = stringResource(R.string.earnings_export_pdf),
                        onClick = { pdfSaver.launch("$fileBase.pdf") },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            item {
                SectionCard {
                    Text(stringResource(R.string.earnings_summary_title), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.earnings_completed_only),
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.secondaryText,
                    )
                    Spacer(Modifier.height(8.dp))
                    KeyValueRow(stringResource(R.string.earnings_completed_jobs), report.jobsCount.toString())
                    KeyValueRow(stringResource(R.string.earnings_total_generated), formatMoney(report.totalGeneratedMinor, report.currency, locale))
                    KeyValueRow(
                        stringResource(R.string.earnings_my_total),
                        formatMoney(report.myEarningsMinor, report.currency, locale),
                        bold = true,
                        valueColor = extra.success,
                    )
                    KeyValueRow(
                        stringResource(R.string.earnings_colleagues_total),
                        formatMoney(report.colleagueEarningsMinor, report.currency, locale),
                        bold = true,
                    )
                }
            }

            if (report.vatMinor > 0 || report.distance > 0) {
                item {
                    SectionCard {
                        Text(stringResource(R.string.earnings_tax_title), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        if (report.vatMinor > 0) {
                            KeyValueRow(
                                stringResource(R.string.earnings_vat_collected),
                                formatMoney(report.vatMinor, report.currency, locale),
                            )
                        }
                        if (report.distance > 0) {
                            val km = report.distanceUnit == com.worklog.app.domain.model.DistanceUnit.KM.name
                            KeyValueRow(
                                stringResource(if (km) R.string.earnings_km_driven else R.string.earnings_miles_driven),
                                com.worklog.app.localisation.formatNumber(report.distance, locale, 1),
                            )
                            if (report.mileageAllowanceMinor > 0) {
                                KeyValueRow(
                                    stringResource(R.string.earnings_mileage_allowance),
                                    formatMoney(report.mileageAllowanceMinor, report.currency, locale),
                                    bold = true,
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.earnings_tax_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = extra.secondaryText,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }

            if (report.jobsCount == 0) {
                item {
                    SectionCard {
                        EmptyState(
                            icon = Icons.Default.List,
                            title = stringResource(R.string.earnings_empty_title),
                            message = stringResource(R.string.earnings_empty_message),
                        )
                    }
                }
            } else {
                item { SectionHeading(text = stringResource(R.string.earnings_by_worker)) }
                item {
                    SectionCard {
                        if (report.workers.isEmpty()) {
                            Text(stringResource(R.string.earnings_no_worker_rows), style = MaterialTheme.typography.bodyMedium, color = extra.secondaryText)
                        } else {
                            report.workers.forEachIndexed { index, worker ->
                                if (index > 0) ThinDivider()
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = worker.workerName,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = stringResource(R.string.earnings_worker_jobs, worker.jobCount),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = extra.secondaryText,
                                        )
                                    }
                                    Text(
                                        text = formatMoney(worker.totalMinor, report.currency, locale),
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }

                item { SectionHeading(text = stringResource(R.string.earnings_by_client)) }
                item {
                    SectionCard {
                        report.byClient.forEachIndexed { index, row ->
                            if (index > 0) ThinDivider()
                            KeyValueRow(row.clientName, formatMoney(row.totalMinor, report.currency, locale), bold = true)
                        }
                    }
                }

                item { SectionHeading(text = stringResource(R.string.earnings_by_month)) }
                item {
                    SectionCard {
                        report.byMonth.forEachIndexed { index, row ->
                            if (index > 0) ThinDivider()
                            KeyValueRow(formatShortMonth(row.year, row.month, locale), formatMoney(row.totalMinor, report.currency, locale), bold = true)
                        }
                    }
                }

                item { SectionHeading(text = stringResource(R.string.earnings_by_job)) }
                items(report.byJob, key = { "earningsJob:${it.jobId}" }) { row ->
                    SectionCard(onClick = { onOpenJob(row.jobId) }) {
                        Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(row.description, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = "${formatDate(row.jobDateEpochDay, dateFormat, locale)} · ${row.clientName}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extra.secondaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = formatMoney(row.totalMinor, report.currency, locale),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        KeyValueRow(
                            stringResource(R.string.earnings_my_share),
                            formatMoney(row.myEarningsMinor, report.currency, locale),
                            bold = true,
                        )
                    }
                }
            }

            item {
                InfoBanner(text = stringResource(R.string.earnings_privacy_note))
            }
        }
    }
}
