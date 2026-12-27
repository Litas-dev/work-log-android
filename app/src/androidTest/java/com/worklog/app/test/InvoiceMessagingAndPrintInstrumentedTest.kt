package com.worklog.app.test

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.worklog.app.R
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.repository.ClientInput
import com.worklog.app.data.repository.InvoiceInput
import com.worklog.app.data.repository.JobInput
import com.worklog.app.data.repository.JobWorkerInput
import com.worklog.app.data.repository.WorkLogRepository
import com.worklog.app.data.repository.WorkerInput
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.WorkedWith
import com.worklog.app.localisation.buildInvoiceEmailIntent
import com.worklog.app.localisation.buildInvoiceShareIntent
import com.worklog.app.localisation.invoiceEmailBody
import com.worklog.app.localisation.invoiceEmailSubject
import com.worklog.app.localisation.invoicePdfFileName
import com.worklog.app.localisation.localizedContext
import com.worklog.app.pdf.InvoicePdfGenerator
import com.worklog.app.pdf.InvoicePrintAdapter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate

/**
 * Verifies the share/email/print hand-off on Android:
 *  - email and share intents resolve to a handler and carry the PDF as a readable content URI;
 *  - subject/body are always English, whatever the app language;
 *  - print adapter writes the exact PDF bytes.
 */
@RunWith(AndroidJUnit4::class)
class InvoiceMessagingAndPrintInstrumentedTest {

    private lateinit var context: Context
    private lateinit var database: WorkLogDatabase
    private lateinit var repo: WorkLogRepository

    private val day = LocalDate.of(2026, 12, 19).toEpochDay()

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
                address = "1 Market Street, Leeds",
                email = "billing@example.test",
                bankAccount = "GB12 TEST 1234",
                currency = "GBP",
                defaultInvoicePrefix = "INV-",
                nextInvoiceNumber = 1,
            ),
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun createInvoiceWithRussianJobText(): com.worklog.app.domain.model.InvoiceItem {
        val clientId = repo.saveClient(
            ClientInput(
                name = "Acme Ltd",
                companyName = "Acme Holdings",
                contactPerson = "Jane Smith",
                email = "jane@acme.test",
                billingAddress = "2 River Road, York",
            ),
            null,
        )
        repo.saveWorker(WorkerInput(name = "Ruth Secret", defaultPercentage = BigDecimal("50")), null)
        val ownerId = repo.dao.getOwnerWorker()!!.id
        val ruthId = repo.dao.getAllWorkers().first { !it.isOwner }.id
        val jobId = repo.saveJob(
            JobInput(
                jobDate = day,
                clientId = clientId,
                address = "10 Job Street, Leeds",
                description = "Уборка и мытьё окон",
                workedWith = WorkedWith.WITH_COLLEAGUE,
                hours = BigDecimal("4"),
                hourlyRateMinor = 3000,
                additionalExpensesMinor = 1000,
                status = JobStatus.COMPLETED,
                workers = listOf(
                    JobWorkerInput(ownerId, BigDecimal("50")),
                    JobWorkerInput(ruthId, BigDecimal("50")),
                ),
            ),
            null,
        )
        val invoiceId = repo.createInvoice(
            InvoiceInput(
                jobId = jobId,
                invoiceDate = day,
                dueDate = day + 14,
                billingAmountMinor = 13_000,
                notes = "Спасибо",
                paymentInstructions = "Оплатите переводом",
            ),
        )
        // Older app versions stored the chosen invoice language. Invoice output must stay English.
        repo.dao.updateInvoice(repo.dao.getInvoice(invoiceId)!!.copy(language = "ru"))
        return repo.getInvoiceForPdf(invoiceId)
    }

    private fun writeInvoicePdf(item: com.worklog.app.domain.model.InvoiceItem): Pair<File, ByteArray> {
        // Generate from a Russian-configured context: the invoice PDF must still be English.
        val pdf = InvoicePdfGenerator(localizedContext(context, "ru")).generate(item)
        val dir = File(context.cacheDir, "invoices").apply { mkdirs() }
        val file = File(dir, invoicePdfFileName(item.invoice.invoiceNumber))
        file.writeBytes(pdf)
        return file to pdf
    }

    @Suppress("DEPRECATION")
    private fun readStream(intent: Intent): ByteArray {
        val uri: Uri = intent.getParcelableExtra(Intent.EXTRA_STREAM)
            ?: fail("Intent has no EXTRA_STREAM") as Uri
        assertNotNull(uri)
        return context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: fail("Could not open the attached PDF content URI") as ByteArray
    }

    @Test
    fun invoicePdfIsAttachedAndEmailAndShareIntentsResolveInEnglish() = runBlocking {
        val item = createInvoiceWithRussianJobText()
        assertEquals("INV-001", item.invoice.invoiceNumber)
        // A legacy stored invoice language is ignored by the PDF, email and preview.
        assertEquals("ru", item.invoice.language)
        val (file, pdfBytes) = writeInvoicePdf(item)

        val en = localizedContext(context, "en")
        val ru = localizedContext(context, "ru")
        val expectedSubject = en.getString(R.string.email_subject, "INV-001", "Уборка и мытьё окон")
        val expectedBody = en.getString(R.string.email_body, "INV-001", "Jonas Jonaitis\nExample Cleaning Ltd")
        assertEquals(expectedSubject, invoiceEmailSubject(context, item))
        assertEquals(expectedBody, invoiceEmailBody(context, item))
        // A Russian app context must not change the English invoice email either.
        assertEquals(expectedSubject, invoiceEmailSubject(ru, item))
        assertEquals(expectedBody, invoiceEmailBody(ru, item))
        assertTrue("Invoice email subject must be English", expectedSubject.startsWith("Invoice INV-001"))
        assertFalse("Invoice email subject must not be Russian", expectedSubject.contains("Счёт"))
        assertFalse("Private colleague name must never be in email text", expectedBody.contains("Ruth"))
        assertFalse("Email body must not contain earnings", expectedBody.contains("50%"))

        val emailIntent = buildInvoiceEmailIntent(context, item, file)
        assertEquals(Intent.ACTION_SEND, emailIntent.action)
        assertEquals("application/pdf", emailIntent.type)
        assertArrayEquals(arrayOf("jane@acme.test"), emailIntent.getStringArrayExtra(Intent.EXTRA_EMAIL))
        assertEquals(expectedSubject, emailIntent.getStringExtra(Intent.EXTRA_SUBJECT))
        assertEquals(expectedBody, emailIntent.getStringExtra(Intent.EXTRA_TEXT))
        assertTrue(emailIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertNotNull(emailIntent.clipData)
        assertArrayEquals("Attached content URI must expose the generated PDF bytes", pdfBytes, readStream(emailIntent))
        val emailHandlers = context.packageManager.queryIntentActivities(emailIntent, PackageManager.MATCH_DEFAULT_ONLY)
        assertTrue("Email intent must resolve to a handler", emailHandlers.isNotEmpty())
        assertTrue(
            "Resolved handler should be able to receive the PDF",
            emailHandlers.any { it.activityInfo.packageName == context.packageName || it.activityInfo.packageName.endsWith(".test") },
        )

        val shareIntent = buildInvoiceShareIntent(context, item, file)
        assertEquals(Intent.ACTION_SEND, shareIntent.action)
        assertEquals("application/pdf", shareIntent.type)
        assertEquals(null, shareIntent.getStringArrayExtra(Intent.EXTRA_EMAIL))
        assertEquals(expectedSubject, shareIntent.getStringExtra(Intent.EXTRA_SUBJECT))
        assertTrue(shareIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertNotNull(shareIntent.clipData)
        assertArrayEquals(pdfBytes, readStream(shareIntent))
        val shareHandlers = context.packageManager.queryIntentActivities(shareIntent, PackageManager.MATCH_DEFAULT_ONLY)
        assertTrue("Share intent must resolve to a handler", shareHandlers.isNotEmpty())
    }

    @Test
    fun printAdapterWritesTheExactPdfBytes(): Unit = runBlocking {
        val item = createInvoiceWithRussianJobText()
        val (_, pdfBytes) = writeInvoicePdf(item)
        val adapter = InvoicePrintAdapter(context, "INV-001.pdf", pdfBytes)
        val outFile = File(context.cacheDir, "pdf-test-print.pdf").apply { delete() }

        // Android's PrintDocumentAdapter callback constructors are package-private, so the test
        // verifies the shared adapter logic: document info and the exact bytes written to the
        // print destination. The system print dialog itself is part of the manual device checklist.
        val info = adapter.documentInfo()
        assertEquals("INV-001.pdf", info.name)
        assertEquals(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT, info.contentType)
        assertEquals(PrintDocumentInfo.PAGE_COUNT_UNKNOWN, info.pageCount)

        val pfd = ParcelFileDescriptor.open(
            outFile,
            ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE,
        )
        try {
            adapter.writePdf(pfd)
        } finally {
            pfd.close()
        }
        assertTrue(outFile.length() > 10_000)
        assertArrayEquals("Printed PDF must be byte-identical to the generated invoice", pdfBytes, outFile.readBytes())
        outFile.delete()
        Unit
    }
}
