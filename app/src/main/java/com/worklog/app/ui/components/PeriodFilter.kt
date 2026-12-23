package com.worklog.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.worklog.app.R
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.DateRangeFilter
import com.worklog.app.domain.model.PeriodPreset
import com.worklog.app.localisation.formatDate
import com.worklog.app.ui.theme.LocalWorkLogColors

@Composable
fun periodPresetLabel(preset: PeriodPreset): String = stringResource(
    when (preset) {
        PeriodPreset.TODAY -> R.string.period_today
        PeriodPreset.THIS_WEEK -> R.string.period_this_week
        PeriodPreset.THIS_MONTH -> R.string.period_this_month
        PeriodPreset.THIS_YEAR -> R.string.period_this_year
        PeriodPreset.ALL_TIME -> R.string.period_all_time
        PeriodPreset.CUSTOM -> R.string.period_custom
    },
)

@Composable
fun PeriodFilterRow(
    filter: DateRangeFilter,
    presets: List<PeriodPreset>,
    onPresetSelected: (PeriodPreset) -> Unit,
    onCustomRangeSelected: (Long, Long) -> Unit,
    dateFormat: DateFormatOption,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val extra = LocalWorkLogColors.current
    val resolved = filter.resolve()
    val from = filter.customFrom ?: resolved.startDay
    val to = filter.customTo ?: resolved.endDay
    Column(modifier = modifier.fillMaxWidth()) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 2.dp),
        ) {
            items(presets) { preset ->
                ChoiceChip(
                    label = periodPresetLabel(preset),
                    selected = filter.preset == preset,
                    onClick = { onPresetSelected(preset) },
                )
            }
        }
        if (filter.preset == PeriodPreset.CUSTOM) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                AppDateField(
                    label = stringResource(R.string.common_from),
                    epochDay = from,
                    onDateSelected = { newFrom -> onCustomRangeSelected(newFrom, to) },
                    modifier = Modifier.weight(1f),
                    dateFormat = dateFormat,
                )
                AppDateField(
                    label = stringResource(R.string.common_to),
                    epochDay = to,
                    onDateSelected = { newTo -> onCustomRangeSelected(from, newTo) },
                    modifier = Modifier.weight(1f),
                    dateFormat = dateFormat,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(
                R.string.period_range_label,
                formatDate(resolved.startDay, dateFormat, locale),
                formatDate(resolved.endDay, dateFormat, locale),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = extra.secondaryText,
        )
    }
}
