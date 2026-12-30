package com.worklog.app.team

import androidx.room.withTransaction
import com.worklog.app.data.database.TeamDayOffEntity
import com.worklog.app.data.database.TeamJobEntity
import com.worklog.app.data.database.TeamPaymentEntity
import com.worklog.app.data.database.TeamWorkEntryEntity
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.repository.PreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

interface TeamSessionStore {
    val session: Flow<TeamSession?>
    suspend fun load(): TeamSession?
    suspend fun save(session: TeamSession)
    suspend fun updateLastSeq(teamId: String, seq: Long)
    suspend fun clear()
}

class PreferencesTeamSessionStore(private val preferences: PreferencesRepository) : TeamSessionStore {
    override val session: Flow<TeamSession?> = preferences.teamSession
    override suspend fun load(): TeamSession? = preferences.teamSession.first()
    override suspend fun save(session: TeamSession) = preferences.saveTeamSession(session)
    override suspend fun updateLastSeq(teamId: String, seq: Long) = preferences.updateTeamLastSeq(teamId, seq)
    override suspend fun clear() = preferences.clearTeamSession()
}

/**
 * Team repository on Firebase. [TeamSession.serverUrl] keeps the Firebase project ID, so a
 * session saved by an older app version (the old Node team server) is detected as stale.
 */
class TeamRepository(
    private val database: WorkLogDatabase,
    private val store: TeamSessionStore,
    private val projectId: String = FirebaseTeamApi.DEFAULT_PROJECT_ID,
    private val apiKey: String = "",
) {
    private val dao = database.workLogDao()
    private val syncMutex = Mutex()

    /**
     * An email account without a team (after leaving, or signed in with no team). The next
     * create or join uses it, so the email keeps working for the new team.
     */
    private val _teamlessEmail = MutableStateFlow<String?>(null)

    /**
     * Email of a signed-in account that has no team now: after leaving or removing a team,
     * deleting the team, or an email sign-in that found no team. The Team start screen uses it
     * to offer account deletion.
     */
    val teamlessEmail: StateFlow<String?> = _teamlessEmail

    @Volatile
    private var teamlessAccount: TeamSession? = null
        set(value) {
            field = value
            _teamlessEmail.value = value?.email?.takeIf { it.isNotBlank() }
        }

    val session: Flow<TeamSession?> = store.session

    fun observeJobs(teamId: String): Flow<List<TeamJobEntity>> = dao.observeTeamJobs(teamId)
    fun observeEntries(teamId: String): Flow<List<TeamWorkEntryEntity>> = dao.observeTeamEntries(teamId)
    fun observePayments(teamId: String): Flow<List<TeamPaymentEntity>> = dao.observeTeamPayments(teamId)
    fun observeDaysOff(teamId: String): Flow<List<TeamDayOffEntity>> = dao.observeTeamDaysOff(teamId)

    suspend fun hasSession(): Boolean = store.load() != null

    private fun backend(session: TeamSession?): TeamBackend = TeamBackends.create(projectId, apiKey, session)

    suspend fun createTeam(teamName: String, ownerName: String): TeamSession {
        val name = teamName.trim()
        val owner = ownerName.trim()
        if (name.isEmpty() || name.length > 80 || owner.isEmpty() || owner.length > 80) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        dropStaleSession()
        if (store.load() != null) throw TeamException(TeamError.FORBIDDEN)
        val account = teamlessAccount
        val api = backend(account)
        val response = withContext(Dispatchers.IO) { api.createTeam(name, owner) }
        val session = response.session.toSession(
            projectId, api.refreshToken ?: response.token, email = account?.email.orEmpty(),
        )
        teamlessAccount = null
        clearAllTeamTables()
        store.save(session)
        return session
    }

    suspend fun joinTeam(inviteCode: String, memberName: String): TeamSession {
        val code = inviteCode.trim().uppercase()
        val name = memberName.trim()
        if (code.isEmpty() || name.isEmpty() || name.length > 80) throw TeamException(TeamError.INVALID_INPUT)
        dropStaleSession()
        if (store.load() != null) throw TeamException(TeamError.FORBIDDEN)
        val account = teamlessAccount
        val api = backend(account)
        val response = withContext(Dispatchers.IO) { api.joinTeam(code, name) }
        // Start from cursor 0 so the first sync downloads all existing team jobs and entries.
        val session = response.session.toSession(projectId, api.refreshToken ?: response.token, lastSeq = 0, email = account?.email.orEmpty())
        teamlessAccount = null
        clearAllTeamTables()
        store.save(session)
        return session
    }

    /** Links an email and password to the current account. Existing teams stay on the same user id. */
    suspend fun linkEmail(email: String, password: String): String {
        val clean = email.trim().lowercase()
        if (!clean.contains('@') || clean.length > 120 || password.length < 6) throw TeamException(TeamError.INVALID_INPUT)
        val current = requireSession()
        val api = backend(current)
        val saved = withContext(Dispatchers.IO) { api.linkEmail(clean, password) }
        saveIfStillMember(current) {
            it.copy(email = saved.ifBlank { clean }, token = api.refreshToken ?: it.token)
        }
        return saved.ifBlank { clean }
    }

    /** Signs in with email and password on a new phone and restores the team session. */
    suspend fun signInWithEmail(email: String, password: String): TeamSession {
        val clean = email.trim().lowercase()
        if (!clean.contains('@') || clean.length > 120 || password.isEmpty()) throw TeamException(TeamError.INVALID_INPUT)
        dropStaleSession()
        if (store.load() != null) throw TeamException(TeamError.FORBIDDEN)
        val api = backend(null)
        val response = try {
            withContext(Dispatchers.IO) { api.signInWithEmail(clean, password) }
        } catch (error: TeamException) {
            val token = api.refreshToken
            if (error.error == TeamError.NO_TEAM && token != null) teamlessAccount = accountOnly(token, clean)
            throw error
        }
        teamlessAccount = null
        val session = response.session.toSession(projectId, api.refreshToken ?: response.token, lastSeq = 0, email = clean)
        clearAllTeamTables()
        store.save(session)
        return session
    }

    /** Sends an email with a link to set a new password. */
    suspend fun sendPasswordReset(email: String) {
        val clean = email.trim().lowercase()
        if (!clean.contains('@') || clean.length > 120) throw TeamException(TeamError.INVALID_INPUT)
        withContext(Dispatchers.IO) { backend(null).sendPasswordReset(clean) }
    }

    /** Sign-in data without a team, for the next create or join. */
    private fun accountOnly(token: String, email: String) = TeamSession(
        serverUrl = projectId,
        teamId = "",
        teamName = "",
        memberId = "",
        memberName = "",
        role = "",
        token = token,
        inviteCode = "",
        email = email,
    )

    /** A session from the old Node team server can no longer sync, so remove it and its data. */
    private suspend fun dropStaleSession() {
        val loaded = store.load() ?: return
        if (loaded.serverUrl == projectId) return
        syncMutex.withLock {
            val latest = store.load() ?: return@withLock
            if (latest.serverUrl != projectId) forgetTeamLocked()
        }
    }

    suspend fun leaveTeam() {
        // Wait for an in-flight sync, so it cannot write team rows back after leaving.
        syncMutex.withLock {
            val current = requireSessionLocked()
            if (current.isOwner) throw TeamException(TeamError.OWNER_CANNOT_LEAVE)
            try {
                withContext(Dispatchers.IO) { backend(current).leaveTeam() }
            } catch (error: TeamException) {
                if (error.error != TeamError.UNAUTHORIZED) throw error
            }
            forgetTeamLocked()
            if (current.email.isNotBlank()) teamlessAccount = accountOnly(current.token, current.email)
        }
    }

    /**
     * Owner only: deletes the team and all team data on the server, then removes the local team
     * copy and session. Own private jobs, payments and invoices stay on this phone; own jobs lose
     * their link to the deleted shared jobs. A linked email account is kept for the next team. An
     * already deleted team clears the phone too. If the server refuses (for example the new rules
     * are not published yet), nothing is changed and [TeamError.DELETE_REFUSED] is thrown.
     */
    suspend fun deleteTeam() {
        // Wait for an in-flight sync, so it cannot write team rows back after deleting.
        syncMutex.withLock {
            val current = requireSessionLocked()
            if (!current.isOwner) throw TeamException(TeamError.FORBIDDEN)
            val api = backend(current)
            try {
                withContext(Dispatchers.IO) { api.deleteTeam() }
            } catch (error: TeamException) {
                when (error.error) {
                    // Already gone on the server: clear the phone below.
                    TeamError.UNAUTHORIZED -> Unit
                    // The server refused the wipe, usually because the owner-delete rules are
                    // not published yet. The team stays as it was.
                    TeamError.FORBIDDEN -> throw TeamException(TeamError.DELETE_REFUSED, error)
                    else -> throw error
                }
            }
            forgetTeamLocked()
            // Keep the email account for the next team, with the newest refresh token.
            if (current.email.isNotBlank()) teamlessAccount = accountOnly(api.refreshToken ?: current.token, current.email)
        }
    }

    /**
     * Deletes the Firebase account and its team data: an owner's whole team, or a worker's
     * membership and join request. Also deletes the account pointer and the Firebase sign-in.
     * Local private data stays on the phone. A wrong password for a linked email account throws
     * [TeamError.BAD_CREDENTIALS] and changes nothing. A deleted team or removed membership still
     * deletes the sign-in.
     */
    suspend fun deleteAccount(password: String? = null) {
        syncMutex.withLock {
            val session = currentSessionLocked()
            val account = session ?: teamlessAccount ?: throw TeamException(TeamError.UNAUTHORIZED)
            withContext(Dispatchers.IO) { backend(account).deleteAccount(password) }
            if (session != null) {
                forgetTeamLocked()
            } else {
                store.clear()
            }
            teamlessAccount = null
        }
    }

    /** Removes the local team copy and session. The caller must hold syncMutex. */
    private suspend fun forgetTeamLocked() {
        val current = store.load() ?: return
        database.withTransaction {
            dao.clearTeamEntries(current.teamId)
            dao.clearTeamJobs(current.teamId)
            dao.clearTeamPayments(current.teamId)
            dao.clearTeamDaysOff(current.teamId)
            dao.clearTeamJobLinks()
        }
        store.clear()
    }

    suspend fun refreshOverview(): List<TeamMemberDto> {
        val current = requireSession()
        val api = backend(current)
        val info = withContext(Dispatchers.IO) { api.getTeam() }
        saveIfStillMember(current) {
            it.copy(
                teamName = info.session.teamName,
                memberName = info.session.memberName,
                role = info.session.role,
                // Only the owner reads the invite code; a member never keeps one.
                inviteCode = if (info.session.role == "owner") info.session.inviteCode else "",
                pending = info.session.pending,
                token = api.refreshToken ?: it.token,
            )
        }
        return info.members
    }

    suspend fun rotateInvite(): String {
        val current = requireSession()
        if (!current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        val api = backend(current)
        val code = withContext(Dispatchers.IO) { api.rotateInvite() }
        saveIfStillMember(current) { it.copy(inviteCode = code, token = api.refreshToken ?: it.token) }
        return code
    }

    /**
     * The user may leave, or a sync may move the cursor, while a request runs. Change only the
     * latest session of the same membership.
     */
    private suspend fun saveIfStillMember(before: TeamSession, change: (TeamSession) -> TeamSession) = syncMutex.withLock {
        val latest = store.load()
        if (latest != null && latest.teamId == before.teamId && latest.memberId == before.memberId) {
            store.save(change(latest))
        }
    }

    suspend fun removeMember(memberId: String) {
        val current = requireSession()
        if (!current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        val api = backend(current)
        withContext(Dispatchers.IO) { api.removeMember(memberId) }
        saveIfStillMember(current) { it.copy(token = api.refreshToken ?: it.token) }
    }

    /** Owner accepts a person who asked to join with the invite code. */
    suspend fun acceptMember(memberId: String) {
        val current = requireSession()
        if (!current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        val api = backend(current)
        withContext(Dispatchers.IO) { api.acceptMember(memberId) }
        saveIfStillMember(current) { it.copy(token = api.refreshToken ?: it.token) }
    }

    /** Owner declines a join request. The person loses the pending request at once. */
    suspend fun declineMember(memberId: String) {
        val current = requireSession()
        if (!current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        val api = backend(current)
        withContext(Dispatchers.IO) { api.declineMember(memberId) }
        saveIfStillMember(current) { it.copy(token = api.refreshToken ?: it.token) }
    }

    /**
     * Pushes local changes, pulls server changes since the last cursor, and clears the dirty
     * mark only for records that were actually part of this sync. A local edit made during
     * the network call stays dirty for the next sync.
     *
     * A pending join request is not synced. This call only asks whether the owner accepted it;
     * an accepted member becomes a normal member and syncs in the same call. When the owner
     * declined the request, the pending session is removed and REQUEST_DECLINED is thrown.
     */
    suspend fun sync(): TeamSyncResult = syncMutex.withLock {
        var current = currentSessionLocked() ?: return@withLock TeamSyncResult()
        if (current.pending) {
            val pendingApi = backend(current)
            val info = try {
                withContext(Dispatchers.IO) { pendingApi.getTeam() }
            } catch (error: TeamException) {
                if (error.error == TeamError.REQUEST_DECLINED || error.error == TeamError.UNAUTHORIZED) {
                    runCatching { forgetTeamLocked() }
                    // Keep a linked email account after a decline, like leaveTeam() does, so a
                    // new request uses the same user id and email sign-in still works.
                    if (error.error == TeamError.REQUEST_DECLINED && current.email.isNotBlank()) {
                        teamlessAccount = accountOnly(current.token, current.email)
                    }
                }
                throw error
            }
            if (info.session.pending) {
                store.save(
                    current.copy(
                        teamName = info.session.teamName.ifBlank { current.teamName },
                        token = pendingApi.refreshToken ?: current.token,
                    ),
                )
                return@withLock TeamSyncResult(members = emptyList())
            }
            // The owner accepted the request. Keep the same membership as a normal member.
            current = current.copy(
                teamName = info.session.teamName.ifBlank { current.teamName },
                memberName = info.session.memberName.ifBlank { current.memberName },
                role = info.session.role.ifBlank { current.role },
                token = pendingApi.refreshToken ?: current.token,
                pending = false,
                lastSeq = 0,
            )
            store.save(current)
        }
        val dirtyJobs = dao.getDirtyTeamJobs(current.teamId)
        val dirtyEntries = dao.getDirtyTeamEntries(current.teamId)
        val dirtyPayments = dao.getDirtyTeamPayments(current.teamId)
        val dirtyDaysOff = dao.getDirtyTeamDaysOff(current.teamId)
        val sentJobTimes = dirtyJobs.associate { it.id to it.updatedAt }
        val sentEntryTimes = dirtyEntries.associate { it.id to it.updatedAt }
        val sentDayOffTimes = dirtyDaysOff.associate { it.id to it.updatedAt }
        val api = backend(current)
        val response = try {
            withContext(Dispatchers.IO) {
                api.sync(
                    current.lastSeq,
                    dirtyJobs.map { it.toDto() },
                    dirtyEntries.map { it.toDto() },
                    dirtyPayments.map { it.toDto() },
                    dirtyDaysOff.map { it.toDto() },
                )
            }
        } catch (error: TeamException) {
            if (error.error == TeamError.UNAUTHORIZED) runCatching { forgetTeamLocked() }
            throw error
        }
        val beforeJobs = dao.getAllTeamJobs(current.teamId).associateBy { it.id }
        database.withTransaction {
            val localJobs = beforeJobs
            val jobsToSave = response.jobs.mapNotNull { remote ->
                val local = localJobs[remote.id]
                val sentAt = sentJobTimes[remote.id]
                if (local != null && local.dirty && (sentAt == null || local.updatedAt > sentAt)) null
                else remote.toEntity(current.teamId, dirty = false)
            }
            if (jobsToSave.isNotEmpty()) dao.upsertTeamJobs(jobsToSave)

            // A worker's job list is the complete set of assigned jobs: a job that is no longer
            // in it was unassigned (or removed) and leaves this phone.
            val removedJobIds = if (response.jobsFullReplace) {
                val remoteIds = response.jobs.map { it.id }.toSet()
                localJobs.keys.filter { it !in remoteIds }
            } else {
                emptyList()
            }
            // Work entries stay: the hours were done, and the screens show only entries of jobs
            // that are still on this phone.
            for (jobId in removedJobIds) dao.deleteTeamJobRow(jobId, current.teamId)

            val localEntries = dao.getAllTeamEntries(current.teamId).associateBy { it.id }
            val entriesToSave = response.entries.mapNotNull { remote ->
                val local = localEntries[remote.id]
                val sentAt = sentEntryTimes[remote.id]
                if (local != null && local.dirty && (sentAt == null || local.updatedAt > sentAt)) null
                else remote.toEntity(current.teamId, dirty = false)
            }
            if (entriesToSave.isNotEmpty()) dao.upsertTeamEntries(entriesToSave)

            // Payments are write-once on the server. Keep the owner's private invoice link
            // (local only) when a fresh copy of the same payment arrives.
            val localPayments = dao.getAllTeamPayments(current.teamId).associateBy { it.id }
            val paymentsToSave = response.payments.map { remote ->
                val local = localPayments[remote.id]
                // The owner may mark cash as handed over while this sync runs. That mark never
                // goes back.
                remote.copy(
                    cashHandedOverAt = maxOf(remote.cashHandedOverAt, local?.cashHandedOverAt ?: 0L),
                    ownerConfirmed = remote.ownerConfirmed || local?.ownerConfirmed == true,
                ).toEntity(
                    teamId = current.teamId,
                    dirty = false,
                    updatedAt = local?.updatedAt ?: remote.paidAt,
                    linkedPaymentId = local?.linkedPaymentId,
                )
            }
            if (paymentsToSave.isNotEmpty()) dao.upsertTeamPayments(paymentsToSave)

            // Days off: the owner gets every change since the cursor; a worker gets the complete
            // list of own days (including removed ones), so a day removed elsewhere leaves too.
            val localDaysOff = dao.getAllTeamDaysOff(current.teamId).associateBy { it.id }
            val daysOffToSave = response.daysOff.mapNotNull { remote ->
                val local = localDaysOff[remote.id]
                val sentAt = sentDayOffTimes[remote.id]
                if (local != null && local.dirty && (sentAt == null || local.updatedAt > sentAt)) null
                else remote.toEntity(current.teamId, dirty = false)
            }
            if (daysOffToSave.isNotEmpty()) dao.upsertTeamDaysOff(daysOffToSave)
            if (response.daysOffFullReplace) {
                val remoteIds = response.daysOff.map { it.id }.toSet()
                localDaysOff.values
                    .filter { it.id !in remoteIds && !it.dirty }
                    .forEach { dao.deleteTeamDayOffRow(it.id, current.teamId) }
            }
            // Days off of people who are no longer in the team leave this phone too.
            val memberIds = response.members.map { it.id }.toSet()
            if (memberIds.isNotEmpty()) {
                dao.getAllTeamDaysOff(current.teamId)
                    .filter { it.memberId !in memberIds && !it.dirty }
                    .forEach { dao.deleteTeamDayOffRow(it.id, current.teamId) }
            }
        }
        // What changed on the server, for job notifications.
        val newJobs = response.jobs.filter { it.id !in beforeJobs && !it.deleted }
        val cancelledJobs = response.jobs.filter { remote -> remote.deleted && beforeJobs[remote.id]?.deleted != true }
        val changedJobs = response.jobs.filter { remote ->
            val local = beforeJobs[remote.id]
            !remote.deleted && local != null && !local.deleted && local.updatedAt != remote.updatedAt
        }
        store.updateLastSeq(current.teamId, response.seq)
        // Firebase rotates the refresh token; keep the latest one.
        val freshToken = api.refreshToken
        if (freshToken != null && freshToken != current.token) {
            val latest = store.load()
            if (latest != null && latest.teamId == current.teamId && latest.token != freshToken) {
                store.save(latest.copy(token = freshToken))
            }
        }
        return TeamSyncResult(
            members = response.members,
            newJobs = newJobs,
            changedJobs = changedJobs,
            cancelledJobs = cancelledJobs,
        )
    }

    suspend fun saveJob(
        jobId: String?,
        title: String,
        description: String,
        address: String,
        workDate: Long,
        currency: String,
        assignedUids: List<String> = emptyList(),
        startMinute: Int = -1,
        endMinute: Int = -1,
        contactName: String = "",
        contactPhone: String = "",
        amountToCollectMinor: Long = 0,
        status: String = TeamJobStatus.PLANNED,
    ): String {
        val current = requireSession()
        val cleanTitle = title.trim()
        val cleanDescription = description.trim()
        val cleanAddress = address.trim()
        val cleanContact = contactName.trim()
        val cleanPhone = contactPhone.trim()
        if (!current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        if (cleanTitle.isEmpty() || cleanTitle.length > 200) throw TeamException(TeamError.INVALID_INPUT)
        if (cleanDescription.length > 4000 || cleanAddress.length > 500) throw TeamException(TeamError.INVALID_INPUT)
        if (workDate < 0 || workDate > 3_000_000) throw TeamException(TeamError.INVALID_INPUT)
        if (currency !in CURRENCIES) throw TeamException(TeamError.INVALID_INPUT)
        if (startMinute < -1 || startMinute > 1440 || endMinute < -1 || endMinute > 1440) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        if (startMinute >= 0 && endMinute >= 0 && endMinute < startMinute) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        if (cleanContact.length > 80 || cleanPhone.length > 40) throw TeamException(TeamError.INVALID_INPUT)
        if (amountToCollectMinor < 0 || amountToCollectMinor > FirebaseTeamApi.MAX_AMOUNT_MINOR) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        if (status !in TeamJobStatus.ALL) throw TeamException(TeamError.INVALID_INPUT)
        val cleanAssigned = assignedUids.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanAssigned.size > 50 || cleanAssigned.any { it.length > 128 }) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        val existing = jobId?.let { dao.getTeamJob(it, current.teamId) ?: throw TeamException(TeamError.NOT_FOUND) }
        val id = existing?.id ?: UUID.randomUUID().toString()
        val updatedAt = nextTimestamp(existing?.updatedAt)
        val row = TeamJobEntity(
            id = id,
            teamId = current.teamId,
            title = cleanTitle,
            description = cleanDescription,
            address = cleanAddress,
            workDate = workDate,
            currency = currency,
            createdBy = existing?.createdBy ?: current.memberId,
            createdByName = existing?.createdByName ?: current.memberName,
            updatedAt = updatedAt,
            deleted = false,
            dirty = true,
            assignedUids = encodeAssignedUids(cleanAssigned),
            startMinute = startMinute,
            endMinute = endMinute,
            contactName = cleanContact,
            contactPhone = cleanPhone,
            amountToCollectMinor = amountToCollectMinor,
            status = status,
            serverSeq = existing?.serverSeq ?: 0,
        )
        dao.upsertTeamJobs(listOf(row))
        return id
    }

    /** A worker starts an assigned job (planned -> started). Works offline. */
    suspend fun startJob(jobId: String) = setWorkerJobStatus(jobId, TeamJobStatus.STARTED)

    /** A worker finishes an assigned job (planned/started -> done). Works offline. */
    suspend fun finishJob(jobId: String) = setWorkerJobStatus(jobId, TeamJobStatus.DONE)

    private suspend fun setWorkerJobStatus(jobId: String, target: String) {
        val current = requireSession()
        if (current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        val existing = dao.getTeamJob(jobId, current.teamId) ?: throw TeamException(TeamError.NOT_FOUND)
        if (existing.deleted) throw TeamException(TeamError.NOT_FOUND)
        if (current.memberId !in existing.assignedList()) throw TeamException(TeamError.FORBIDDEN)
        val allowed = when (existing.status) {
            TeamJobStatus.PLANNED -> target == TeamJobStatus.STARTED || target == TeamJobStatus.DONE
            TeamJobStatus.STARTED -> target == TeamJobStatus.DONE
            else -> false
        }
        if (!allowed) throw TeamException(TeamError.FORBIDDEN)
        dao.upsertTeamJobs(
            listOf(
                existing.copy(
                    status = target,
                    updatedAt = nextTimestamp(existing.updatedAt),
                    dirty = true,
                ),
            ),
        )
    }

    /**
     * A worker finishes a job and saves the hours and the collected money in one step: all of it
     * is stored, or nothing. When the job is already done (a colleague was faster), only the hours
     * and the money are added.
     */
    suspend fun completeJob(
        jobId: String,
        workDate: Long,
        minutes: Int,
        paymentMinor: Long = 0,
        method: String = TeamPaymentMethod.CASH,
    ) {
        val current = requireSession()
        if (current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        if (minutes < 0 || paymentMinor < 0) throw TeamException(TeamError.INVALID_INPUT)
        database.withTransaction {
            val job = dao.getTeamJob(jobId, current.teamId) ?: throw TeamException(TeamError.NOT_FOUND)
            if (current.memberId !in job.assignedList()) throw TeamException(TeamError.FORBIDDEN)
            if (minutes > 0) saveEntry(null, jobId, workDate, minutes, 0, "")
            if (paymentMinor > 0) recordPayment(jobId, paymentMinor, method)
            if (job.status != TeamJobStatus.DONE) setWorkerJobStatus(jobId, TeamJobStatus.DONE)
        }
    }

    suspend fun deleteJob(jobId: String) {
        val current = requireSession()
        if (!current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        val existing = dao.getTeamJob(jobId, current.teamId) ?: throw TeamException(TeamError.NOT_FOUND)
        if (existing.deleted) return
        dao.upsertTeamJobs(listOf(existing.copy(deleted = true, dirty = true, updatedAt = nextTimestamp(existing.updatedAt))))
    }

    suspend fun saveEntry(
        entryId: String?,
        jobId: String,
        workDate: Long,
        minutes: Int,
        expenseMinor: Long,
        note: String,
    ): String {
        val current = requireSession()
        val existing = entryId?.let {
            dao.getTeamEntry(it, current.teamId) ?: throw TeamException(TeamError.NOT_FOUND)
        }
        if (existing != null && existing.memberId != current.memberId && !current.isOwner) {
            throw TeamException(TeamError.FORBIDDEN)
        }
        val targetJobId = existing?.jobId ?: jobId
        val job = dao.getTeamJob(targetJobId, current.teamId) ?: throw TeamException(TeamError.NOT_FOUND)
        if (job.deleted) throw TeamException(TeamError.NOT_FOUND)
        val cleanNote = note.trim()
        if (workDate < 0 || workDate > 3_000_000 || cleanNote.length > 2000) throw TeamException(TeamError.INVALID_INPUT)
        if (minutes !in 0..1440 || expenseMinor < 0 || expenseMinor > FirebaseTeamApi.MAX_AMOUNT_MINOR) throw TeamException(TeamError.INVALID_INPUT)
        if (minutes == 0 && expenseMinor == 0L) throw TeamException(TeamError.INVALID_INPUT)
        val id = existing?.id ?: UUID.randomUUID().toString()
        val row = TeamWorkEntryEntity(
            id = id,
            teamId = current.teamId,
            jobId = targetJobId,
            memberId = existing?.memberId ?: current.memberId,
            memberName = existing?.memberName ?: current.memberName,
            workDate = workDate,
            minutes = minutes,
            expenseMinor = expenseMinor,
            note = cleanNote,
            updatedAt = nextTimestamp(existing?.updatedAt),
            deleted = false,
            dirty = true,
        )
        dao.upsertTeamEntries(listOf(row))
        return id
    }

    suspend fun deleteEntry(entryId: String) {
        val current = requireSession()
        val existing = dao.getTeamEntry(entryId, current.teamId) ?: throw TeamException(TeamError.NOT_FOUND)
        if (existing.memberId != current.memberId && !current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        if (existing.deleted) return
        dao.upsertTeamEntries(
            listOf(existing.copy(deleted = true, dirty = true, updatedAt = nextTimestamp(existing.updatedAt))),
        )
    }

    /** A worker records money collected for an assigned job. Works offline; write-once. */
    suspend fun recordPayment(
        jobId: String,
        amountMinor: Long,
        method: String = TeamPaymentMethod.CASH,
        note: String = "",
        paidAt: Long = System.currentTimeMillis(),
    ): String {
        val current = requireSession()
        if (current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        val job = dao.getTeamJob(jobId, current.teamId) ?: throw TeamException(TeamError.NOT_FOUND)
        if (job.deleted) throw TeamException(TeamError.NOT_FOUND)
        if (current.memberId !in job.assignedList()) throw TeamException(TeamError.FORBIDDEN)
        val cleanNote = note.trim()
        if (amountMinor <= 0 || amountMinor > FirebaseTeamApi.MAX_AMOUNT_MINOR) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        if (method !in TeamPaymentMethod.ALL || paidAt <= 0 || cleanNote.length > 500) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        val row = TeamPaymentEntity(
            id = UUID.randomUUID().toString(),
            teamId = current.teamId,
            jobId = jobId,
            workerUid = current.memberId,
            workerName = current.memberName,
            amountMinor = amountMinor,
            currency = job.currency,
            method = method,
            paidAt = paidAt,
            note = cleanNote,
            kind = TeamPaymentKind.PAYMENT,
            updatedAt = paidAt,
            dirty = true,
        )
        dao.upsertTeamPayments(listOf(row))
        return row.id
    }

    /** A worker corrects an earlier payment with a negative record linked to the original. */
    suspend fun correctPayment(
        originalId: String,
        amountMinor: Long,
        note: String = "",
        paidAt: Long = System.currentTimeMillis(),
    ): String {
        val current = requireSession()
        if (current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        val original = dao.getTeamPayment(originalId, current.teamId) ?: throw TeamException(TeamError.NOT_FOUND)
        if (original.workerUid != current.memberId) throw TeamException(TeamError.FORBIDDEN)
        if (original.kind != TeamPaymentKind.PAYMENT) throw TeamException(TeamError.INVALID_INPUT)
        val cleanNote = note.trim()
        // All corrections together cannot take off more than was paid.
        val remaining = correctablePart(original, dao.getAllTeamPayments(current.teamId))
        if (amountMinor >= 0 || -amountMinor > remaining) throw TeamException(TeamError.INVALID_INPUT)
        if (paidAt <= 0 || cleanNote.length > 500) throw TeamException(TeamError.INVALID_INPUT)
        val row = TeamPaymentEntity(
            id = UUID.randomUUID().toString(),
            teamId = current.teamId,
            jobId = original.jobId,
            workerUid = current.memberId,
            workerName = current.memberName,
            amountMinor = amountMinor,
            currency = original.currency,
            method = original.method,
            paidAt = paidAt,
            note = cleanNote,
            kind = TeamPaymentKind.CORRECTION,
            correctsId = original.id,
            updatedAt = paidAt,
            dirty = true,
        )
        dao.upsertTeamPayments(listOf(row))
        return row.id
    }

    /** Owner marks a recorded payment as cash handed over and confirmed. */
    suspend fun markPaymentHandedOver(paymentId: String) {
        val current = requireSession()
        if (!current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        val existing = dao.getTeamPayment(paymentId, current.teamId) ?: throw TeamException(TeamError.NOT_FOUND)
        if (existing.cashHandedOverAt > 0) return
        val now = System.currentTimeMillis()
        val api = backend(current)
        withContext(Dispatchers.IO) { api.markPaymentHandedOver(paymentId, now) }
        dao.upsertTeamPayments(listOf(existing.copy(cashHandedOverAt = now, ownerConfirmed = true, dirty = false)))
        saveIfStillMember(current) { it.copy(token = api.refreshToken ?: it.token) }
    }

    /** Owner links a team payment to a private payment record. The link stays on this phone. */
    suspend fun linkPaymentToPrivate(paymentId: String, privatePaymentId: Long?) {
        val current = requireSession()
        if (!current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        val existing = dao.getTeamPayment(paymentId, current.teamId) ?: throw TeamException(TeamError.NOT_FOUND)
        dao.upsertTeamPayments(listOf(existing.copy(linkedPaymentId = privatePaymentId)))
    }

    /** A worker marks a day when they cannot work. Works offline; the owner sees it at sync. */
    suspend fun markDayOff(workDate: Long) {
        setDayOff(workDate, deleted = false)
    }

    /** A worker removes a day off, for example when plans change. Works offline. */
    suspend fun unmarkDayOff(workDate: Long) {
        setDayOff(workDate, deleted = true)
    }

    private suspend fun setDayOff(workDate: Long, deleted: Boolean) {
        val current = requireSession()
        if (current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        if (workDate < 0 || workDate > 3_000_000) throw TeamException(TeamError.INVALID_INPUT)
        val id = dayOffId(current.memberId, workDate)
        val existing = dao.getTeamDayOff(id, current.teamId)
        if (existing != null && existing.deleted == deleted) return
        if (existing == null && deleted) return
        val row = existing?.copy(
            deleted = deleted,
            dirty = true,
            updatedAt = nextTimestamp(existing.updatedAt),
        ) ?: TeamDayOffEntity(
            id = id,
            teamId = current.teamId,
            memberId = current.memberId,
            memberName = current.memberName,
            workDate = workDate,
            updatedAt = nextTimestamp(null),
            deleted = deleted,
            dirty = true,
        )
        dao.upsertTeamDaysOff(listOf(row))
    }

    /** Number of local team changes that are not on the server yet. */
    suspend fun unsyncedCount(): Int {
        val current = store.load() ?: return 0
        return dao.getDirtyTeamJobs(current.teamId).size +
            dao.getDirtyTeamEntries(current.teamId).size +
            dao.getDirtyTeamPayments(current.teamId).size +
            dao.getDirtyTeamDaysOff(current.teamId).size
    }

    /** Clears a stale session from the old team server. The caller must hold syncMutex. */
    private suspend fun currentSessionLocked(): TeamSession? {
        val loaded = store.load() ?: return null
        if (loaded.serverUrl != projectId) {
            forgetTeamLocked()
            return null
        }
        return loaded
    }

    private suspend fun requireSessionLocked(): TeamSession =
        currentSessionLocked() ?: throw TeamException(TeamError.UNAUTHORIZED)

    private suspend fun requireSession(): TeamSession {
        val loaded = store.load() ?: throw TeamException(TeamError.UNAUTHORIZED)
        if (loaded.serverUrl != projectId) {
            dropStaleSession()
            throw TeamException(TeamError.UNAUTHORIZED)
        }
        return loaded
    }

    private suspend fun clearAllTeamTables() {
        database.withTransaction {
            dao.clearAllTeamEntries()
            dao.clearAllTeamJobs()
            dao.clearAllTeamPayments()
            dao.clearAllTeamDaysOff()
        }
    }

    private fun nextTimestamp(previous: Long?): Long =
        maxOf(System.currentTimeMillis(), (previous ?: 0L) + 1L)

    companion object {
        private val CURRENCIES = setOf("GBP", "EUR", "NOK")
    }
}
