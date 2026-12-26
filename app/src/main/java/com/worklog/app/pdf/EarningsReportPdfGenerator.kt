package com.worklog.app.pdf

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import com.worklog.app.R
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.AppException
import com.worklog.app.domain.model.EarningsReport
import com.worklog.app.localisation.formatDateForLanguage
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.formatNumber
import com.worklog.app.localisation.formatShortMonth
import com.worklog.app.localisation.localeFor
import com.worklog.app.localisation.normalizeLanguageTag
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Internal earnings report. Unlike a client invoice, this report deliberately shows worker
 * shares. It is generated from [EarningsReport] only and never alters stored data.
 */
class EarningsReportPdfGenerator(private val context: Context) {

    fun generate(report: EarningsReport, languageTag: String): ByteArray {
        val tag = normalizeLanguageTag(languageTag)
        val locale = localeFor(tag)
        val lc = localizedContext(tag)
        val document = PdfDocument()
        try {
            val paints = Paints()
            val title = lc.getString(R.string.pdf_report_title)
            val writer = PdfCanvasWriter(
                document = document,
                contentTopFirst = 124f,
                contentTopContinuation = 64f,
                drawHeader = { canvas, _, isFirst -> drawHeader(canvas, lc, paints, title, report, isFirst, tag) },
                drawFooter = { canvas, pageNumber -> drawFooter(canvas, pageNumber, lc, paints) },
            )
            writer.startFirstPage()
            drawSummary(writer, lc, paints, report, tag, locale)
            if (report.jobsCount == 0) {
                writer.ensureSpace(22f)
                writer.canvas?.drawText(lc.getString(R.string.pdf_report_empty), PdfStyle.LEFT, writer.y + 10f, paints.emptyText)
                writer.y += 24f
            } else {
                if (report.workers.isNotEmpty()) drawWorkersTable(writer, lc, paints, report, locale)
                if (report.byClient.isNotEmpty()) drawClientTable(writer, lc, paints, report, locale)
                if (report.byMonth.isNotEmpty()) drawMonthTable(writer, lc, paints, report, locale)
                if (report.byJob.isNotEmpty()) drawJobsTable(writer, lc, paints, report, tag, locale)
            }
            writer.finish()

            val output = ByteArrayOutputStream()
            document.writeTo(output)
            return output.toByteArray()
        } catch (error: AppException) {
            throw error
        } catch (error: Exception) {
            throw AppException(AppError.PDF_FAILED, error)
        } finally {
            runCatching { document.close() }
        }
    }

    private fun localizedContext(languageTag: String): Context {
        val configuration = Configuration(context.resources.configuration)
        val locale = Locale.forLanguageTag(languageTag)
        configuration.setLocale(locale)
        configuration.setLayoutDirection(locale)
        return context.createConfigurationContext(configuration)
    }

    // ------------------------------------------------------------------
    // Header, footer
    // ------------------------------------------------------------------

    private fun drawHeader(
        canvas: Canvas,
        lc: Context,
        p: Paints,
        title: String,
        report: EarningsReport,
        first: Boolean,
        languageTag: String,
    ) {
        if (first) {
            canvas.drawRect(0f, 0f, PdfStyle.PAGE_WIDTH.toFloat(), 100f, p.navyFill)
            canvas.drawFittedText(title, PdfStyle.LEFT, 48f, 355f, p.title, minTextSize = 14f)
            canvas.drawText(lc.getString(R.string.pdf_report_brand), PdfStyle.RIGHT, 42f, p.brand)
            val period = lc.getString(
                R.string.pdf_report_period,
                formatDateForLanguage(report.range.startDay, languageTag),
                formatDateForLanguage(report.range.endDay, languageTag),
            )
            canvas.drawFittedText(period, PdfStyle.LEFT, 78f, 385f, p.subtitle, 7f)
            canvas.drawFittedText(
                lc.getString(R.string.pdf_report_currency, report.currency),
                PdfStyle.RIGHT,
                78f,
                112f,
                p.subtitleRight,
                7f,
            )
        } else {
            canvas.drawRect(0f, 0f, PdfStyle.PAGE_WIDTH.toFloat(), 46f, p.navyFill)
            canvas.drawFittedText(lc.getString(R.string.pdf_continued_header, title), PdfStyle.LEFT, 29f, 395f, p.continuation, 8f)
            canvas.drawText(lc.getString(R.string.pdf_report_brand), PdfStyle.RIGHT, 29f, p.brand)
        }
    }

    private fun drawFooter(canvas: Canvas, pageNumber: Int, lc: Context, p: Paints) {
        canvas.drawLine(PdfStyle.LEFT, 800f, PdfStyle.RIGHT, 800f, p.lineStroke)
        canvas.drawText(lc.getString(R.string.pdf_report_footer), PdfStyle.LEFT, 816f, p.footer)
        canvas.drawText(lc.getString(R.string.pdf_page_number, pageNumber), PdfStyle.RIGHT, 816f, p.footerRight)
    }

    // ------------------------------------------------------------------
    // Summary cards
    // ------------------------------------------------------------------

    private fun drawSummary(
        writer: PdfCanvasWriter,
        lc: Context,
        p: Paints,
        report: EarningsReport,
        languageTag: String,
        locale: Locale,
    ) {
        writer.ensureSpace(16f + 18f + 2 * 64f + 6f)
        val c = writer.canvas ?: return
        val period = lc.getString(
            R.string.pdf_report_period,
            formatDateForLanguage(report.range.startDay, languageTag),
            formatDateForLanguage(report.range.endDay, languageTag),
        )
        c.drawFittedText(period, PdfStyle.LEFT, writer.y + 10f, PdfStyle.CONTENT_WIDTH, p.period, 7.5f)
        writer.y += 16f
        c.drawFittedText(
            lc.getString(R.string.pdf_report_currency, report.currency),
            PdfStyle.LEFT,
            writer.y + 10f,
            PdfStyle.CONTENT_WIDTH,
            p.periodMuted,
            7.5f,
        )
        writer.y += 18f

        val cards = listOf(
            lc.getString(R.string.pdf_report_jobs) to formatNumber(report.jobsCount.toDouble(), locale, 0),
            lc.getString(R.string.pdf_report_total_generated) to formatMoney(report.totalGeneratedMinor, report.currency, locale),
            lc.getString(R.string.pdf_report_my_earnings) to formatMoney(report.myEarningsMinor, report.currency, locale),
            lc.getString(R.string.pdf_report_colleague_earnings) to formatMoney(report.colleagueEarningsMinor, report.currency, locale),
        )
        val cardWidth = 250f
        val gap = 11f
        val cardHeight = 54f
        for (index in cards.indices) {
            val col = index % 2
            val row = index / 2
            val x = PdfStyle.LEFT + col * (cardWidth + gap)
            val top = writer.y + row * (cardHeight + 10f)
            val rect = PdfStyle.roundedRect(x, top, x + cardWidth, top + cardHeight)
            c.drawRoundRect(rect, 9f, 9f, p.lightFill)
            c.drawRoundRect(rect, 9f, 9f, p.lineStroke)
            c.drawFittedText(cards[index].first, x + 12f, top + 19f, cardWidth - 24f, p.cardLabel, 6.8f)
            c.drawFittedText(cards[index].second, x + 12f, top + 40f, cardWidth - 24f, p.cardValue, 8f)
        }
        writer.y += 2 * cardHeight + 10f + 8f

        val taxRows = buildList {
            if (report.vatMinor > 0) {
                add(lc.getString(R.string.earnings_vat_collected) to formatMoney(report.vatMinor, report.currency, locale))
            }
            if (report.distance > 0) {
                val km = report.distanceUnit == com.worklog.app.domain.model.DistanceUnit.KM.name
                add(
                    lc.getString(if (km) R.string.earnings_km_driven else R.string.earnings_miles_driven) to
                        formatNumber(report.distance, locale, 1),
                )
                if (report.mileageAllowanceMinor > 0) {
                    add(lc.getString(R.string.earnings_mileage_allowance) to formatMoney(report.mileageAllowanceMinor, report.currency, locale))
                }
            }
        }
        if (taxRows.isNotEmpty()) {
            val hintLines = PdfTextLayout.wrapLimited(
                lc.getString(R.string.earnings_tax_hint),
                PdfStyle.CONTENT_WIDTH,
                2,
                { p.periodMuted.measureText(it) },
            )
            writer.ensureSpace(20f + taxRows.size * 15f + hintLines.size * 11f + 12f)
            drawSectionHeading(writer, p, lc.getString(R.string.earnings_tax_title))
            val taxCanvas = writer.canvas ?: return
            for ((label, value) in taxRows) {
                val baseline = writer.y + 11f
                taxCanvas.drawText(label, PdfStyle.LEFT, baseline, p.cellText)
                taxCanvas.drawFittedText(value, PdfStyle.RIGHT, baseline, 130f, p.cellBoldRight, 6.5f)
                writer.y += 15f
            }
            writer.y += 2f
            for (line in hintLines) {
                writer.canvas?.drawText(line, PdfStyle.LEFT, writer.y + 8f, p.periodMuted)
                writer.y += 11f
            }
            writer.y += 8f
        }
    }

    // ------------------------------------------------------------------
    // Table helpers
    // ------------------------------------------------------------------

    private data class HeaderColumn(
        val label: String,
        val x: Float,
        val maxWidth: Float,
        val alignRight: Boolean,
    )

    private fun drawHeaderBand(writer: PdfCanvasWriter, p: Paints, columns: List<HeaderColumn>) {
        val c = writer.canvas ?: return
        val rect = PdfStyle.roundedRect(PdfStyle.LEFT, writer.y, PdfStyle.RIGHT, writer.y + HEADER_HEIGHT)
        c.drawRoundRect(rect, 5f, 5f, p.tableHeaderFill)
        val baseline = writer.y + 15.5f
        for (column in columns) {
            val paint = if (column.alignRight) p.tableHeaderRight else p.tableHeaderLeft
            c.drawFittedText(column.label, column.x, baseline, column.maxWidth, paint, 6.0f)
        }
        writer.y += HEADER_HEIGHT + 4f
    }

    private fun drawSectionHeading(writer: PdfCanvasWriter, p: Paints, heading: String) {
        writer.canvas?.drawText(heading, PdfStyle.LEFT, writer.y + 10f, p.sectionHeading)
        writer.y += 18f
    }

    // ------------------------------------------------------------------
    // Earnings by worker
    // ------------------------------------------------------------------

    private fun drawWorkersTable(
        writer: PdfCanvasWriter,
        lc: Context,
        p: Paints,
        report: EarningsReport,
        locale: Locale,
    ) {
        val columns = listOf(
            HeaderColumn(lc.getString(R.string.pdf_col_worker), 50f, 300f, false),
            HeaderColumn(lc.getString(R.string.pdf_col_jobs), 430f, 70f, true),
            HeaderColumn(lc.getString(R.string.pdf_col_total), 543f, 105f, true),
        )
        writer.ensureSpace(18f + HEADER_HEIGHT + 4f + 28f)
        drawSectionHeading(writer, p, lc.getString(R.string.pdf_report_by_worker))
        drawHeaderBand(writer, p, columns)
        for (row in report.workers) {
            val name = row.workerName.ifBlank { DASH }
            val lines = PdfTextLayout.wrapLimited(name, 300f, 2, { p.cellText.measureText(it) })
            val rowHeight = maxOf(24f, lines.size * 11.5f + 10f)
            if (writer.y + rowHeight > PdfStyle.CONTENT_BOTTOM) {
                writer.newPage()
                drawHeaderBand(writer, p, columns)
            }
            val c = writer.canvas ?: return
            val top = writer.y
            var baseline = top + 14f
            for (line in lines) {
                c.drawText(line, 50f, baseline, p.cellText)
                baseline += 11.5f
            }
            c.drawFittedText(formatNumber(row.jobCount.toDouble(), locale, 0), 430f, top + 14f, 70f, p.cellTextRight, 6.5f)
            c.drawFittedText(formatMoney(row.totalMinor, report.currency, locale), 543f, top + 14f, 105f, p.cellBoldRight, 6.5f)
            c.drawLine(PdfStyle.LEFT, top + rowHeight, PdfStyle.RIGHT, top + rowHeight, p.lineStroke)
            writer.y = top + rowHeight
        }
        writer.y += 12f
    }

    // ------------------------------------------------------------------
    // Earnings by client / month (two-column tables)
    // ------------------------------------------------------------------

    private fun drawClientTable(
        writer: PdfCanvasWriter,
        lc: Context,
        p: Paints,
        report: EarningsReport,
        locale: Locale,
    ) {
        val rows = report.byClient.map { row ->
            val name = row.clientName.takeIf { it.isNotBlank() && it != "--" } ?: lc.getString(R.string.pdf_report_unknown_client)
            name to formatMoney(row.totalMinor, report.currency, locale)
        }
        drawTwoColumnTable(
            writer,
            p,
            lc.getString(R.string.pdf_report_by_client),
            listOf(
                HeaderColumn(lc.getString(R.string.pdf_col_client), 50f, 375f, false),
                HeaderColumn(lc.getString(R.string.pdf_col_total), 543f, 105f, true),
            ),
            rows,
        )
    }

    private fun drawMonthTable(
        writer: PdfCanvasWriter,
        lc: Context,
        p: Paints,
        report: EarningsReport,
        locale: Locale,
    ) {
        val rows = report.byMonth.map { row ->
            formatShortMonth(row.year, row.month, locale) to formatMoney(row.totalMinor, report.currency, locale)
        }
        drawTwoColumnTable(
            writer,
            p,
            lc.getString(R.string.pdf_report_by_month),
            listOf(
                HeaderColumn(lc.getString(R.string.pdf_col_month), 50f, 375f, false),
                HeaderColumn(lc.getString(R.string.pdf_col_total), 543f, 105f, true),
            ),
            rows,
        )
    }

    private fun drawTwoColumnTable(
        writer: PdfCanvasWriter,
        p: Paints,
        heading: String,
        columns: List<HeaderColumn>,
        rows: List<Pair<String, String>>,
    ) {
        writer.ensureSpace(18f + HEADER_HEIGHT + 4f + 28f)
        drawSectionHeading(writer, p, heading)
        drawHeaderBand(writer, p, columns)
        for ((label, value) in rows) {
            val lines = PdfTextLayout.wrapLimited(label, 375f, 2, { p.cellText.measureText(it) })
            val rowHeight = maxOf(24f, lines.size * 11.5f + 10f)
            if (writer.y + rowHeight > PdfStyle.CONTENT_BOTTOM) {
                writer.newPage()
                drawHeaderBand(writer, p, columns)
            }
            val c = writer.canvas ?: return
            val top = writer.y
            var baseline = top + 14f
            for (line in lines) {
                c.drawText(line, 50f, baseline, p.cellText)
                baseline += 11.5f
            }
            c.drawFittedText(value, 543f, top + 14f, 105f, p.cellBoldRight, 6.5f)
            c.drawLine(PdfStyle.LEFT, top + rowHeight, PdfStyle.RIGHT, top + rowHeight, p.lineStroke)
            writer.y = top + rowHeight
        }
        writer.y += 12f
    }

    // ------------------------------------------------------------------
    // Earnings by job
    // ------------------------------------------------------------------

    private fun drawJobsTable(
        writer: PdfCanvasWriter,
        lc: Context,
        p: Paints,
        report: EarningsReport,
        languageTag: String,
        locale: Locale,
    ) {
        val columns = listOf(
            HeaderColumn(lc.getString(R.string.pdf_col_date), 50f, 72f, false),
            HeaderColumn(lc.getString(R.string.pdf_col_client), 126f, 92f, false),
            HeaderColumn(lc.getString(R.string.pdf_col_description), 224f, 170f, false),
            HeaderColumn(lc.getString(R.string.pdf_col_total), 472f, 72f, true),
            HeaderColumn(lc.getString(R.string.pdf_col_my_share), 543f, 66f, true),
        )
        writer.ensureSpace(18f + HEADER_HEIGHT + 4f + 28f)
        drawSectionHeading(writer, p, lc.getString(R.string.pdf_report_by_job))
        drawHeaderBand(writer, p, columns)
        val unknownClient = lc.getString(R.string.pdf_report_unknown_client)
        for (job in report.byJob) {
            val dateText = formatDateForLanguage(job.jobDateEpochDay, languageTag)
            val clientName = job.clientName.takeIf { it.isNotBlank() && it != "--" } ?: unknownClient
            val description = job.description.ifBlank { DASH }
            val clientLines = PdfTextLayout.wrapLimited(clientName, 92f, 2, { p.cellSmall.measureText(it) })
            val descLines = PdfTextLayout.wrapLimited(description, 170f, 2, { p.cellSmall.measureText(it) })
            val lineCount = maxOf(clientLines.size, descLines.size, 1)
            val rowHeight = maxOf(24f, lineCount * 11.0f + 9f)
            if (writer.y + rowHeight > PdfStyle.CONTENT_BOTTOM) {
                writer.newPage()
                drawHeaderBand(writer, p, columns)
            }
            val c = writer.canvas ?: return
            val top = writer.y
            val firstBaseline = top + 13f
            c.drawFittedText(dateText, 50f, firstBaseline, 72f, p.cellSmall, 6.0f)
            var baseline = firstBaseline
            for (line in clientLines) {
                c.drawText(line, 126f, baseline, p.cellSmall)
                baseline += 11.0f
            }
            baseline = firstBaseline
            for (line in descLines) {
                c.drawText(line, 224f, baseline, p.cellSmall)
                baseline += 11.0f
            }
            c.drawFittedText(formatMoney(job.totalMinor, report.currency, locale), 472f, firstBaseline, 72f, p.cellSmallRight, 6.0f)
            c.drawFittedText(formatMoney(job.myEarningsMinor, report.currency, locale), 543f, firstBaseline, 66f, p.cellSmallRight, 6.0f)
            c.drawLine(PdfStyle.LEFT, top + rowHeight, PdfStyle.RIGHT, top + rowHeight, p.lineStroke)
            writer.y = top + rowHeight
        }
        writer.y += 12f
    }

    // ------------------------------------------------------------------
    // Paints and constants
    // ------------------------------------------------------------------

    private class Paints {
        val navyFill: Paint = PdfStyle.fill(PdfStyle.NAVY)
        val lightFill: Paint = PdfStyle.fill(PdfStyle.LIGHT_BG)
        val tableHeaderFill: Paint = PdfStyle.fill(PdfStyle.LIGHT_BG)
        val lineStroke: Paint = PdfStyle.stroke(PdfStyle.LINE, 0.7f)

        val title: Paint = PdfStyle.text(22f, PdfStyle.WHITE, bold = true)
        val brand: Paint = PdfStyle.text(10.5f, PdfStyle.ACCENT, bold = true, align = Paint.Align.RIGHT)
        val subtitle: Paint = PdfStyle.text(9.3f, PdfStyle.HEADER_LIGHT_TEXT)
        val subtitleRight: Paint = PdfStyle.text(9.3f, PdfStyle.HEADER_LIGHT_TEXT, align = Paint.Align.RIGHT)
        val continuation: Paint = PdfStyle.text(12f, PdfStyle.WHITE, bold = true)

        val period: Paint = PdfStyle.text(9.5f, PdfStyle.TEXT, bold = true)
        val periodMuted: Paint = PdfStyle.text(9.0f, PdfStyle.MUTED)

        val sectionHeading: Paint = PdfStyle.text(10.5f, PdfStyle.NAVY, bold = true)
        val cardLabel: Paint = PdfStyle.text(8.2f, PdfStyle.MUTED, bold = true)
        val cardValue: Paint = PdfStyle.text(15f, PdfStyle.NAVY, bold = true)

        val tableHeaderLeft: Paint = PdfStyle.text(7.4f, PdfStyle.MUTED, bold = true)
        val tableHeaderRight: Paint = PdfStyle.text(7.4f, PdfStyle.MUTED, bold = true, align = Paint.Align.RIGHT)
        val cellText: Paint = PdfStyle.text(8.9f, PdfStyle.TEXT)
        val cellTextRight: Paint = PdfStyle.text(8.9f, PdfStyle.TEXT, align = Paint.Align.RIGHT)
        val cellBoldRight: Paint = PdfStyle.text(9.0f, PdfStyle.TEXT, bold = true, align = Paint.Align.RIGHT)
        val cellSmall: Paint = PdfStyle.text(8.2f, PdfStyle.TEXT)
        val cellSmallRight: Paint = PdfStyle.text(8.4f, PdfStyle.TEXT, bold = true, align = Paint.Align.RIGHT)
        val emptyText: Paint = PdfStyle.text(9.8f, PdfStyle.TEXT)

        val footer: Paint = PdfStyle.text(8.0f, PdfStyle.MUTED)
        val footerRight: Paint = PdfStyle.text(8.0f, PdfStyle.MUTED, align = Paint.Align.RIGHT)
    }

    private companion object {
        const val DASH = "—"
        const val HEADER_HEIGHT = 24f
    }
}
