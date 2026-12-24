package com.worklog.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.WorkedWith
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DemoDataServiceTest {

    private lateinit var database: WorkLogDatabase
    private lateinit var repo: WorkLogRepository

    @Before
    fun setUp() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, WorkLogDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = WorkLogRepository(database)
        repo.initialize()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun loadAndRemoveDemoData_keepsRealRecordsAndClearsOnlyDemoSettings() = runBlocking {
        val realClient = repo.saveClient(ClientInput(name = "Real Client", email = "real@example.test"), null)
        val owner = repo.dao.getOwnerWorker()!!.id
        val realJob = repo.saveJob(
            JobInput(
                jobDate = LocalDate.now().toEpochDay(),
                clientId = realClient,
                description = "Real job",
                workedWith = WorkedWith.ALONE,
                hours = BigDecimal("2"),
                hourlyRateMinor = 5000,
                status = JobStatus.COMPLETED,
                workers = listOf(JobWorkerInput(owner, BigDecimal("100"))),
            ),
            null,
        )

        val service = DemoDataService(repo)
        val loaded = service.load()

        assertEquals(2, loaded.clients)
        assertEquals(2, loaded.workers)
        assertEquals(3, loaded.jobs)
        assertEquals(2, loaded.payments)
        assertEquals(2, loaded.invoices)
        assertTrue(loaded.keys.contains("client:" + repo.dao.getAllClients().first { it.name == DemoDataDefaults.CLIENT_CAFE }.id))

        assertEquals(3, repo.dao.getAllClients().size)
        assertEquals(4, repo.dao.getAllJobs().size)
        assertEquals(3, repo.dao.getAllWorkers().size)
        assertEquals(2, repo.dao.getAllInvoices().size)
        assertEquals(2, repo.dao.getAllPayments().size)
        assertEquals(DemoDataDefaults.BUSINESS_NAME, repo.getSettingsOrDefault().businessName)
        assertEquals(DemoDataDefaults.EMAIL, repo.getSettingsOrDefault().email)

        val demoCafe = repo.dao.getAllClients().first { it.name == DemoDataDefaults.CLIENT_CAFE }
        val demoInvoices = repo.dao.getAllInvoices().filter { it.clientId == demoCafe.id }
        assertEquals(1, demoInvoices.size)
        assertEquals("en", demoInvoices.single().language)
        assertEquals(setOf("en"), repo.dao.getAllInvoices().map { it.language }.toSet())
        assertEquals("SENT", demoInvoices.single().baseStatus)

        val removal = repo.removeDemoData(loaded.keys)
        assertEquals(2, removal.clients)
        assertEquals(2, removal.workers)
        assertEquals(3, removal.jobs)
        assertEquals(2, removal.payments)
        assertEquals(2, removal.invoices)

        // Real records survive. Demo rows, invoices and payments are gone.
        assertEquals(listOf("Real Client"), repo.dao.getAllClients().map { it.name })
        assertEquals(listOf(realJob), repo.dao.getAllJobs().map { it.id })
        assertEquals(realJob, repo.dao.getAllJobs().single().id)
        assertEquals(1, repo.dao.getAllWorkers().size) // only the owner remains; demo colleagues are gone
        assertTrue(repo.dao.getAllInvoices().isEmpty())
        assertTrue(repo.dao.getAllPayments().isEmpty())

        // Business fields filled by demo data are blank again.
        val settings = repo.getSettingsOrDefault()
        assertEquals("", settings.businessName)
        assertEquals("", settings.address)
        assertEquals("", settings.email)
        assertEquals("", settings.phone)
        assertEquals("", settings.orgNumber)
        assertEquals("", settings.bankAccount)
        assertEquals("GBP", settings.currency)

        // Loading again works after removal and leaves real data in place.
        val second = service.load()
        assertFalse(second.keys.isEmpty())
        assertEquals(2, second.clients)
        assertEquals(1, repo.dao.getAllJobs().count { it.id == realJob })
        repo.removeDemoData(second.keys)
        assertEquals(listOf("Real Client"), repo.dao.getAllClients().map { it.name })
        assertEquals(listOf(realJob), repo.dao.getAllJobs().map { it.id })
    }

    @Test
    fun removeDemoData_keepsExistingBusinessSettingsAndDemoClientUsedByRealJob() = runBlocking {
        repo.saveSettings(
            repo.getSettingsOrDefault().copy(
                businessName = "My Real Business",
                ownerName = "Real Owner",
                address = "Real Address",
                email = "owner@example.test",
                bankAccount = "REAL-BANK",
            ),
        )
        val service = DemoDataService(repo)
        val loaded = service.load()
        val cafe = repo.dao.getAllClients().first { it.name == DemoDataDefaults.CLIENT_CAFE }

        // The user adds a real job to a demo client after loading demo data.
        val owner = repo.dao.getOwnerWorker()!!.id
        val realJobOnDemoClient = repo.saveJob(
            JobInput(
                jobDate = LocalDate.now().toEpochDay(),
                clientId = cafe.id,
                description = "My real job on demo client",
                workedWith = WorkedWith.ALONE,
                hours = BigDecimal("1"),
                hourlyRateMinor = 4000,
                status = JobStatus.SCHEDULED,
                workers = listOf(JobWorkerInput(owner, BigDecimal("100"))),
            ),
            null,
        )

        val removal = repo.removeDemoData(loaded.keys)
        assertEquals(3, removal.jobs) // only the three demo jobs
        assertEquals(1, repo.dao.getAllJobs().size)
        assertEquals(realJobOnDemoClient, repo.dao.getAllJobs().single().id)
        // The demo client stays because a real job still uses it.
        assertEquals(1, removal.clients)
        assertEquals(cafe.id, repo.dao.getClient(cafe.id)!!.id)

        // Existing real business settings are never overwritten by demo defaults.
        val settings = repo.getSettingsOrDefault()
        assertEquals("My Real Business", settings.businessName)
        assertEquals("Real Owner", settings.ownerName)
        assertEquals("Real Address", settings.address)
        assertEquals("owner@example.test", settings.email)
        assertEquals("REAL-BANK", settings.bankAccount)
    }
}
