package com.worklog.app.localisation

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.worklog.app.R
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.repository.ClientInput
import com.worklog.app.data.repository.InvoiceInput
import com.worklog.app.data.repository.JobInput
import com.worklog.app.data.repository.JobWorkerInput
import com.worklog.app.data.repository.WorkLogRepository
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.WorkedWith
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate

/** Invoices, invoice emails and invoice previews are always English, whatever the app language. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InvoiceEnglishTest {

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

    @Test
    fun invoiceEmailAndLegacyStoredLanguage_stayEnglishWhateverTheAppLanguage() = runBlocking {
        val clientId = repo.saveClient(ClientInput(name = "Acme Ltd", email = "jane@acme.test"), null)
        val ownerId = repo.dao.getOwnerWorker()!!.id
        val jobId = repo.saveJob(
            JobInput(
                jobDate = day,
                clientId = clientId,
                description = "Уборка и мытьё окон",
                workedWith = WorkedWith.ALONE,
                hours = BigDecimal("4"),
                hourlyRateMinor = 3000,
                status = JobStatus.COMPLETED,
                workers = listOf(JobWorkerInput(ownerId, BigDecimal("100"))),
            ),
            null,
        )
        val invoiceId = repo.createInvoice(
            InvoiceInput(
                jobId = jobId,
                invoiceDate = day,
                dueDate = day + 14,
                billingAmountMinor = 12_000,
            ),
        )
        assertEquals("en", repo.dao.getInvoice(invoiceId)!!.language)

        // Older app versions stored the chosen invoice language. Output must stay English anyway.
        repo.dao.updateInvoice(repo.dao.getInvoice(invoiceId)!!.copy(language = "ru"))
        val item = repo.getInvoiceForPdf(invoiceId)
        assertEquals("ru", item.invoice.language)

        val ruContext = localizedContext(context, "ru")
        val enContext = localizedContext(context, "en")
        val expectedSubject = enContext.getString(R.string.email_subject, "INV-001", "Уборка и мытьё окон")
        val expectedBody = enContext.getString(R.string.email_body, "INV-001", "Jonas Jonaitis\nExample Cleaning Ltd")
        assertEquals(expectedSubject, invoiceEmailSubject(ruContext, item))
        assertEquals(expectedBody, invoiceEmailBody(ruContext, item))
        assertFalse(
            "Legacy stored language must not translate the email",
            invoiceEmailSubject(ruContext, item).contains("Счёт"),
        )
    }
}
