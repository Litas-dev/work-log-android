package com.worklog.app.pdf

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import com.worklog.app.R
import com.worklog.app.data.database.InvoiceEntity
import com.worklog.app.data.database.InvoiceItemEntity
import com.worklog.app.data.database.PaymentEntity
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.AppException
import com.worklog.app.domain.model.InvoiceItem
import com.worklog.app.localisation.formatDateForLanguage
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.formatPercent
import com.worklog.app.localisation.formatNumber
import com.worklog.app.localisation.localeFor
import com.worklog.app.localisation.normalizeLanguageTag
import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Generates a real A4 invoice PDF using Android's native PdfDocument. Every value comes from
 * immutable invoice snapshots plus payments explicitly linked to the invoice. Worker names,
 * percentages and earnings are never received by this class, so they cannot leak into a client PDF.
 */
class InvoicePdfGenerator(private val context: Context) {

    fun generate(item: InvoiceItem): ByteArray {
        val invoice = item.invoice
        val languageTag = normalizeLanguageTag(invoice.language)
        val locale = localeFor(languageTag)
        val lc = localizedContext(languageTag)
        val document = PdfDocument()
        try {
            val paints = Paints()
            val title = lc.getString(R.string.pdf_invoice_title)
            val writer = PdfCanvasWriter(
                document = document,
                contentTopFirst = 132f,
                contentTopContinuation = 64f,
                drawHeader = { canvas, _, isFirst -> drawHeader(canvas, isFirst, lc, paints, invoice, title) },
                drawFooter = { canvas, pageNumber -> drawFooter(canvas, pageNumber, lc, paints, invoice) },
            )
            writer.startFirstPage()
            drawParties(writer, lc, paints, invoice, locale)
            drawWorkDetails(writer, lc, paints, item, invoice, locale)
            drawTotals(writer, lc, paints, item, invoice, locale)
            drawPaymentHistory(writer, lc, paints, item, invoice, locale)
            drawTextSection(
                writer,
                paints,
                lc.getString(R.string.pdf_payment_instructions),
                invoice.paymentInstructions,
            )
            drawTextSection(writer, paints, lc.getString(R.string.pdf_notes), invoice.notes)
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

    // ------------------------------------------------------------------
    // Header, footer and page furniture
    // ------------------------------------------------------------------

    private fun localizedContext(languageTag: String): Context {
        val configuration = Configuration(context.resources.configuration)
        val locale = Locale.forLanguageTag(languageTag)
        configuration.setLocale(locale)
        configuration.setLayoutDirection(locale)
        return context.createConfigurationContext(configuration)
    }

    private fun drawHeader(
        canvas: Canvas,
        first: Boolean,
        lc: Context,
        p: Paints,
        invoice: InvoiceEntity,
        title: String,
    ) {
        if (first) {
            canvas.drawRect(0f, 0f, PdfStyle.PAGE_WIDTH.toFloat(), 112f, p.navyFill)
            canvas.drawFittedText(title, PdfStyle.LEFT, 49f, 244f, p.title, minTextSize = 14f)
            canvas.drawFittedText(invoice.invoiceNumber, PdfStyle.LEFT, 77f, 244f, p.headerNumber)

            val nameLines = PdfTextLayout.wrapLimited(
                invoice.sellerName,
                255f,
                2,
                { p.headerName.measureText(it) },
            )
            var baseline = 40f
            for (line in nameLines) {
                if (line.isNotEmpty()) canvas.drawText(line, PdfStyle.RIGHT, baseline, p.headerName)
                baseline += 16f
            }
            if (invoice.sellerOwnerName.isNotBlank() && baseline <= 78f) {
                canvas.drawFittedText(invoice.sellerOwnerName, PdfStyle.RIGHT, baseline, 255f, p.headerOwner)
            }
        } else {
            canvas.drawRect(0f, 0f, PdfStyle.PAGE_WIDTH.toFloat(), 46f, p.navyFill)
            val continued = lc.getString(R.string.pdf_continued_header, title)
            canvas.drawFittedText(continued, PdfStyle.LEFT, 29f, 365f, p.continuation)
            canvas.drawFittedText(invoice.invoiceNumber, PdfStyle.RIGHT, 29f, 135f, p.headerNumberRight)
        }
    }

    private fun drawFooter(canvas: Canvas, pageNumber: Int, lc: Context, p: Paints, invoice: InvoiceEntity) {
        canvas.drawLine(PdfStyle.LEFT, 800f, PdfStyle.RIGHT, 800f, p.lineStroke)
        val left = if (invoice.sellerName.isBlank()) invoice.invoiceNumber else "${invoice.invoiceNumber} · ${invoice.sellerName}"
        canvas.drawFittedText(left, PdfStyle.LEFT, 816f, 385f, p.footer)
        canvas.drawText(lc.getString(R.string.pdf_page_number, pageNumber), PdfStyle.RIGHT, 816f, p.footerRight)
    }

    // ------------------------------------------------------------------
    // Seller, client and invoice meta
    // ------------------------------------------------------------------

    private fun drawParties(writer: PdfCanvasWriter, lc: Context, p: Paints, invoice: InvoiceEntity, locale: Locale) {
        val c = writer.canvas ?: return
        val colWidth = 252f
        var y = 140f

        c.drawText(lc.getString(R.string.pdf_from), PdfStyle.LEFT, y, p.sectionLabel)
        y += 15f
        val sellerNameLines = PdfTextLayout.wrapLimited(invoice.sellerName, colWidth, 3, { p.partyName.measureText(it) })
        for (line in sellerNameLines) {
            if (line.isNotEmpty()) c.drawText(line, PdfStyle.LEFT, y, p.partyName)
            y += 14.5f
        }
        if (invoice.sellerOwnerName.isNotBlank()) {
            y = c.drawWrappedLimited(invoice.sellerOwnerName, PdfStyle.LEFT, y, colWidth, 2, p.body, 12.5f)
        }
        y += 2f
        if (invoice.sellerAddress.isNotBlank()) {
            y = c.drawWrappedLimited(invoice.sellerAddress, PdfStyle.LEFT, y, colWidth, 4, p.body, 12.5f)
        }
        if (invoice.sellerEmail.isNotBlank()) {
            c.drawFittedText(invoice.sellerEmail, PdfStyle.LEFT, y, colWidth, p.body)
            y += 12.5f
        }
        if (invoice.sellerPhone.isNotBlank()) {
            c.drawFittedText(invoice.sellerPhone, PdfStyle.LEFT, y, colWidth, p.body)
            y += 12.5f
        }
        if (invoice.sellerOrgNumber.isNotBlank()) {
            val org = lc.getString(R.string.pdf_org_number, invoice.sellerOrgNumber)
            y = c.drawWrappedLimited(org, PdfStyle.LEFT, y, colWidth, 2, p.body, 12.5f)
        }
        if (invoice.sellerVatNumber.isNotBlank()) {
            val vat = lc.getString(R.string.pdf_vat_number, invoice.sellerVatNumber)
            y = c.drawWrappedLimited(vat, PdfStyle.LEFT, y, colWidth, 2, p.body, 12.5f)
        }

        y += 13f
        c.drawText(lc.getString(R.string.pdf_bill_to), PdfStyle.LEFT, y, p.sectionLabel)
        y += 15f
        val clientNameLines = PdfTextLayout.wrapLimited(invoice.clientName, colWidth, 3, { p.partyName.measureText(it) })
        for (line in clientNameLines) {
            if (line.isNotEmpty()) c.drawText(line, PdfStyle.LEFT, y, p.partyName)
            y += 14.5f
        }
        if (invoice.clientCompanyName.isNotBlank() && invoice.clientCompanyName != invoice.clientName) {
            y = c.drawWrappedLimited(invoice.clientCompanyName, PdfStyle.LEFT, y, colWidth, 2, p.body, 12.5f)
        }
        if (invoice.clientContactPerson.isNotBlank()) {
            val attn = lc.getString(R.string.pdf_attn, invoice.clientContactPerson)
            y = c.drawWrappedLimited(attn, PdfStyle.LEFT, y, colWidth, 2, p.body, 12.5f)
        }
        y += 2f
        if (invoice.clientBillingAddress.isNotBlank()) {
            y = c.drawWrappedLimited(invoice.clientBillingAddress, PdfStyle.LEFT, y, colWidth, 4, p.body, 12.5f)
        }
        if (invoice.clientEmail.isNotBlank()) {
            c.drawFittedText(invoice.clientEmail, PdfStyle.LEFT, y, colWidth, p.body)
            y += 12.5f
        }
        if (invoice.clientPhone.isNotBlank()) {
            c.drawFittedText(invoice.clientPhone, PdfStyle.LEFT, y, colWidth, p.body)
            y += 12.5f
        }
        if (invoice.clientOrgNumber.isNotBlank()) {
            val org = lc.getString(R.string.pdf_org_number, invoice.clientOrgNumber)
            y = c.drawWrappedLimited(org, PdfStyle.LEFT, y, colWidth, 2, p.body, 12.5f)
        }

        // Meta card on the right.
        val cardX = 326f
        val cardTop = 138f
        val cardWidth = PdfStyle.RIGHT - cardX
        val rows = listOf(
            lc.getString(R.string.pdf_invoice_number) to invoice.invoiceNumber,
            lc.getString(R.string.pdf_invoice_date) to formatDateForLanguage(invoice.invoiceDate, invoice.language),
            lc.getString(R.string.pdf_due_date) to formatDateForLanguage(invoice.dueDate, invoice.language),
        )
        val cardHeight = 10f + rows.size * 27f + 6f
        val cardRect = PdfStyle.roundedRect(cardX, cardTop, PdfStyle.RIGHT, cardTop + cardHeight)
        c.drawRoundRect(cardRect, 10f, 10f, p.lightFill)
        c.drawRoundRect(cardRect, 10f, 10f, p.lineStroke)
        var rowTop = cardTop + 10f
        for ((label, value) in rows) {
            c.drawText(label, cardX + 12f, rowTop + 10f, p.cardLabel)
            c.drawFittedText(value, PdfStyle.RIGHT - 12f, rowTop + 23f, cardWidth - 24f, p.cardValue)
            rowTop += 27f
        }

        writer.y = maxOf(y, cardTop + cardHeight) + 14f
    }

    // ------------------------------------------------------------------
    // Items table
    // ------------------------------------------------------------------

    private fun drawWorkDetails(
        writer: PdfCanvasWriter,
        lc: Context,
        p: Paints,
        item: InvoiceItem,
        invoice: InvoiceEntity,
        locale: Locale,
    ) {
        val addressText = if (invoice.jobAddress.isNotBlank()) {
            lc.getString(R.string.pdf_work_address, invoice.jobAddress)
        } else {
            ""
        }
        val addressLines = if (addressText.isBlank()) {
            emptyList()
        } else {
            PdfTextLayout.wrapLimited(addressText, PdfStyle.CONTENT_WIDTH, 2, { p.small.measureText(it) })
        }
        writer.ensureSpace(18f + addressLines.size * 12.5f + 4f + ITEM_HEADER_HEIGHT + 44f)
        var c = writer.canvas ?: return
        c.drawText(lc.getString(R.string.pdf_work_details), PdfStyle.LEFT, writer.y + 10f, p.heading)
        writer.y += 18f
        for (line in addressLines) {
            c.drawText(line, PdfStyle.LEFT, writer.y + 9f, p.small)
            writer.y += 12.5f
        }
        writer.y += 4f

        drawItemTableHeader(writer, lc, p)
        for (row in item.items) {
            drawItemRow(writer, lc, p, row, invoice, locale)
        }
        writer.y += 8f
    }

    private fun drawItemTableHeader(writer: PdfCanvasWriter, lc: Context, p: Paints) {
        val c = writer.canvas ?: return
        val rect = PdfStyle.roundedRect(PdfStyle.LEFT, writer.y, PdfStyle.RIGHT, writer.y + ITEM_HEADER_HEIGHT)
        c.drawRoundRect(rect, 5f, 5f, p.tableHeaderFill)
        val baseline = writer.y + 15.5f
        c.drawFittedText(lc.getString(R.string.pdf_col_description), DESC_X, baseline, 255f, p.tableHeaderLeft, 6.5f)
        c.drawFittedText(lc.getString(R.string.pdf_col_qty), QTY_RIGHT, baseline, 60f, p.tableHeader, 6.2f)
        c.drawFittedText(lc.getString(R.string.pdf_col_rate), RATE_RIGHT, baseline, 72f, p.tableHeader, 6.2f)
        c.drawFittedText(lc.getString(R.string.pdf_col_amount), AMOUNT_RIGHT, baseline, 78f, p.tableHeader, 6.2f)
        writer.y += ITEM_HEADER_HEIGHT + 4f
    }

    private fun drawItemRow(
        writer: PdfCanvasWriter,
        lc: Context,
        p: Paints,
        row: InvoiceItemEntity,
        invoice: InvoiceEntity,
        locale: Locale,
    ) {
        val kindLabel: String
        val description: String
        when (row.kind) {
            "LABOUR" -> {
                kindLabel = lc.getString(R.string.pdf_item_labour)
                description = row.description.ifBlank { invoice.jobDescription }
            }
            "EXPENSES" -> {
                kindLabel = lc.getString(R.string.pdf_item_expenses)
                description = row.description
            }
            "PARTIAL" -> {
                kindLabel = lc.getString(R.string.pdf_item_partial)
                description = row.description.ifBlank { invoice.jobDescription }
            }
            else -> {
                kindLabel = ""
                description = row.description
            }
        }
        val descLines = if (description.isBlank()) {
            emptyList()
        } else {
            PdfTextLayout.wrapText(description, DESC_WIDTH) { p.body.measureText(it) }
        }
        // Older expense rows were saved without quantity and rate. Show them as 1 x amount.
        val isLegacyExpense = row.kind == "EXPENSES" && row.quantity == null && row.unitRateMinor == null
        val qtyText = when {
            row.quantity != null -> formatNumber(row.quantity, locale, 2)
            isLegacyExpense -> formatNumber(1.0, locale, 2)
            else -> DASH
        }
        val rateText = when {
            row.unitRateMinor != null -> formatMoney(row.unitRateMinor, invoice.currency, locale)
            isLegacyExpense -> formatMoney(row.totalMinor, invoice.currency, locale)
            else -> DASH
        }
        val amountText = formatMoney(row.totalMinor, invoice.currency, locale)
        val lineHeight = 12.4f

        var lineIndex = 0
        var firstChunk = true
        while (firstChunk || lineIndex < descLines.size) {
            val labelHeight = if (firstChunk && kindLabel.isNotEmpty()) 11.5f else 0f
            val neededForEmpty = if (firstChunk && descLines.isEmpty()) labelHeight + 18f else 20f
            val neededForFirstLine = labelHeight + lineHeight + 9f
            val fits = if (descLines.isEmpty() && firstChunk) {
                writer.y + neededForEmpty <= PdfStyle.CONTENT_BOTTOM
            } else {
                writer.y + neededForFirstLine <= PdfStyle.CONTENT_BOTTOM
            }
            if (!fits) {
                writer.newPage()
                drawItemTableHeader(writer, lc, p)
                continue
            }
            val c = writer.canvas ?: return
            val availableForLines = PdfStyle.CONTENT_BOTTOM - writer.y - 9f - labelHeight
            val maxLines = if (descLines.isEmpty()) 0 else (availableForLines / lineHeight).toInt().coerceAtLeast(1)
            val take = minOf(descLines.size - lineIndex, maxLines)
            var baseline = writer.y + 10f
            if (firstChunk) {
                if (kindLabel.isNotEmpty()) {
                    c.drawText(kindLabel, DESC_X, baseline + 3f, p.kindLabel)
                    baseline += labelHeight
                }
                val numericBaseline = baseline + 8.6f
                c.drawFittedText(qtyText, QTY_RIGHT, numericBaseline, 56f, p.itemQty, 6.2f)
                c.drawFittedText(rateText, RATE_RIGHT, numericBaseline, 68f, p.itemRate, 6.2f)
                c.drawFittedText(amountText, AMOUNT_RIGHT, numericBaseline, 74f, p.itemAmount, 6.2f)
            }
            for (i in 0 until take) {
                c.drawText(descLines[lineIndex], DESC_X, baseline + 9.2f, p.body)
                baseline += lineHeight
                lineIndex += 1
            }
            writer.y = baseline + 7f
            if (lineIndex < descLines.size) {
                writer.newPage()
                drawItemTableHeader(writer, lc, p)
                firstChunk = false
            } else {
                break
            }
        }
        writer.canvas?.drawLine(PdfStyle.LEFT, writer.y, PdfStyle.RIGHT, writer.y, p.lineStroke)
    }

    // ------------------------------------------------------------------
    // Totals and balance highlight
    // ------------------------------------------------------------------

    private fun drawTotals(
        writer: PdfCanvasWriter,
        lc: Context,
        p: Paints,
        item: InvoiceItem,
        invoice: InvoiceEntity,
        locale: Locale,
    ) {
        val fin = item.financials
        val hasCredit = fin.creditMinor > 0
        val hasVat = invoice.vatMinor > 0
        val rowCount = (if (hasCredit) 3 else 2) + (if (hasVat) 2 else 0)
        val highlightTopOffset = 18f + rowCount * 19f
        val cardHeight = highlightTopOffset + 48f + 12f
        writer.ensureSpace(cardHeight + 14f)
        val c = writer.canvas ?: return
        val top = writer.y
        val cardX = 309f
        val cardWidth = PdfStyle.RIGHT - cardX
        val cardRect = PdfStyle.roundedRect(cardX, top, PdfStyle.RIGHT, top + cardHeight)
        c.drawRoundRect(cardRect, 10f, 10f, p.lightFill)
        c.drawRoundRect(cardRect, 10f, 10f, p.lineStroke)

        var baseline = top + 24f
        fun drawRow(label: String, value: String) {
            c.drawText(label, cardX + 14f, baseline, p.totalLabel)
            c.drawFittedText(value, PdfStyle.RIGHT - 14f, baseline, cardWidth - 138f, p.totalValue, 7f)
            baseline += 19f
        }
        if (hasVat) {
            drawRow(lc.getString(R.string.pdf_subtotal), formatMoney(invoice.totalMinor - invoice.vatMinor, invoice.currency, locale))
            drawRow(
                if (invoice.vatRatePercent > 0) {
                    lc.getString(R.string.pdf_vat_line, formatPercent(invoice.vatRatePercent, locale))
                } else {
                    lc.getString(R.string.pdf_vat_generic)
                },
                formatMoney(invoice.vatMinor, invoice.currency, locale),
            )
        }
        drawRow(lc.getString(R.string.pdf_invoice_total), formatMoney(fin.totalMinor, invoice.currency, locale))
        drawRow(lc.getString(R.string.pdf_payments_received), formatMoney(fin.paidMinor, invoice.currency, locale))
        if (hasCredit) {
            drawRow(lc.getString(R.string.pdf_credit_balance), formatMoney(fin.creditMinor, invoice.currency, locale))
        }

        val highlightTop = top + highlightTopOffset
        val hLeft = cardX + 8f
        val hRight = PdfStyle.RIGHT - 8f
        val highlightRect = PdfStyle.roundedRect(hLeft, highlightTop, hRight, highlightTop + 48f)
        c.drawRoundRect(highlightRect, 8f, 8f, p.balanceFill)
        c.drawFittedText(lc.getString(R.string.pdf_balance_due), hLeft + 14f, highlightTop + 18f, hRight - hLeft - 28f, p.balanceLabel, 6.5f)
        c.drawFittedText(
            formatMoney(fin.balanceMinor, invoice.currency, locale),
            hRight - 14f,
            highlightTop + 38f,
            hRight - hLeft - 28f,
            p.balanceValue,
            8f,
        )
        writer.y = top + cardHeight + 14f
    }

    // ------------------------------------------------------------------
    // Payment history
    // ------------------------------------------------------------------

    private fun drawPaymentHistory(
        writer: PdfCanvasWriter,
        lc: Context,
        p: Paints,
        item: InvoiceItem,
        invoice: InvoiceEntity,
        locale: Locale,
    ) {
        val neededAfterHeading = if (item.payments.isEmpty()) 18f else PAY_HEADER_HEIGHT + 28f
        writer.ensureSpace(30f + neededAfterHeading)
        writer.canvas?.drawText(lc.getString(R.string.pdf_payment_history), PdfStyle.LEFT, writer.y + 10f, p.heading)
        writer.y += 18f
        if (item.payments.isEmpty()) {
            writer.canvas?.drawText(lc.getString(R.string.pdf_no_payments), PdfStyle.LEFT, writer.y + 9f, p.small)
            writer.y += 20f
            return
        }
        drawPaymentHeader(writer, lc, p)
        for (payment in item.payments) {
            drawPaymentRow(writer, lc, p, payment, invoice, locale)
        }
        writer.y += 12f
    }

    private fun drawPaymentHeader(writer: PdfCanvasWriter, lc: Context, p: Paints) {
        val c = writer.canvas ?: return
        val rect = PdfStyle.roundedRect(PdfStyle.LEFT, writer.y, PdfStyle.RIGHT, writer.y + PAY_HEADER_HEIGHT)
        c.drawRoundRect(rect, 5f, 5f, p.tableHeaderFill)
        val baseline = writer.y + 15.5f
        c.drawFittedText(lc.getString(R.string.pdf_col_date), PAY_DATE_X, baseline, 86f, p.tableHeaderLeft, 6.2f)
        c.drawFittedText(lc.getString(R.string.pdf_col_method), PAY_METHOD_X, baseline, 100f, p.tableHeaderLeft, 6.2f)
        c.drawFittedText(lc.getString(R.string.pdf_col_reference), PAY_REF_X, baseline, 165f, p.tableHeaderLeft, 6.2f)
        c.drawFittedText(lc.getString(R.string.pdf_col_amount), AMOUNT_RIGHT, baseline, 100f, p.tableHeader, 6.2f)
        writer.y += PAY_HEADER_HEIGHT + 4f
    }

    private fun drawPaymentRow(
        writer: PdfCanvasWriter,
        lc: Context,
        p: Paints,
        payment: PaymentEntity,
        invoice: InvoiceEntity,
        locale: Locale,
    ) {
        val method = paymentMethodLabel(payment.method, lc)
        val reference = payment.reference.ifBlank { DASH }
        val methodLines = PdfTextLayout.wrapLimited(method, 100f, 2, { p.paymentText.measureText(it) })
        val referenceLines = PdfTextLayout.wrapLimited(reference, 165f, 3, { p.paymentText.measureText(it) })
        val lineCount = maxOf(methodLines.size, referenceLines.size, 1)
        val rowHeight = maxOf(24f, lineCount * 11.5f + 10f)
        if (writer.y + rowHeight > PdfStyle.CONTENT_BOTTOM) {
            writer.newPage()
            drawPaymentHeader(writer, lc, p)
        }
        val c = writer.canvas ?: return
        val top = writer.y
        val firstBaseline = top + 14f
        val dateText = formatDateForLanguage(payment.date, invoice.language)
        c.drawFittedText(dateText, PAY_DATE_X, firstBaseline, 88f, p.paymentText, 6.5f)
        var baseline = firstBaseline
        for (line in methodLines) {
            c.drawText(line, PAY_METHOD_X, baseline, p.paymentText)
            baseline += 11.5f
        }
        baseline = firstBaseline
        for (line in referenceLines) {
            c.drawText(line, PAY_REF_X, baseline, p.paymentText)
            baseline += 11.5f
        }
        c.drawFittedText(
            formatMoney(payment.amountMinor, invoice.currency, locale),
            AMOUNT_RIGHT,
            firstBaseline,
            96f,
            p.itemAmount,
            6.5f,
        )
        c.drawLine(PdfStyle.LEFT, top + rowHeight, PdfStyle.RIGHT, top + rowHeight, p.lineStroke)
        writer.y = top + rowHeight
    }

    private fun paymentMethodLabel(method: String, lc: Context): String = when (method) {
        "BANK_TRANSFER" -> lc.getString(R.string.pdf_method_bank_transfer)
        "CASH" -> lc.getString(R.string.pdf_method_cash)
        "CARD" -> lc.getString(R.string.pdf_method_card)
        else -> lc.getString(R.string.pdf_method_other)
    }

    // ------------------------------------------------------------------
    // Free text sections
    // ------------------------------------------------------------------

    private fun drawTextSection(writer: PdfCanvasWriter, p: Paints, heading: String, body: String) {
        val text = body.trim()
        if (text.isEmpty()) return
        val lineHeight = 12.5f
        writer.ensureSpace(18f + lineHeight + 2f)
        var c = writer.canvas ?: return
        c.drawText(heading, PdfStyle.LEFT, writer.y + 10f, p.heading)
        writer.y += 18f
        val lines = PdfTextLayout.wrapText(text, PdfStyle.CONTENT_WIDTH) { p.body.measureText(it) }
        for (line in lines) {
            if (writer.y + lineHeight > PdfStyle.CONTENT_BOTTOM) writer.newPage()
            c = writer.canvas ?: return
            if (line.isNotEmpty()) c.drawText(line, PdfStyle.LEFT, writer.y + 9.5f, p.body)
            writer.y += lineHeight
        }
        writer.y += 10f
    }

    // ------------------------------------------------------------------
    // Paints and constants
    // ------------------------------------------------------------------

    private class Paints {
        val navyFill: Paint = PdfStyle.fill(PdfStyle.NAVY)
        val lightFill: Paint = PdfStyle.fill(PdfStyle.LIGHT_BG)
        val tableHeaderFill: Paint = PdfStyle.fill(PdfStyle.LIGHT_BG)
        val balanceFill: Paint = PdfStyle.fill(PdfStyle.GREEN_BG)
        val lineStroke: Paint = PdfStyle.stroke(PdfStyle.LINE, 0.7f)

        val title: Paint = PdfStyle.text(22f, PdfStyle.WHITE, bold = true)
        val headerName: Paint = PdfStyle.text(13f, PdfStyle.WHITE, bold = true, align = Paint.Align.RIGHT)
        val headerOwner: Paint = PdfStyle.text(9.2f, PdfStyle.HEADER_LIGHT_TEXT, align = Paint.Align.RIGHT)
        val headerNumber: Paint = PdfStyle.text(11.5f, PdfStyle.ACCENT, bold = true)
        val headerNumberRight: Paint = PdfStyle.text(11.5f, PdfStyle.ACCENT, bold = true, align = Paint.Align.RIGHT)
        val continuation: Paint = PdfStyle.text(12f, PdfStyle.WHITE, bold = true)

        val sectionLabel: Paint = PdfStyle.text(8.2f, PdfStyle.MUTED, bold = true)
        val partyName: Paint = PdfStyle.text(11.5f, PdfStyle.TEXT, bold = true)
        val body: Paint = PdfStyle.text(9.8f, PdfStyle.TEXT)
        val small: Paint = PdfStyle.text(8.8f, PdfStyle.MUTED)
        val heading: Paint = PdfStyle.text(10.5f, PdfStyle.NAVY, bold = true)

        val cardLabel: Paint = PdfStyle.text(7.8f, PdfStyle.MUTED, bold = true)
        val cardValue: Paint = PdfStyle.text(9.5f, PdfStyle.TEXT, bold = true, align = Paint.Align.RIGHT)

        val tableHeader: Paint = PdfStyle.text(7.6f, PdfStyle.MUTED, bold = true, align = Paint.Align.RIGHT)
        val tableHeaderLeft: Paint = PdfStyle.text(7.6f, PdfStyle.MUTED, bold = true)
        val kindLabel: Paint = PdfStyle.text(8.0f, PdfStyle.MUTED, bold = true)
        val itemQty: Paint = PdfStyle.text(9.0f, PdfStyle.TEXT, align = Paint.Align.RIGHT)
        val itemRate: Paint = PdfStyle.text(9.0f, PdfStyle.TEXT, align = Paint.Align.RIGHT)
        val itemAmount: Paint = PdfStyle.text(9.4f, PdfStyle.TEXT, bold = true, align = Paint.Align.RIGHT)
        val paymentText: Paint = PdfStyle.text(8.8f, PdfStyle.TEXT)

        val totalLabel: Paint = PdfStyle.text(9.2f, PdfStyle.TEXT)
        val totalValue: Paint = PdfStyle.text(9.4f, PdfStyle.TEXT, bold = true, align = Paint.Align.RIGHT)
        val balanceLabel: Paint = PdfStyle.text(8.2f, PdfStyle.GREEN_TEXT, bold = true)
        val balanceValue: Paint = PdfStyle.text(17f, PdfStyle.GREEN_TEXT, bold = true, align = Paint.Align.RIGHT)

        val footer: Paint = PdfStyle.text(8.0f, PdfStyle.MUTED)
        val footerRight: Paint = PdfStyle.text(8.0f, PdfStyle.MUTED, align = Paint.Align.RIGHT)
    }

    private companion object {
        const val DASH = "—"
        const val DESC_X = 50f
        const val DESC_WIDTH = 270f
        const val QTY_RIGHT = 384f
        const val RATE_RIGHT = 464f
        const val AMOUNT_RIGHT = 543f
        const val ITEM_HEADER_HEIGHT = 24f
        const val PAY_DATE_X = 50f
        const val PAY_METHOD_X = 142f
        const val PAY_REF_X = 252f
        const val PAY_HEADER_HEIGHT = 24f
    }
}
