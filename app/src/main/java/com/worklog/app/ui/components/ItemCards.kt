package com.worklog.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.worklog.app.R
import com.worklog.app.data.database.PaymentEntity
import com.worklog.app.domain.model.DateFormatOption
import com.worklog.app.domain.model.JobItem
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.PaymentStatus
import com.worklog.app.domain.model.asJobStatus
import com.worklog.app.localisation.formatDate
import com.worklog.app.localisation.formatMoney
import com.worklog.app.ui.paymentMethodRes
import com.worklog.app.ui.theme.LocalWorkLogColors
import java.util.Locale

@Composable
fun JobSummaryCard(
    item: JobItem,
    dateFormat: DateFormatOption,
    locale: Locale,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extra = LocalWorkLogColors.current
    val job = item.job
    SectionCard(modifier = modifier, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            InitialAvatar(item.client?.name.orEmpty())
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.client?.name ?: stringResource(R.string.common_no_client),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${formatDate(job.jobDate, dateFormat, locale)} · ${job.description}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = extra.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val people = item.workers.filter { !it.isOwner }
                if (people.isNotEmpty()) {
                    Text(
                        text = people.joinToString(", ") { it.workerName },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // Finished is the normal case, so only show a status that differs from it.
            if (job.status != JobStatus.COMPLETED.name) {
                Spacer(Modifier.width(8.dp))
                JobStatusBadge(job.status.asJobStatus())
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = formatMoney(job.totalMinor, job.currency, locale),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (item.paymentSummary.status == PaymentStatus.PARTIALLY_PAID && job.status == JobStatus.COMPLETED.name) {
                Text(
                    text = stringResource(
                        R.string.jobs_left_to_pay,
                        formatMoney(item.paymentSummary.outstandingMinor, job.currency, locale),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.secondaryText,
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
            if (job.status == JobStatus.COMPLETED.name) {
                PaymentStatusBadge(item.paymentSummary.status)
            }
        }
    }
}

@Composable
fun PaymentListCard(
    payment: PaymentEntity,
    job: JobItem?,
    dateFormat: DateFormatOption,
    locale: Locale,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    invoiceLabel: String? = null,
    extraLine: String? = null,
) {
    val extra = LocalWorkLogColors.current
    val title = job?.client?.name ?: job?.job?.description ?: stringResource(R.string.common_no_job)
    val subtitleParts = mutableListOf(formatDate(payment.date, dateFormat, locale), stringResource(paymentMethodRes(payment.method)))
    if (payment.reference.isNotBlank()) subtitleParts += payment.reference
    if (!invoiceLabel.isNullOrBlank()) subtitleParts += invoiceLabel
    SectionCard(modifier = modifier, onClick = onClick, contentPadding = androidx.compose.foundation.layout.PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (job != null) {
                    Text(
                        text = job.job.description,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = subtitleParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!extraLine.isNullOrBlank()) {
                    Text(
                        text = extraLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.secondaryText,
                        maxLines = 2,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = formatMoney(payment.amountMinor, payment.currency, locale),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
fun CompactMetricRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = LocalWorkLogColors.current.secondaryText,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}
