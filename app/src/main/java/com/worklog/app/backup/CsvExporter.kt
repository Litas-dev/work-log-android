package com.worklog.app.backup

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import com.worklog.app.R
import com.worklog.app.domain.model.EarningsReport
import com.worklog.app.localisation.normalizeLanguageTag
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

/**
 * Builds spreadsheet-friendly CSV files for earnings reports.
 *
 * Output rules: UTF-8 BOM, CRLF line endings, RFC 4180 quoting. Money is written as dot-decimal
 * major units in a dedicated column, with the currency in its own column. Dates are ISO yyyy-MM-dd.
 * Visible text is read from string resources in [languageTag], independent of the UI language.
 */
object CsvExporter {

    fun earningsCsv(context: Context, report: EarningsReport, languageTag: String): String {
        val localized = localizedContext(context, languageTag)
        fun text(@StringRes id: Int, vararg args: Any): String = localized.getString(id, *args)

        val builder = StringBuilder()
        builder.append('\uFEFF')
        fun row(vararg cells: String) {
            builder.append(cells.joinToString(",") { csvField(it) })
            builder.append("\r\n")
        }

        val currency = report.currency

        // Summary section
        row(
            text(R.string.csv_section_summary),
            text(R.string.csv_col_metric),
            text(R.string.csv_col_value),
            text(R.string.csv_col_currency),
        )
        row(
            text(R.string.csv_section_summary),
            text(R.string.csv_metric_jobs_count),
            report.jobsCount.toString(),
            "",
        )
        row(
            text(R.string.csv_section_summary),
            text(R.string.csv_metric_total_generated),
            money(report.totalGeneratedMinor),
            currency,
        )
        row(
            text(R.string.csv_section_summary),
            text(R.string.csv_metric_my_earnings),
            money(report.myEarningsMinor),
            currency,
        )
        row(
            text(R.string.csv_section_summary),
            text(R.string.csv_metric_colleague_earnings),
            money(report.colleagueEarningsMinor),
            currency,
        )
        row(
            text(R.string.csv_section_summary),
            text(R.string.csv_metric_currency),
            currency,
            currency,
        )
        row(
            text(R.string.csv_section_summary),
            text(R.string.csv_metric_period_from),
            isoDate(report.range.startDay),
            "",
        )
        row(
            text(R.string.csv_section_summary),
            text(R.string.csv_metric_period_to),
            isoDate(report.range.endDay),
            "",
        )
        if (report.vatMinor > 0) {
            row(text(R.string.csv_section_summary), text(R.string.earnings_vat_collected), money(report.vatMinor), currency)
        }
        if (report.distance > 0) {
            val km = report.distanceUnit == "KM"
            row(
                text(R.string.csv_section_summary),
                text(if (km) R.string.earnings_km_driven else R.string.earnings_miles_driven),
                java.math.BigDecimal.valueOf(report.distance).stripTrailingZeros().toPlainString(),
                "",
            )
            row(text(R.string.csv_section_summary), text(R.string.earnings_mileage_allowance), money(report.mileageAllowanceMinor), currency)
        }
        row()

        // Earnings per worker
        row(
            text(R.string.csv_section_workers),
            text(R.string.csv_col_worker),
            text(R.string.csv_col_total),
            text(R.string.csv_col_jobs),
            text(R.string.csv_col_currency),
        )
        for (worker in report.workers) {
            row(
                text(R.string.csv_section_workers),
                worker.workerName,
                money(worker.totalMinor),
                worker.jobCount.toString(),
                currency,
            )
        }
        row()

        // Earnings per client
        row(
            text(R.string.csv_section_clients),
            text(R.string.csv_col_client),
            text(R.string.csv_col_total),
            text(R.string.csv_col_currency),
        )
        for (client in report.byClient) {
            row(
                text(R.string.csv_section_clients),
                client.clientName,
                money(client.totalMinor),
                currency,
            )
        }
        row()

        // Earnings per month
        row(
            text(R.string.csv_section_months),
            text(R.string.csv_col_month),
            text(R.string.csv_col_total),
            text(R.string.csv_col_currency),
        )
        for (month in report.byMonth) {
            row(
                text(R.string.csv_section_months),
                String.format(Locale.ROOT, "%04d-%02d", month.year, month.month),
                money(month.totalMinor),
                currency,
            )
        }
        row()

        // Earnings per job
        row(
            text(R.string.csv_section_jobs),
            text(R.string.csv_col_job_id),
            text(R.string.csv_col_date),
            text(R.string.csv_col_client),
            text(R.string.csv_col_description),
            text(R.string.csv_col_total),
            text(R.string.csv_col_my_earnings),
            text(R.string.csv_col_currency),
        )
        for (job in report.byJob) {
            row(
                text(R.string.csv_section_jobs),
                job.jobId.toString(),
                isoDate(job.jobDateEpochDay),
                job.clientName,
                job.description,
                money(job.totalMinor),
                money(job.myEarningsMinor),
                currency,
            )
        }

        return builder.toString()
    }

    /** Minor units -> dot-decimal major units with exactly two fraction digits. */
    private fun money(minorUnits: Long): String =
        BigDecimal.valueOf(minorUnits, 2).setScale(2).toPlainString()

    private fun isoDate(epochDay: Long): String =
        runCatching { LocalDate.ofEpochDay(epochDay).toString() }.getOrDefault("")

    /** RFC 4180 field quoting: quote when needed, double embedded quotes. */
    private fun csvField(value: String): String {
        val needsQuoting = value.any { it == ',' || it == '"' || it == '\r' || it == '\n' } ||
            value.startsWith(" ") || value.endsWith(" ") || value.startsWith("\t") || value.endsWith("\t")
        if (!needsQuoting) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }

    private fun localizedContext(context: Context, languageTag: String): Context {
        val tag = normalizeLanguageTag(languageTag)
        val locale = Locale.forLanguageTag(tag)
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocale(locale)
        configuration.setLayoutDirection(locale)
        return context.createConfigurationContext(configuration)
    }
}
