package com.worklog.app.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.worklog.app.domain.model.ClientEarningTotal
import com.worklog.app.domain.model.DateRange
import com.worklog.app.domain.model.EarningsReport
import com.worklog.app.domain.model.JobEarningTotal
import com.worklog.app.domain.model.MonthEarningTotal
import com.worklog.app.domain.model.WorkerEarningTotal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CsvExporterTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun sampleReport(): EarningsReport {
        val start = LocalDate.of(2026, 12, 1).toEpochDay()
        val end = LocalDate.of(2026, 12, 31).toEpochDay()
        val jobDate = LocalDate.of(2026, 12, 19).toEpochDay()
        return EarningsReport(
            range = DateRange(start, end),
            currency = "GBP",
            jobsCount = 2,
            totalGeneratedMinor = 13500,
            myEarningsMinor = 6250,
            colleagueEarningsMinor = 6750,
            workers = listOf(
                WorkerEarningTotal("owner", "Jonas Jonaitis", true, 6250, 2),
                WorkerEarningTotal("w:2", "Ruth \"R\" O'Connor", false, 6750, 2),
            ),
            byClient = listOf(
                ClientEarningTotal(1, "Acme, Ltd", 13500),
            ),
            byMonth = listOf(
                MonthEarningTotal(2026, 12, 13500),
            ),
            byJob = listOf(
                JobEarningTotal(
                    jobId = 7,
                    jobDateEpochDay = jobDate,
                    clientName = "Acme, Ltd",
                    description = "Deep clean,\n\"kitchen\" and stairs",
                    totalMinor = 13500,
                    myEarningsMinor = 6250,
                ),
            ),
        )
    }

    @Test
    fun englishCsv_hasBomCrlfLocalisedHeadersAndRfc4180Quoting() {
        val csv = CsvExporter.earningsCsv(context, sampleReport(), "en")

        assertTrue("CSV must start with a UTF-8 BOM", csv.startsWith("\uFEFF"))
        assertTrue(csv.contains("\r\n"))
        val body = csv.removePrefix("\uFEFF")
        val lines = body.split("\r\n")

        // Section order: summary, workers, clients, months, jobs.
        assertEquals("Summary,Metric,Value,Currency", lines[0])
        assertTrue(body.contains("Summary,Completed jobs,2,"))
        assertTrue(body.contains("Summary,Total generated,135.00,GBP"))
        assertTrue(body.contains("Summary,My earnings,62.50,GBP"))
        assertTrue(body.contains("Summary,Colleagues' earnings,67.50,GBP"))
        assertTrue(body.contains("Summary,Report currency,GBP,GBP"))
        assertTrue(body.contains("Summary,Period from,2026-12-01,"))
        assertTrue(body.contains("Summary,Period to,2026-12-31,"))

        assertTrue(body.contains("Earnings per worker,Worker,Total,Jobs,Currency"))
        // Worker name contains a quote: it must be doubled and the field quoted.
        assertTrue(body.contains("Earnings per worker,\"Ruth \"\"R\"\" O'Connor\",67.50,2,GBP"))
        assertTrue(body.contains("Earnings per worker,Jonas Jonaitis,62.50,2,GBP"))

        assertTrue(body.contains("Earnings per client,Client,Total,Currency"))
        assertTrue(body.contains("Earnings per client,\"Acme, Ltd\",135.00,GBP"))

        assertTrue(body.contains("Earnings per month,Month,Total,Currency"))
        assertTrue(body.contains("Earnings per month,2026-12,135.00,GBP"))

        assertTrue(body.contains("Earnings per job,Job ID,Date,Client,Description,Total,My earnings,Currency"))
        // Embedded comma, quotes and newline stay inside one quoted RFC 4180 field.
        assertTrue(body.contains("Earnings per job,7,2026-12-19,\"Acme, Ltd\",\"Deep clean,\n\"\"kitchen\"\" and stairs\",135.00,62.50,GBP"))

        // No money symbol is mixed into numeric columns.
        assertFalse(body.contains("£"))
        assertFalse(body.contains("135.0,"))
    }

    @Test
    fun lithuanianCsv_usesLithuanianHeadersAndCharactersRegardlessOfAppLocale() {
        val csv = CsvExporter.earningsCsv(context, sampleReport(), "lt")
        val body = csv.removePrefix("\uFEFF")

        assertTrue(csv.startsWith("\uFEFF"))
        assertTrue(body.startsWith("Suvestinė,Rodiklis,Reikšmė,Valiuta\r\n"))
        assertTrue(body.contains("Suvestinė,Įvykdyti darbai,2,"))
        assertTrue(body.contains("Suvestinė,Iš viso uždirbta,135.00,GBP"))
        assertTrue(body.contains("Suvestinė,Mano uždarbis,62.50,GBP"))
        assertTrue(body.contains("Suvestinė,Kolegų uždarbis,67.50,GBP"))
        assertTrue(body.contains("Uždarbis pagal darbuotoją,Darbuotojas,Iš viso,Darbai,Valiuta"))
        assertTrue(body.contains("Uždarbis pagal klientą,Klientas,Iš viso,Valiuta"))
        assertTrue(body.contains("Uždarbis pagal mėnesį,Mėnuo,Iš viso,Valiuta"))
        assertTrue(body.contains("Uždarbis pagal darbą,Darbo ID,Data,Klientas,Aprašymas,Iš viso,Mano uždarbis,Valiuta"))
        assertTrue(body.contains("2026-12,135.00,GBP"))
        assertTrue(body.contains("Suvestinė,Laikotarpis nuo,2026-12-01,"))

        assertFalse(body.contains("Summary"))
        assertFalse(body.contains("Earnings per worker"))
    }

    @Test
    fun russianCsv_usesRussianHeadersAndCharactersRegardlessOfAppLocale() {
        val csv = CsvExporter.earningsCsv(context, sampleReport(), "ru")
        val body = csv.removePrefix("\uFEFF")

        assertTrue(csv.startsWith("\uFEFF"))
        assertTrue(body.startsWith("Сводка,Показатель,Значение,Валюта\r\n"))
        assertTrue(body.contains("Сводка,Завершённые работы,2,"))
        assertTrue(body.contains("Сводка,Всего заработано,135.00,GBP"))
        assertTrue(body.contains("Сводка,Мой заработок,62.50,GBP"))
        assertTrue(body.contains("Сводка,Заработок коллег,67.50,GBP"))
        assertTrue(body.contains("Заработок по сотрудникам,Сотрудник,Итого,Работы,Валюта"))
        assertTrue(body.contains("Заработок по клиентам,Клиент,Итого,Валюта"))
        assertTrue(body.contains("Заработок по месяцам,Месяц,Итого,Валюта"))
        assertTrue(body.contains("Заработок по работам,ID работы,Дата,Клиент,Описание,Итого,Мой заработок,Валюта"))
        assertTrue(body.contains("2026-12,135.00,GBP"))
        assertTrue(body.contains("Сводка,Период с,2026-12-01,"))

        assertFalse(body.contains("Summary"))
        assertFalse(body.contains("Earnings per worker"))
    }

    @Test
    fun csv_quotesWhitespaceAndHandlesEmptySections() {
        val report = EarningsReport(
            range = DateRange(10, 20),
            currency = "EUR",
            jobsCount = 0,
            totalGeneratedMinor = 0,
            myEarningsMinor = 0,
            colleagueEarningsMinor = 0,
            workers = emptyList(),
            byClient = emptyList(),
            byMonth = emptyList(),
            byJob = emptyList(),
        )
        val csv = CsvExporter.earningsCsv(context, report, "en")
        val body = csv.removePrefix("\uFEFF")
        assertTrue(body.contains("Summary,Total generated,0.00,EUR"))
        assertTrue(body.contains("Summary,My earnings,0.00,EUR"))
        assertTrue(body.endsWith("Earnings per job,Job ID,Date,Client,Description,Total,My earnings,Currency\r\n"))
        // Empty sections still have their headers and a separating blank line.
        assertTrue(body.contains("Earnings per worker,Worker,Total,Jobs,Currency\r\n\r\nEarnings per client"))
        // Four blank separator rows: after summary, workers, clients and months.
        assertEquals(4, Regex("\\r\\n\\r\\n").findAll(body).count())
    }
}
