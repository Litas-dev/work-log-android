package com.worklog.app.data.repository

import com.worklog.app.domain.model.AppLanguage
import com.worklog.app.domain.model.JobStatus
import com.worklog.app.domain.model.PaymentMethod
import com.worklog.app.domain.model.RepeatRule
import com.worklog.app.domain.model.WorkedWith
import java.math.BigDecimal

data class ClientInput(
    val name: String,
    val companyName: String = "",
    val contactPerson: String = "",
    val email: String = "",
    val phone: String = "",
    val billingAddress: String = "",
    val orgNumber: String = "",
    val defaultHourlyRateMinor: Long? = null,
    val notes: String = "",
)

data class WorkerInput(
    val name: String,
    val contact: String = "",
    val defaultPercentage: BigDecimal? = null,
    val notes: String = "",
)

data class JobWorkerInput(
    val workerId: Long,
    val percentage: BigDecimal,
)

data class JobInput(
    val jobDate: Long,
    val clientId: Long?,
    val address: String = "",
    val description: String,
    val workedWith: WorkedWith,
    val hours: BigDecimal,
    val hourlyRateMinor: Long,
    val additionalExpensesMinor: Long = 0,
    val notes: String = "",
    val status: JobStatus,
    val includeExpensesInSplit: Boolean = true,
    val workers: List<JobWorkerInput>,
    /** Miles or kilometres driven (unit from settings). */
    val distance: Double = 0.0,
    /** Adds VAT at the business rate. Only used when the business is VAT registered. */
    val addVat: Boolean = false,
    val repeat: RepeatRule = RepeatRule.NONE,
)

/** One invoice for several finished jobs of one client. */
data class ClientInvoiceInput(
    val clientId: Long,
    val jobIds: List<Long>,
    val invoiceDate: Long,
    val dueDate: Long,
    val language: AppLanguage,
    val notes: String = "",
    val paymentInstructions: String = "",
)

/** A payment for a whole invoice. For invoices that cover several jobs it is shared out by the app. */
data class InvoicePaymentInput(
    val invoiceId: Long,
    val date: Long,
    val amountMinor: Long,
    val method: PaymentMethod,
    val reference: String = "",
)

data class PaymentInput(
    val jobId: Long,
    val invoiceId: Long? = null,
    val date: Long,
    val amountMinor: Long,
    val method: PaymentMethod,
    val reference: String = "",
    val notes: String = "",
)

data class InvoiceInput(
    val jobId: Long,
    val invoiceDate: Long,
    val dueDate: Long,
    val language: AppLanguage,
    val billingAmountMinor: Long,
    val notes: String = "",
    val paymentInstructions: String = "",
    val saveAsDraft: Boolean = false,
    val allowAdditionalInvoice: Boolean = false,
)

/**
 * Edits to an invoice before it is sent. [billingAmountMinor] is null for a combined invoice
 * that covers several jobs; its amount always follows those jobs.
 */
data class InvoiceEditInput(
    val invoiceDate: Long,
    val dueDate: Long,
    val language: AppLanguage,
    val billingAmountMinor: Long? = null,
    val notes: String = "",
    val paymentInstructions: String = "",
)
