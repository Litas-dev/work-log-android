package com.worklog.app.team

import com.worklog.app.data.database.TeamJobEntity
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
)

@Serializable
data class TeamMemberDto(
    val id: String,
    val name: String,
    val role: String,
    val joinedAt: Long = 0,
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
)

@Serializable
data class ErrorResponse(val error: String = "")

fun TeamInfoDto.toSession(serverUrl: String, token: String, lastSeq: Long = 0) = TeamSession(
    serverUrl = serverUrl,
    teamId = teamId,
    teamName = teamName,
    memberId = memberId,
    memberName = memberName,
    role = role,
    token = token,
    inviteCode = inviteCode,
    lastSeq = lastSeq,
)

fun TeamJobEntity.assignedList(): List<String> =
    assignedUids.split(',').map { it.trim() }.filter { it.isNotEmpty() }

fun encodeAssignedUids(uids: List<String>): String =
    uids.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(",")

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
