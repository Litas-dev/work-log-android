package com.worklog.app.pdf

/**
 * Pure text layout helpers. Android Paint is passed in only as a measuring function, so this
 * logic is deterministic and covered by ordinary JVM tests.
 */
object PdfTextLayout {

    /**
     * Wraps [text] to [maxWidth]. Newlines are preserved. Words longer than the line width are
     * split at character boundaries so they can never overflow the page.
     */
    fun wrapText(text: String, maxWidth: Float, measure: (String) -> Float): List<String> {
        if (text.isEmpty()) return listOf("")
        if (maxWidth <= 0f) return listOf(text)
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val result = mutableListOf<String>()
        for (paragraph in normalized.split('\n')) {
            if (paragraph.isBlank()) {
                result.add("")
                continue
            }
            val words = paragraph.trim().split(Regex("\\s+"))
            var line = StringBuilder()
            for (word in words) {
                val candidate = if (line.isEmpty()) word else "$line $word"
                if (measure(candidate) <= maxWidth) {
                    line = StringBuilder(candidate)
                    continue
                }
                if (line.isNotEmpty()) {
                    result.add(line.toString())
                    line = StringBuilder()
                }
                var rest = word
                while (rest.isNotEmpty() && measure(rest) > maxWidth) {
                    val fit = largestFittingPrefix(rest, maxWidth, measure)
                    if (fit <= 0 || fit >= rest.length) break
                    result.add(rest.substring(0, fit))
                    rest = rest.substring(fit)
                }
                if (rest.isNotEmpty()) line = StringBuilder(rest)
            }
            if (line.isNotEmpty()) result.add(line.toString())
        }
        return if (result.isEmpty()) listOf("") else result
    }

    /** Returns at most [maxLines]; the final line is ellipsized when content is omitted. */
    fun wrapLimited(
        text: String,
        maxWidth: Float,
        maxLines: Int,
        measure: (String) -> Float,
        ellipsis: String = "…",
    ): List<String> {
        require(maxLines > 0) { "maxLines must be positive" }
        val all = wrapText(text, maxWidth, measure)
        if (all.size <= maxLines) return all
        val kept = all.take(maxLines).toMutableList()
        kept[maxLines - 1] = ellipsizeToWidth(all[maxLines - 1] + ellipsis, maxWidth, measure, ellipsis)
        return kept
    }

    /** Shortens [text] and adds [ellipsis] until it fits [maxWidth]. */
    fun ellipsizeToWidth(
        text: String,
        maxWidth: Float,
        measure: (String) -> Float,
        ellipsis: String = "…",
    ): String {
        if (measure(text) <= maxWidth) return text
        for (cut in text.length - 1 downTo 0) {
            val candidate = text.substring(0, cut).trimEnd() + ellipsis
            if (measure(candidate) <= maxWidth) return candidate
        }
        return if (measure(ellipsis) <= maxWidth) ellipsis else ""
    }

    /** Number of rows of height [rowHeight] that fit after [startY] and before [bottomY]. */
    fun rowsThatFit(startY: Float, bottomY: Float, rowHeight: Float): Int {
        if (rowHeight <= 0f) return 0
        return ((bottomY - startY) / rowHeight).toInt().coerceAtLeast(0)
    }

    private fun largestFittingPrefix(text: String, maxWidth: Float, measure: (String) -> Float): Int {
        var low = 1
        var high = text.length
        var best = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (measure(text.substring(0, mid)) <= maxWidth) {
                best = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return best
    }
}
