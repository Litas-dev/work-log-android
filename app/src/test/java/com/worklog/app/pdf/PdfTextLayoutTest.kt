package com.worklog.app.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfTextLayoutTest {

    private val measure: (String) -> Float = { it.length * 10f }

    @Test
    fun wrapText_splitsAtWordBoundaries() {
        assertEquals(listOf("alpha beta", "gamma"), PdfTextLayout.wrapText("alpha beta gamma", 100f, measure))
    }

    @Test
    fun wrapText_preservesNewlinesAndBlankLines() {
        val lines = PdfTextLayout.wrapText("first line\n\nthird line", 200f, measure)
        assertEquals(listOf("first line", "", "third line"), lines)
    }

    @Test
    fun wrapText_breaksWordsLongerThanLine() {
        val lines = PdfTextLayout.wrapText("abcdefghijklmnop", 60f, measure)
        assertEquals(listOf("abcdef", "ghijkl", "mnop"), lines)
        assertTrue(lines.all { measure(it) <= 60f })
    }

    @Test
    fun wrapText_handlesLithuanianCharactersAndEmptyInput() {
        assertEquals(listOf(""), PdfTextLayout.wrapText("", 100f, measure))
        assertEquals(
            listOf("Sąskaita", "faktūra"),
            PdfTextLayout.wrapText("Sąskaita faktūra", 80f, measure),
        )
    }

    @Test
    fun wrapText_handlesCyrillicCharactersAndEmptyInput() {
        assertEquals(listOf(""), PdfTextLayout.wrapText("", 100f, measure))
        assertEquals(
            listOf("Счёт", "фактура"),
            PdfTextLayout.wrapText("Счёт фактура", 80f, measure),
        )
    }

    @Test
    fun wrapLimited_truncatesWithEllipsisWithinWidth() {
        val lines = PdfTextLayout.wrapLimited("one two three four five", 100f, 2, measure)
        assertEquals(2, lines.size)
        assertEquals("one two", lines[0])
        assertTrue(lines[1].endsWith("…"))
        assertTrue(measure(lines[1]) <= 100f)
    }

    @Test
    fun wrapLimited_keepsAllLinesWhenTheyFit() {
        val lines = PdfTextLayout.wrapLimited("one two three", 200f, 3, measure)
        assertEquals(listOf("one two three"), lines)
    }

    @Test
    fun ellipsizeToWidth_shortensUntilItFits() {
        assertEquals("abcdefghij", PdfTextLayout.ellipsizeToWidth("abcdefghij", 100f, measure))
        val shortened = PdfTextLayout.ellipsizeToWidth("abcdefghij", 60f, measure)
        assertEquals("abcde…", shortened)
        assertTrue(measure(shortened) <= 60f)
    }

    @Test
    fun rowsThatFit_countsOnlyWholeRows() {
        assertEquals(5, PdfTextLayout.rowsThatFit(100f, 200f, 18.5f))
        assertEquals(0, PdfTextLayout.rowsThatFit(200f, 200f, 18.5f))
        assertEquals(0, PdfTextLayout.rowsThatFit(100f, 200f, 0f))
    }
}
