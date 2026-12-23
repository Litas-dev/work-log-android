package com.worklog.app.pdf

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument

internal object PdfStyle {
    const val PAGE_WIDTH = 595
    const val PAGE_HEIGHT = 842

    const val LEFT = 42f
    const val RIGHT = 553f
    const val CONTENT_WIDTH = RIGHT - LEFT
    const val CONTENT_BOTTOM = 782f

    const val WHITE = 0xFFFFFFFF.toInt()
    const val NAVY = 0xFF102F46.toInt()
    const val NAVY_SECONDARY = 0xFF163B53.toInt()
    const val TEXT = 0xFF173546.toInt()
    const val MUTED = 0xFF5E7685.toInt()
    const val LINE = 0xFFD5E2E7.toInt()
    const val LIGHT_BG = 0xFFF2F7F9.toInt()
    const val ACCENT = 0xFF9BEFC7.toInt()
    const val GREEN_BG = 0xFFD9F8E9.toInt()
    const val GREEN_TEXT = 0xFF0E5C46.toInt()
    const val HEADER_LIGHT_TEXT = 0xFFD8E6EE.toInt()

    fun fill(color: Int): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.FILL
    }

    fun stroke(color: Int, width: Float = 0.7f): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = width
    }

    fun text(size: Float, color: Int, bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size
            textAlign = align
            typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
            isSubpixelText = true
        }

    fun roundedRect(left: Float, top: Float, right: Float, bottom: Float): RectF =
        RectF(left, top, right, bottom)
}

/**
 * Manages A4 pages and shared header/footer drawing. Callers draw into [canvas] and advance [y].
 * When content would pass the footer area, [ensureSpace] starts a new page automatically.
 */
internal class PdfCanvasWriter(
    private val document: PdfDocument,
    private val contentTopFirst: Float,
    private val contentTopContinuation: Float,
    private val drawHeader: (Canvas, Int, Boolean) -> Unit,
    private val drawFooter: (Canvas, Int) -> Unit,
) {
    var canvas: Canvas? = null
        private set
    var y: Float = 0f
    var pageNumber: Int = 0
        private set
    private var currentPage: PdfDocument.Page? = null

    fun startFirstPage() {
        if (currentPage != null) return
        startPage(first = true)
    }

    fun newPage() {
        finishCurrentPage()
        startPage(first = false)
    }

    fun ensureSpace(needed: Float) {
        if (currentPage == null) {
            startPage(first = true)
            return
        }
        if (y + needed > PdfStyle.CONTENT_BOTTOM) newPage()
    }

    fun finish() {
        finishCurrentPage()
    }

    private fun startPage(first: Boolean) {
        val index = pageNumber + 1
        val page = document.startPage(
            PdfDocument.PageInfo.Builder(PdfStyle.PAGE_WIDTH, PdfStyle.PAGE_HEIGHT, index).create(),
        )
        currentPage = page
        pageNumber = index
        val c = page.canvas
        c.drawColor(Color.WHITE)
        drawHeader(c, index, first)
        canvas = c
        y = if (first) contentTopFirst else contentTopContinuation
    }

    private fun finishCurrentPage() {
        val page = currentPage ?: return
        val c = canvas
        if (c != null) drawFooter(c, pageNumber)
        document.finishPage(page)
        currentPage = null
        canvas = null
    }
}

/** Draws text and shrinks the font slightly if needed so numeric columns never overflow. */
internal fun Canvas.drawFittedText(
    text: String,
    x: Float,
    baseline: Float,
    maxWidth: Float,
    paint: Paint,
    minTextSize: Float = 6f,
): Float {
    val originalSize = paint.textSize
    var size = originalSize
    while (size > minTextSize && paint.measureText(text) > maxWidth) {
        size -= 0.5f
        paint.textSize = size
    }
    val drawText = if (paint.measureText(text) > maxWidth) {
        PdfTextLayout.ellipsizeToWidth(text, maxWidth, { paint.measureText(it) })
    } else {
        text
    }
    drawText(drawText, x, baseline, paint)
    paint.textSize = originalSize
    return paint.measureText(drawText)
}

/** Draws a wrapped block and returns the next baseline y. */
internal fun Canvas.drawWrappedLimited(
    text: String,
    x: Float,
    firstBaseline: Float,
    maxWidth: Float,
    maxLines: Int,
    paint: Paint,
    lineHeight: Float,
): Float {
    val lines = PdfTextLayout.wrapLimited(text, maxWidth, maxLines, { paint.measureText(it) })
    var baseline = firstBaseline
    for (line in lines) {
        drawText(line, x, baseline, paint)
        baseline += lineHeight
    }
    return baseline
}
