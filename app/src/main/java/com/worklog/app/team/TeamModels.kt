package com.worklog.app.team

import com.worklog.app.data.database.TeamDayOffEntity
import com.worklog.app.data.database.TeamJobEntity
import com.worklog.app.data.database.TeamPaymentEntity
import com.worklog.app.data.database.TeamWorkEntryEntity
import kotlinx.serialization.Serializable

@Serializable
data class TeamSession(
    val serverUrl: String,
    val teamId: String,
    val teamName: String,
    val memberId: String,
    val memberName: String,
    val role: String,
    val token: String,
    val inviteCode: String,
    val lastSeq: Long = 0,
    /** Email linked to this account for sign-in on a new phone, or blank. */
    val email: String = "",
    /** True while the owner has not accepted this join request yet. */
    val pending: Boolean = false,
) {
    val isOwner: Boolean get() = role == "owner"
}

@Serializable
data class TeamInfoDto(
    val teamId: String,
    val teamName: String,
    val memberId: String,
    val memberName: String,
    val role: String,
    val inviteCode: String,
    val email: String = "",
    /** True while the owner has not accepted this join request yet. */
    val pending: Boolean = false,
)

object TeamMemberStatus {
    const val ACTIVE = "active"
    const val PENDING = "pending"
}

@Serializable
data class TeamMemberDto(
    val id: String,
    val name: String,
    val role: String,
    val joinedAt: Long = 0,
    /** active, or pending while the owner has not accepted the join request. */
    val status: String = TeamMemberStatus.ACTIVE,
)

@Serializable
data class AuthResponse(
    val token: String,
    val session: TeamInfoDto,
    val members: List<TeamMemberDto> = emptyList(),
    val seq: Long = 0,
)

@Serializable
data class CreateTeamRequest(val name: String, val ownerName: String)

@Serializable
data class JoinTeamRequest(val inviteCode: String, val name: String)

@Serializable
data class InviteResponse(val inviteCode: String)

@Serializable
data class TeamInfoResponse(
    val session: TeamInfoDto,
    val members: List<TeamMemberDto> = emptyList(),
    val seq: Long = 0,
)

@Serializable
data class TeamJobDto(
    val id: String,
    val title: String,
    val description: String = "",
    val address: String = "",
    val workDate: Long,
    val currency: String = "GBP",
    val createdBy: String = "",
    val createdByName: String = "",
    val updatedAt: Long,
    val deleted: Boolean = false,
    val assignedUids: List<String> = emptyList(),
    /** Minutes from midnight (0..1440); -1 means not set. */
    val startMinute: Int = -1,
    val endMinute: Int = -1,
    val contactName: String = "",
    val contactPhone: String = "",
    val amountToCollectMinor: Long = 0,
    /** planned, started, done or cancelled. */
    val status: String = TeamJobStatus.PLANNED,
)

object TeamJobStatus {
    const val PLANNED = "planned"
    const val STARTED = "started"
    const val DONE = "done"
    const val CANCELLED = "cancelled"
    val ALL = listOf(PLANNED, STARTED, DONE, CANCELLED)
}

@Serializable
data class TeamEntryDto(
    val id: String,
    val jobId: String,
    val memberId: String = "",
    val memberName: String = "",
    val workDate: Long,
    val minutes: Int,
    val expenseMinor: Long = 0,
    val note: String = "",
    val updatedAt: Long,
    val deleted: Boolean = false,
)

@Serializable
data class TeamPaymentDto(
    val id: String,
    val jobId: String,
    val workerUid: String = "",
    val workerName: String = "",
    /** Signed minor units: positive for a payment, negative for a correction. */
    val amountMinor: Long,
    val currency: String = "GBP",
    /** cash, card or transfer. */
    val method: String = TeamPaymentMethod.CASH,
    /** Time the worker got the money, in epoch milliseconds. */
    val paidAt: Long,
    val note: String = "",
    /** payment or correction. */
    val kind: String = TeamPaymentKind.PAYMENT,
    /** For a correction: the id of the payment it corrects. */
    val correctsId: String = "",
    /** Set by the owner when the cash is handed over; 0 means not handed over yet. */
    val cashHandedOverAt: Long = 0,
    /** Set by the owner when the record is checked. */
    val ownerConfirmed: Boolean = false,
)

@Serializable
data class TeamDayOffDto(
    val id: String,
    val memberId: String = "",
    val memberName: String = "",
    /** Epoch day the worker cannot work. */
    val workDate: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
)

object TeamPaymentMethod {
    const val CASH = "cash"
    const val CARD = "card"
    const val TRANSFER = "transfer"
    val ALL = listOf(CASH, CARD, TRANSFER)
}

object TeamPaymentKind {
    const val PAYMENT = "payment"
    const val CORRECTION = "correction"
}

@Serializable
data class SyncRequest(
    val since: Long,
    val jobs: List<TeamJobDto>,
    val entries: List<TeamEntryDto>,
)

@Serializable
data class SyncResponse(
    val seq: Long,
    val jobs: List<TeamJobDto> = emptyList(),
    val entries: List<TeamEntryDto> = emptyList(),
    val members: List<TeamMemberDto> = emptyList(),
    /** True when [jobs] is the complete list of jobs assigned to this worker (full replace). */
    val jobsFullReplace: Boolean = false,
    /** Payments visible to this member: all for the owner, own records for a worker. */
    val payments: List<TeamPaymentDto> = emptyList(),
    /** Days off visible to this member: all for the owner, own days for a worker. */
    val daysOff: List<TeamDayOffDto> = emptyList(),
    /** True when [daysOff] is the complete list of days off of this worker (full replace). */
    val daysOffFullReplace: Boolean = false,
)

@Serializable
data class ErrorResponse(val error: String = "")

fun TeamInfoDto.toSession(
    serverUrl: String,
    token: String,
    lastSeq: Long = 0,
    email: String = this.email,
) = TeamSession(
    serverUrl = serverUrl,
    teamId = teamId,
    teamName = teamName,
    memberId = memberId,
    memberName = memberName,
    role = role,
    token = token,
    inviteCode = inviteCode,
    lastSeq = lastSeq,
    email = email,
    pending = this.pending,
)

fun TeamJobEntity.assignedList(): List<String> =
    assignedUids.split(',').map { it.trim() }.filter { it.isNotEmpty() }

fun encodeAssignedUids(uids: List<String>): String =
    uids.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(",")

/** One day-off document per member and day, so marking the same day again updates that row. */
fun dayOffId(memberId: String, workDate: Long): String = "${memberId}_$workDate"

fun TeamJobEntity.toDto() = TeamJobDto(
    id = id,
    title = title,
    description = description,
    address = address,
    workDate = workDate,
    currency = currency,
    createdBy = createdBy,
    createdByName = createdByName,
    updatedAt = updatedAt,
    deleted = deleted,
    assignedUids = assignedList(),
    startMinute = startMinute,
    endMinute = endMinute,
    contactName = contactName,
    contactPhone = contactPhone,
    amountToCollectMinor = amountToCollectMinor,
    status = status,
)

fun TeamWorkEntryEntity.toDto() = TeamEntryDto(
    id = id,
    jobId = jobId,
    memberId = memberId,
    memberName = memberName,
    workDate = workDate,
    minutes = minutes,
    expenseMinor = expenseMinor,
    note = note,
    updatedAt = updatedAt,
    deleted = deleted,
)

fun TeamPaymentEntity.toDto() = TeamPaymentDto(
    id = id,
    jobId = jobId,
    workerUid = workerUid,
    workerName = workerName,
    amountMinor = amountMinor,
    currency = currency,
    method = method,
    paidAt = paidAt,
    note = note,
    kind = kind,
    correctsId = correctsId,
    cashHandedOverAt = cashHandedOverAt,
    ownerConfirmed = ownerConfirmed,
)

fun TeamJobDto.toEntity(teamId: String, dirty: Boolean = false, serverSeq: Long = 0) = TeamJobEntity(
    id = id,
    teamId = teamId,
    title = title,
    description = description,
    address = address,
    workDate = workDate,
    currency = currency,
    createdBy = createdBy,
    createdByName = createdByName,
    updatedAt = updatedAt,
    deleted = deleted,
    dirty = dirty,
    assignedUids = encodeAssignedUids(assignedUids),
    startMinute = startMinute,
    endMinute = endMinute,
    contactName = contactName,
    contactPhone = contactPhone,
    amountToCollectMinor = amountToCollectMinor,
    status = status,
    serverSeq = serverSeq,
)

fun TeamEntryDto.toEntity(teamId: String, dirty: Boolean = false) = TeamWorkEntryEntity(
    id = id,
    teamId = teamId,
    jobId = jobId,
    memberId = memberId,
    memberName = memberName,
    workDate = workDate,
    minutes = minutes,
    expenseMinor = expenseMinor,
    note = note,
    updatedAt = updatedAt,
    deleted = deleted,
    dirty = dirty,
)

fun TeamPaymentDto.toEntity(
    teamId: String,
    dirty: Boolean = false,
    updatedAt: Long = paidAt,
    linkedPaymentId: Long? = null,
) = TeamPaymentEntity(
    id = id,
    teamId = teamId,
    jobId = jobId,
    workerUid = workerUid,
    workerName = workerName,
    amountMinor = amountMinor,
    currency = currency,
    method = method,
    paidAt = paidAt,
    note = note,
    kind = kind,
    correctsId = correctsId,
    cashHandedOverAt = cashHandedOverAt,
    ownerConfirmed = ownerConfirmed,
    updatedAt = updatedAt,
    dirty = dirty,
    linkedPaymentId = linkedPaymentId,
)

fun TeamDayOffEntity.toDto() = TeamDayOffDto(
    id = id,
    memberId = memberId,
    memberName = memberName,
    workDate = workDate,
    updatedAt = updatedAt,
    deleted = deleted,
)

fun TeamDayOffDto.toEntity(teamId: String, dirty: Boolean = false) = TeamDayOffEntity(
    id = id,
    teamId = teamId,
    memberId = memberId,
    memberName = memberName,
    workDate = workDate,
    updatedAt = updatedAt,
    deleted = deleted,
    dirty = dirty,
)

enum class TeamError {
    INVALID_INPUT,
    INVITE_INVALID,
    UNAUTHORIZED,
    FORBIDDEN,
    NOT_FOUND,
    OWNER_CANNOT_LEAVE,
    TEAM_FULL,
    NETWORK,
    SERVER,
    EMAIL_IN_USE,
    BAD_CREDENTIALS,
    NO_TEAM,
    /** The owner declined this join request while this phone waited for an answer. */
    REQUEST_DECLINED,
    /** The server refused the owner's team delete (usually the new rules are not published yet). */
    DELETE_REFUSED,
}

class TeamException(val error: TeamError, cause: Throwable? = null) : Exception(error.name, cause)

data class TeamJobItem(
    val job: TeamJobEntity,
    val entries: List<TeamWorkEntryEntity>,
) {
    val totalMinutes: Int get() = entries.sumOf { it.minutes }
    val totalExpenseMinor: Long get() = entries.sumOf { it.expenseMinor }

    fun minutesFor(memberId: String): Int = entries.filter { it.memberId == memberId }.sumOf { it.minutes }
    fun expensesFor(memberId: String): Long = entries.filter { it.memberId == memberId }.sumOf { it.expenseMinor }
}

data class TeamSyncResult(
    val members: List<TeamMemberDto> = emptyList(),
    val newJobs: List<TeamJobDto> = emptyList(),
    val changedJobs: List<TeamJobDto> = emptyList(),
    val cancelledJobs: List<TeamJobDto> = emptyList(),
)

/** Net money recorded for a job (payments plus negative corrections). */
fun netPaidForJob(payments: List<TeamPaymentEntity>, jobId: String): Long =
    payments.filter { it.jobId == jobId }.sumOf { it.amountMinor }

/** What is left of a payment after its corrections. */
fun correctablePart(original: TeamPaymentEntity, payments: List<TeamPaymentEntity>): Long =
    original.amountMinor + payments
        .filter { it.kind == TeamPaymentKind.CORRECTION && it.correctsId == original.id }
        .sumOf { it.amountMinor }

/** True when the cash is with the owner. A correction follows the payment that it corrects. */
fun isCashHandedOver(payment: TeamPaymentEntity, payments: List<TeamPaymentEntity>): Boolean =
    payment.cashHandedOverAt > 0L ||
        (
            payment.kind == TeamPaymentKind.CORRECTION &&
                payments.any { it.id == payment.correctsId && it.cashHandedOverAt > 0L }
            )

/** Cash that was collected and is not yet marked as handed over to the owner. */
fun outstandingCashByCurrency(payments: List<TeamPaymentEntity>, workerUid: String? = null): Map<String, Long> =
    payments
        .filter { it.method == TeamPaymentMethod.CASH && !isCashHandedOver(it, payments) }
        .filter { workerUid == null || it.workerUid == workerUid }
        .groupBy { it.currency }
        .mapValues { (_, rows) -> rows.sumOf { it.amountMinor } }
        .filterValues { it != 0L }

/** True when a finished job has no payment record at all. */
fun doneJobHasNoPayment(job: TeamJobEntity, payments: List<TeamPaymentEntity>): Boolean =
    !job.deleted && job.status == TeamJobStatus.DONE &&
        payments.none { it.jobId == job.id && it.kind == TeamPaymentKind.PAYMENT }

/** True when the recorded money for a job differs from the amount the owner asked to collect. */
fun jobAmountDiffers(job: TeamJobEntity, payments: List<TeamPaymentEntity>): Boolean {
    if (job.deleted || job.amountToCollectMinor <= 0) return false
    val rows = payments.filter { it.jobId == job.id }
    return rows.isNotEmpty() &&
        (rows.any { it.currency != job.currency } || rows.sumOf { it.amountMinor } != job.amountToCollectMinor)
}
