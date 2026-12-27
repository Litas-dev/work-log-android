package com.worklog.app.test

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.worklog.app.R
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.repository.ClientInput
import com.worklog.app.data.repository.InvoiceInput
import com.worklog.app.data.repository.JobInput
import com.worklog.app.data.repository.JobWorkerInput
import com.worklog.app.data.repository.WorkLogRepository
import com.worklog.app.data.repository.WorkerInput
import com.worklog.app.domain.model.DateRange
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.PaymentMethod
import com.worklog.app.domain.model.WorkedWith
import com.worklog.app.domain.usecase.BuildEarningsReportUseCase
import com.worklog.app.localisation.formatMoney
import com.worklog.app.localisation.localeFor
import com.worklog.app.localisation.localizedContext
import com.worklog.app.pdf.EarningsReportPdfGenerator
import com.worklog.app.pdf.InvoicePdfGenerator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Generates real PDFs with Android's native PdfDocument on a device/emulator, renders every page
 * with PdfRenderer and extracts the text with PDFBox. This verifies actual PDF output, not just
 * the helper classes.
 */
@RunWith(AndroidJUnit4::class)
class NativePdfInstrumentedTest {

    private lateinit var context: Context
    private lateinit var database: WorkLogDatabase
    private lateinit var repo: WorkLogRepository

    private val day = LocalDate.of(2026, 12, 19).toEpochDay()
    private val due = day + 14

    companion object {
        @JvmStatic
        @BeforeClass
        fun initPdfBox() {
            // PDFBox resources are packaged in the test APK (androidTestImplementation), not the app APK.
            // The test APK has no Application, so wrap its context to provide the assets back as "app context".
            val testContext = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context
            val wrapper = object : android.content.ContextWrapper(testContext) {
                override fun getApplicationContext(): Context = this
            }
            PDFBoxResourceLoader.init(wrapper)
        }
    }

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, WorkLogDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = WorkLogRepository(database)
        repo.initialize()
        repo.saveSettings(
            repo.getSettingsOrDefault().copy(
                businessName = "Example Cleaning Ltd",
                ownerName = "Jonas Jonaitis",
                address = "1 Market Street, Leeds, LS1 1AA",
                email = "billing@example.test",
                phone = "+44 20 0000 0000",
                bankAccount = "GB12 TEST 1234 5678",
                currency = "GBP",
                defaultPaymentTermsDays = 14,
                defaultInvoicePrefix = "INV-",
                nextInvoiceNumber = 1,
                paymentInstructions = "Please pay by bank transfer.",
            ),
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun seedClientAndColleague(): Pair<Long, Long> {
        val clientId = repo.saveClient(
            ClientInput(
                name = "Acme Ltd",
                companyName = "Acme Holdings",
                contactPerson = "Jane Smith",
                email = "jane@acme.test",
                phone = "0113 000 0000",
                billingAddress = "2 River Road, York",
                orgNumber = "87654321",
            ),
            null,
        )
        repo.saveWorker(WorkerInput(name = "Ruth Secret", defaultPercentage = BigDecimal("50")), null)
        return clientId to repo.dao.getOwnerWorker()!!.id
    }

    private suspend fun saveCompletedJob(clientId: Long, ownerId: Long, description: String): Long {
        val ruthId = repo.dao.getAllWorkers().first { !it.isOwner }.id
        return repo.saveJob(
            JobInput(
                jobDate = day,
                clientId = clientId,
                address = "10 Job Street, Leeds",
                description = description,
                workedWith = WorkedWith.WITH_COLLEAGUE,
                hours = BigDecimal("4"),
                hourlyRateMinor = 3000,
                additionalExpensesMinor = 1000,
                notes = "Bring supplies",
                status = JobStatus.COMPLETED,
                includeExpensesInSplit = true,
                workers = listOf(
                    JobWorkerInput(ownerId, BigDecimal("50")),
                    JobWorkerInput(ruthId, BigDecimal("50")),
                ),
            ),
            null,
        )
    }

    /** Collapses whitespace, including the non-breaking spaces used by locale number formatting. */
    private fun normalize(text: String): String = text.replace(Regex("[\\s\\u00A0\\u202F]+"), " ")

    private fun writePdf(name: String, bytes: ByteArray): File {
        val dir = File(context.cacheDir, "pdf-test").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(bytes) }
    }

    private fun extractText(file: File): Pair<Int, String> {
        PDDocument.load(file).use { document ->
            val box = document.getPage(0).mediaBox
            assertEquals("A4 width in points", 595f, box.width, 1f)
            assertEquals("A4 height in points", 842f, box.height, 1f)
            val pages = document.numberOfPages
            val text = PDFTextStripper().getText(document)
            return pages to text
        }
    }

    private fun renderAndInspect(file: File, expectedPages: Int) {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                assertEquals(expectedPages, renderer.pageCount)
                for (index in 0 until renderer.pageCount) {
                    renderer.openPage(index).use { page ->
                        assertEquals(595, page.width)
                        assertEquals(842, page.height)
                        val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                        // The navy header is drawn at the top-left of every page, including continuation pages.
                        val header = bitmap.getPixel(10, 10)
                        assertTrue("Header should be navy on page ${index + 1}", Color.red(header) < 50)
                        assertTrue("Header should be navy on page ${index + 1}", Color.blue(header) in 45..110)
                        assertTrue("Header should be navy on page ${index + 1}", Color.green(header) < 80)

                        var nonWhite = 0
                        val step = 4
                        var sampled = 0
                        var y = 0
                        while (y < bitmap.height) {
                            var x = 0
                            while (x < bitmap.width) {
                                sampled++
                                val pixel = bitmap.getPixel(x, y)
                                if (Color.red(pixel) < 235 || Color.green(pixel) < 235 || Color.blue(pixel) < 235) {
                                    nonWhite++
                                }
                                x += step
                            }
                            y += step
                        }
                        assertTrue(
                            "Page ${index + 1} should contain rendered content",
                            nonWhite.toDouble() / sampled.toDouble() > 0.05,
                        )
                        bitmap.recycle()
                    }
                }
            }
        }
    }

    @Test
    fun invoicePdfIsAlwaysEnglishWithRussianContent_isA4SelectableTextAndNeverShowsWorkerShares() = runBlocking {
        val (clientId, ownerId) = seedClientAndColleague()
        val generator = InvoicePdfGenerator(context)
        val enLocale = localeFor("en")
        val enContext = localizedContext(context, "en")
        val ruContext = localizedContext(context, "ru")

        // English invoice: full job value, one pre-invoice partial payment, payment history and balance.
        val enJob = saveCompletedJob(clientId, ownerId, "Deep clean, kitchen and stairs")
        repo.savePayment(
            com.worklog.app.data.repository.PaymentInput(
                jobId = enJob,
                date = day,
                amountMinor = 3000,
                method = PaymentMethod.BANK_TRANSFER,
                reference = "PRE-1",
                notes = "First payment",
            ),
        )
        val enInvoiceId = repo.createInvoice(
            InvoiceInput(
                jobId = enJob,
                invoiceDate = day,
                dueDate = due,
                billingAmountMinor = 13_000,
                notes = "Thank you for your business.",
                paymentInstructions = "Please pay within 14 days.",
            ),
        )
        val enItem = repo.getInvoiceForPdf(enInvoiceId)
        val enBytes = generator.generate(enItem)
        assertTrue(enBytes.size > 10_000)
        assertEquals("%PDF-", String(enBytes, 0, 5, Charsets.US_ASCII))

        val enFile = writePdf("invoice-en.pdf", enBytes)
        val (enPages, enText) = extractText(enFile)
        renderAndInspect(enFile, enPages)
        assertEquals(1, enPages)
        val enFlat = normalize(enText)

        assertTrue("English invoice title", enFlat.contains(enContext.getString(R.string.pdf_invoice_title)))
        assertTrue("Invoice number", enFlat.contains("INV-001"))
        assertTrue("Seller name", enFlat.contains("Example Cleaning Ltd"))
        assertTrue("Client name", enFlat.contains("Acme Ltd"))
        assertTrue("Job description", enFlat.contains("Deep clean, kitchen and stairs"))
        assertTrue("Labour item", enFlat.contains(enContext.getString(R.string.pdf_item_labour)))
        assertTrue("Expense item", enFlat.contains(enContext.getString(R.string.pdf_item_expenses)))
        assertTrue("Total label", enFlat.contains(enContext.getString(R.string.pdf_invoice_total)))
        assertTrue("Balance label", enFlat.contains(enContext.getString(R.string.pdf_balance_due)))
        assertTrue("Payment history", enFlat.contains(enContext.getString(R.string.pdf_payment_history)))
        assertTrue("Payment reference", enFlat.contains("PRE-1"))
        assertTrue("Total money", enFlat.contains(normalize(formatMoney(13_000, "GBP", enLocale))))
        assertTrue("Paid money", enFlat.contains(normalize(formatMoney(3000, "GBP", enLocale))))
        assertTrue("Balance money", enFlat.contains(normalize(formatMoney(10_000, "GBP", enLocale))))
        assertTrue("Notes", enFlat.contains("Thank you for your business."))
        assertTrue("Payment instructions", enFlat.contains("Please pay within 14 days."))
        assertFalse("Worker name must never appear on a client invoice", enFlat.contains("Ruth Secret", ignoreCase = true))
        assertFalse("Worker share wording must never appear", enFlat.contains("earnings", ignoreCase = true))
        assertFalse("Raw percentage must never appear", enFlat.contains("50%"))

        // Invoice with Russian job text and long Russian notes: invoice labels and formatting stay English.
        val ruJob = saveCompletedJob(clientId, ownerId, "Уборка и мытьё окон")
        val longRuNotes = buildString {
            repeat(180) {
                append("Спасибо за сотрудничество. АБВГДЕЁЖЗИЙКЛМНОПРСТУФХЦЧШЩЪЫЬЭЮЯ абвгдеёжзийклмнопрстуфхцчшщъыьэюя. ")
            }
        }
        val ruInvoiceId = repo.createInvoice(
            InvoiceInput(
                jobId = ruJob,
                invoiceDate = day,
                dueDate = due,
                billingAmountMinor = 13_000,
                notes = longRuNotes,
                paymentInstructions = "Оплатите банковским переводом на GB12 TEST 1234 5678.",
            ),
        )
        val ruItem = repo.getInvoiceForPdf(ruInvoiceId)
        assertEquals("en", ruItem.invoice.language)
        // Older app versions stored the chosen invoice language. The PDF must stay English anyway.
        repo.dao.updateInvoice(repo.dao.getInvoice(ruInvoiceId)!!.copy(language = "ru"))
        val legacyItem = repo.getInvoiceForPdf(ruInvoiceId)
        assertEquals("ru", legacyItem.invoice.language)
        // A Russian-configured context must not change the English invoice PDF.
        val ruBytes = InvoicePdfGenerator(ruContext).generate(legacyItem)
        val ruFile = writePdf("invoice-ru-content.pdf", ruBytes)
        val (ruPages, ruText) = extractText(ruFile)
        renderAndInspect(ruFile, ruPages)
        assertTrue("Long Russian notes should flow onto multiple pages", ruPages >= 2)
        val ruFlat = normalize(ruText)

        val enTitle = enContext.getString(R.string.pdf_invoice_title)
        val ruTitle = ruContext.getString(R.string.pdf_invoice_title)
        assertNotEquals("Invoice title must not be translated", enTitle, ruTitle)
        assertTrue("Invoice title is always English", ruFlat.contains(enTitle))
        assertFalse("Russian invoice title must not appear in the invoice PDF", ruFlat.contains(ruTitle))
        assertTrue("Invoice number", ruFlat.contains("INV-002"))
        assertTrue("English balance label", ruFlat.contains(enContext.getString(R.string.pdf_balance_due)))
        assertFalse("Russian balance label must not appear in the invoice PDF", ruFlat.contains(ruContext.getString(R.string.pdf_balance_due)))
        assertTrue("Cyrillic text in notes", ruFlat.contains("Спасибо за сотрудничество"))
        assertTrue("Russian payment instructions", ruFlat.contains("Оплатите банковским переводом"))
        assertTrue("English total money", ruFlat.contains(normalize(formatMoney(13_000, "GBP", enLocale))))
        assertTrue("Continued header on later pages", ruFlat.contains(enTitle))
        assertFalse("Worker name must never appear in the invoice", ruFlat.contains("Ruth Secret", ignoreCase = true))
        assertFalse("Worker share wording must never appear in the invoice", ruFlat.contains("50%"))
    }

    @Test
    fun earningsReportPdf_isA4AndShowsWorkerSharesInBothLanguages() = runBlocking {
        val (clientId, ownerId) = seedClientAndColleague()
        val jobId = saveCompletedJob(clientId, ownerId, "Deep clean, kitchen and stairs")
        repo.savePayment(
            com.worklog.app.data.repository.PaymentInput(
                jobId = jobId,
                date = day,
                amountMinor = 4000,
                method = PaymentMethod.CASH,
                reference = "CASH-1",
            ),
        )
        val jobs = repo.observeJobItems().first()
        val report = BuildEarningsReportUseCase.build(DateRange.ALL_TIME, jobs, "GBP")
        assertEquals(1, report.jobsCount)
        assertEquals(13_000L, report.totalGeneratedMinor)
        assertEquals(6500L, report.myEarningsMinor)
        assertEquals(6500L, report.colleagueEarningsMinor)

        val generator = EarningsReportPdfGenerator(context)
        for (tag in listOf("en", "lt", "ru")) {
            val bytes = generator.generate(report, tag)
            assertEquals("%PDF-", String(bytes, 0, 5, Charsets.US_ASCII))
            val file = writePdf("report-$tag.pdf", bytes)
            val lc = localizedContext(context, tag)
            val locale = localeFor(tag)
            val (pages, text) = extractText(file)
            renderAndInspect(file, pages)
            val flat = normalize(text)
            assertTrue("Report title in $tag", flat.contains(lc.getString(R.string.pdf_report_title)))
            assertTrue("Report total in $tag: $flat", flat.contains(normalize(formatMoney(13_000, "GBP", locale))))
            assertTrue("Owner share in $tag: $flat", flat.contains(normalize(formatMoney(6500, "GBP", locale))))
            assertTrue("Internal report must show colleague name", flat.contains("Ruth Secret"))
            assertTrue("Internal report shows worker section", flat.contains(lc.getString(R.string.pdf_report_by_worker)))
        }
    }
}
