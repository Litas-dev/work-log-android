package com.worklog.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.worklog.app.R
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.JobItem
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.todayEpochDay
import com.worklog.app.ui.components.JobSummaryCard
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.theme.LocalWorkLogColors
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** Epoch day of the Monday of the week that holds [epochDay]. */
fun weekStartOf(epochDay: Long): Long =
    LocalDate.ofEpochDay(epochDay).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toEpochDay()

/**
 * Adds a simple week planner to a jobs list: a header with arrows, then one block per day
 * (Monday to Sunday) with its jobs and a + button to add a job on that day.
 */
fun LazyListScope.weekPlanner(
    weekStart: Long,
    jobs: List<JobItem>,
    dateFormat: DateFormatOption,
    locale: Locale,
    onWeekChange: (Long) -> Unit,
    onOpenJob: (Long) -> Unit,
    onNewJobOn: (Long) -> Unit,
) {
    val today = todayEpochDay()
    val weekEnd = weekStart + 6
    val inWeek = jobs.filter { it.job.jobDate in weekStart..weekEnd }
    val byDay = inWeek.groupBy { it.job.jobDate }

    item(key = "week:header") {
        WeekHeader(
            weekStart = weekStart,
            locale = locale,
            jobCount = inWeek.size,
            totalText = inWeek.takeIf { it.isNotEmpty() }?.let { list ->
                val currency = list.first().job.currency
                if (list.all { it.job.currency == currency }) formatMoney(list.sumOf { it.job.totalMinor }, currency, locale) else null
            },
            isThisWeek = weekStart == weekStartOf(today),
            onWeekChange = onWeekChange,
        )
    }
    for (day in weekStart..weekEnd) {
        val dayJobs = byDay[day].orEmpty()
        item(key = "week:day:$day") {
            DayHeader(day = day, isToday = day == today, isEmpty = dayJobs.isEmpty(), locale = locale, onAdd = { onNewJobOn(day) })
        }
        items(dayJobs, key = { "week:job:${it.job.id}" }) { item ->
            JobSummaryCard(item = item, dateFormat = dateFormat, locale = locale, onClick = { onOpenJob(item.job.id) })
        }
    }
}

@androidx.compose.runtime.Composable
private fun WeekHeader(
    weekStart: Long,
    locale: Locale,
    jobCount: Int,
    totalText: String?,
    isThisWeek: Boolean,
    onWeekChange: (Long) -> Unit,
) {
    val extra = LocalWorkLogColors.current
    val start = LocalDate.ofEpochDay(weekStart)
    val end = start.plusDays(6)
    val dayMonth = DateTimeFormatter.ofPattern("d MMM", locale)
    val range = "${start.format(dayMonth)} – ${end.format(dayMonth)}"
    SectionCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            IconButton(onClick = { onWeekChange(weekStart - 7) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.week_previous))
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(range, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Text(
                    text = if (totalText != null) {
                        stringResource(R.string.week_summary, jobCount, totalText)
                    } else {
                        stringResource(R.string.week_summary_empty)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.secondaryText,
                    textAlign = TextAlign.Center,
                )
            }
            IconButton(onClick = { onWeekChange(weekStart + 7) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.week_next))
            }
        }
        if (!isThisWeek) {
            TextButton(
                onClick = { onWeekChange(weekStartOf(todayEpochDay())) },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) { Text(stringResource(R.string.week_this)) }
        }
    }
}

@androidx.compose.runtime.Composable
private fun DayHeader(day: Long, isToday: Boolean, isEmpty: Boolean, locale: Locale, onAdd: () -> Unit) {
    val extra = LocalWorkLogColors.current
    val date = LocalDate.ofEpochDay(day)
    val name = date.format(DateTimeFormatter.ofPattern("EEEE", locale)).replaceFirstChar { it.titlecase(locale) }
    val dayMonth = date.format(DateTimeFormatter.ofPattern("d MMMM", locale))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isToday) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
                if (isToday) {
                    Surface(shape = RoundedCornerShape(50), color = extra.brandSoft) {
                        Text(
                            text = stringResource(R.string.period_today),
                            style = MaterialTheme.typography.labelSmall,
                            color = extra.onBrandSoft,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Text(
                text = if (isEmpty) "$dayMonth · ${stringResource(R.string.week_day_free)}" else dayMonth,
                style = MaterialTheme.typography.bodySmall,
                color = extra.secondaryText,
            )
        }
        IconButton(onClick = onAdd) {
            Icon(Icons.Default.Add, contentDescription = stringResource(R.string.week_add_on, "$name $dayMonth"))
        }
    }
}
