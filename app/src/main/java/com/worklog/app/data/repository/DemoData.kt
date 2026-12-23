package com.worklog.app.data.repository

import com.worklog.app.domain.model.AppLanguage
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.PaymentMethod
import com.worklog.app.domain.model.WorkedWith
import java.math.BigDecimal
import java.time.LocalDate

/** Values used to fill blank business fields when demo data is loaded. */
object DemoDataDefaults {
    const val BUSINESS_NAME = "Demo Business"
    const val OWNER_NAME = "Demo Owner"
    const val ADDRESS = "1 Demo Street, London"
    const val EMAIL = "demo@example.test"
    const val PHONE = "020 0000 0000"
    const val ORG_NUMBER = "DEMO-0001"
    const val BANK_ACCOUNT = "GB00 DEMO 1234 5678"

    const val CLIENT_CAFE = "Demo – Harbour Café"
    const val CLIENT_OFFICE = "Demo – Bright Offices Ltd"
    const val WORKER_ALEX = "Demo – Alex Morgan"
    const val WORKER_SAM = "Demo – Sam Taylor"
    const val JOB_CLEAN = "Demo – Kitchen deep clean"
    const val JOB_WINDOWS = "Demo – Office windows"
    const val JOB_SCHEDULED = "Demo – Café floor polish"
}

data class DemoDataLoadResult(
    val keys: Set<String>,
    val clients: Int,
    val workers: Int,
    val jobs: Int,
    val payments: Int,
    val invoices: Int,
)

data class DemoDataRemoval(
    val clients: Int = 0,
    val workers: Int = 0,
    val jobs: Int = 0,
    val payments: Int = 0,
    val invoices: Int = 0,
)

/**
 * Creates a small, realistic set of demo records through the normal repository validation.
 * Every created row has an ID key that is stored in preferences, so removal deletes only
 * these demo rows and leaves real user data in place.
 */
class DemoDataService(private val repo: WorkLogRepository) {

    suspend fun load(languageTag: String): DemoDataLoadResult {
        repo.initialize()
        val keys = mutableSetOf<String>()

        val original = repo.getSettingsOrDefault()
        var candidate = original
        if (candidate.businessName.isBlank()) {
            candidate = candidate.copy(businessName = DemoDataDefaults.BUSINESS_NAME)
            keys += "setting:businessName"
        }
        if (candidate.address.isBlank()) {
            candidate = candidate.copy(address = DemoDataDefaults.ADDRESS)
            keys += "setting:address"
        }
        if (candidate.email.isBlank()) {
            candidate = candidate.copy(email = DemoDataDefaults.EMAIL)
            keys += "setting:email"
        }
        if (candidate.phone.isBlank()) {
            candidate = candidate.copy(phone = DemoDataDefaults.PHONE)
            keys += "setting:phone"
        }
        if (candidate.orgNumber.isBlank()) {
            candidate = candidate.copy(orgNumber = DemoDataDefaults.ORG_NUMBER)
            keys += "setting:orgNumber"
        }
        if (candidate.bankAccount.isBlank()) {
            candidate = candidate.copy(bankAccount = DemoDataDefaults.BANK_ACCOUNT)
            keys += "setting:bankAccount"
        }
        if (candidate != original) repo.saveSettings(candidate)
        val settings = repo.getSettingsOrDefault()

        val ownerId = repo.dao.getOwnerWorker()?.id ?: error("Owner worker is missing")
        val alexId = repo.saveWorker(
            WorkerInput(
                name = DemoDataDefaults.WORKER_ALEX,
                contact = "alex@example.test",
                defaultPercentage = BigDecimal("40"),
                notes = "Demo colleague",
            ),
            null,
        )
        keys += "worker:$alexId"
        val samId = repo.saveWorker(
            WorkerInput(
                name = DemoDataDefaults.WORKER_SAM,
                contact = "sam@example.test",
                defaultPercentage = BigDecimal("50"),
                notes = "Demo colleague",
            ),
            null,
        )
        keys += "worker:$samId"

        val cafeId = repo.saveClient(
            ClientInput(
                name = DemoDataDefaults.CLIENT_CAFE,
                companyName = "Harbour Café Ltd",
                contactPerson = "Mia Brown",
                email = "cafe@example.test",
                phone = "020 0000 0001",
                billingAddress = "1 Harbour Road, London",
                defaultHourlyRateMinor = 2800,
                notes = "Demo client",
            ),
            null,
        )
        keys += "client:$cafeId"
        val officeId = repo.saveClient(
            ClientInput(
                name = DemoDataDefaults.CLIENT_OFFICE,
                companyName = "Bright Offices Ltd",
                contactPerson = "Tom Green",
                email = "office@example.test",
                phone = "020 0000 0002",
                billingAddress = "8 King Street, London",
                defaultHourlyRateMinor = 3000,
                notes = "Demo client",
            ),
            null,
        )
        keys += "client:$officeId"

        val today = LocalDate.now().toEpochDay()
        val language = AppLanguage.fromTag(languageTag)

        // Completed job with a colleague split: 6 h x 28.00 + 12.00 expenses = 180.00.
        val cleanJobId = repo.saveJob(
            JobInput(
                jobDate = today - 2,
                clientId = cafeId,
                address = "1 Harbour Road, London",
                description = DemoDataDefaults.JOB_CLEAN,
                workedWith = WorkedWith.WITH_COLLEAGUE,
                hours = BigDecimal("6"),
                hourlyRateMinor = 2800,
                additionalExpensesMinor = 1200,
                notes = "Demo job with expenses and a 60/40 split.",
                status = JobStatus.COMPLETED,
                includeExpensesInSplit = true,
                workers = listOf(
                    JobWorkerInput(ownerId, BigDecimal("60")),
                    JobWorkerInput(alexId, BigDecimal("40")),
                ),
            ),
            null,
        )
        keys += "job:$cleanJobId"
        val payment1 = repo.savePayment(
            PaymentInput(
                jobId = cleanJobId,
                date = today - 1,
                amountMinor = 10_000,
                method = PaymentMethod.BANK_TRANSFER,
                reference = "DEMO-PAY-1",
                notes = "Demo partial payment",
            ),
        )
        keys += "payment:$payment1"
        val invoice1 = repo.createInvoice(
            InvoiceInput(
                jobId = cleanJobId,
                invoiceDate = today - 2,
                dueDate = today + settings.defaultPaymentTermsDays.coerceAtLeast(1),
                language = language,
                billingAmountMinor = 18_000,
                notes = "Demo invoice – thank you for your business.",
                paymentInstructions = "Demo: bank transfer, reference your invoice number.",
            ),
        )
        keys += "invoice:$invoice1"
        repo.updateInvoiceStatus(invoice1, com.worklog.app.domain.model.InvoiceBaseStatus.SENT)

        // Completed and fully paid job with the owner at 100%: 3 h x 30.00 = 90.00.
        val windowsJobId = repo.saveJob(
            JobInput(
                jobDate = today - 5,
                clientId = officeId,
                address = "8 King Street, London",
                description = DemoDataDefaults.JOB_WINDOWS,
                workedWith = WorkedWith.ALONE,
                hours = BigDecimal("3"),
                hourlyRateMinor = 3000,
                additionalExpensesMinor = 0,
                notes = "Demo job with a paid invoice.",
                status = JobStatus.COMPLETED,
                includeExpensesInSplit = true,
                workers = listOf(JobWorkerInput(ownerId, BigDecimal("100"))),
            ),
            null,
        )
        keys += "job:$windowsJobId"
        val invoice2 = repo.createInvoice(
            InvoiceInput(
                jobId = windowsJobId,
                invoiceDate = today - 5,
                dueDate = today + settings.defaultPaymentTermsDays.coerceAtLeast(1),
                language = language,
                billingAmountMinor = 9000,
                notes = "Demo invoice – paid in full.",
                paymentInstructions = "Demo: bank transfer, reference your invoice number.",
            ),
        )
        keys += "invoice:$invoice2"
        val payment2 = repo.savePayment(
            PaymentInput(
                jobId = windowsJobId,
                invoiceId = invoice2,
                date = today - 3,
                amountMinor = 9000,
                method = PaymentMethod.CARD,
                reference = "DEMO-PAY-2",
                notes = "Demo full payment",
            ),
        )
        keys += "payment:$payment2"
        repo.updateInvoiceStatus(invoice2, com.worklog.app.domain.model.InvoiceBaseStatus.SENT)

        // Upcoming scheduled job with a second colleague: 4 h x 28.00 = 112.00.
        val scheduledJobId = repo.saveJob(
            JobInput(
                jobDate = today + 3,
                clientId = cafeId,
                address = "1 Harbour Road, London",
                description = DemoDataDefaults.JOB_SCHEDULED,
                workedWith = WorkedWith.WITH_COLLEAGUE,
                hours = BigDecimal("4"),
                hourlyRateMinor = 2800,
                additionalExpensesMinor = 0,
                notes = "Demo scheduled job.",
                status = JobStatus.SCHEDULED,
                includeExpensesInSplit = true,
                workers = listOf(
                    JobWorkerInput(ownerId, BigDecimal("50")),
                    JobWorkerInput(samId, BigDecimal("50")),
                ),
            ),
            null,
        )
        keys += "job:$scheduledJobId"

        return DemoDataLoadResult(
            keys = keys,
            clients = 2,
            workers = 2,
            jobs = 3,
            payments = 2,
            invoices = 2,
        )
    }
}
