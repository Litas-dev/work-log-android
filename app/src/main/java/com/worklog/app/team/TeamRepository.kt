package com.worklog.app.team

import androidx.room.withTransaction
import com.worklog.app.data.database.TeamJobEntity
import com.worklog.app.data.database.TeamWorkEntryEntity
import com.worklog.app.data.database.WorkLogDatabase
import com.worklog.app.data.repository.PreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

interface TeamSessionStore {
    val session: Flow<TeamSession?>
    val serverUrl: Flow<String>
    suspend fun load(): TeamSession?
    suspend fun save(session: TeamSession)
    suspend fun updateLastSeq(teamId: String, seq: Long)
    suspend fun clear()
    suspend fun saveServerUrl(url: String)
}

class PreferencesTeamSessionStore(private val preferences: PreferencesRepository) : TeamSessionStore {
    override val session: Flow<TeamSession?> = preferences.teamSession
    override val serverUrl: Flow<String> = preferences.teamServerUrl
    override suspend fun load(): TeamSession? = preferences.teamSession.first()
    override suspend fun save(session: TeamSession) = preferences.saveTeamSession(session)
    override suspend fun updateLastSeq(teamId: String, seq: Long) = preferences.updateTeamLastSeq(teamId, seq)
    override suspend fun clear() = preferences.clearTeamSession()
    override suspend fun saveServerUrl(url: String) = preferences.saveTeamServerUrl(url)
}

class TeamRepository(
    private val database: WorkLogDatabase,
    private val store: TeamSessionStore,
    private val apiFactory: (baseUrl: String, token: String?) -> TeamApi = { url, token -> TeamApi(url, token) },
    private val allowCleartext: Boolean = false,
) {
    private val dao = database.workLogDao()
    private val syncMutex = Mutex()

    val session: Flow<TeamSession?> = store.session
    val serverUrl: Flow<String> = store.serverUrl

    fun observeJobs(teamId: String): Flow<List<TeamJobEntity>> = dao.observeTeamJobs(teamId)
    fun observeEntries(teamId: String): Flow<List<TeamWorkEntryEntity>> = dao.observeTeamEntries(teamId)

    suspend fun hasSession(): Boolean = store.load() != null

    suspend fun createTeam(rawUrl: String, teamName: String, ownerName: String): TeamSession {
        val name = teamName.trim()
        val owner = ownerName.trim()
        if (name.isEmpty() || name.length > 80 || owner.isEmpty() || owner.length > 80) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        if (store.load() != null) throw TeamException(TeamError.FORBIDDEN)
        val url = TeamApi.normalizeServerUrl(rawUrl, allowCleartext)
        val response = withContext(Dispatchers.IO) { apiFactory(url, null).createTeam(name, owner) }
        val session = response.session.toSession(url, response.token)
        clearAllTeamTables()
        store.saveServerUrl(url)
        store.save(session)
        return session
    }

    suspend fun joinTeam(rawUrl: String, inviteCode: String, memberName: String): TeamSession {
        val code = inviteCode.trim().uppercase()
        val name = memberName.trim()
        if (code.isEmpty() || name.isEmpty() || name.length > 80) throw TeamException(TeamError.INVALID_INPUT)
        if (store.load() != null) throw TeamException(TeamError.FORBIDDEN)
        val url = TeamApi.normalizeServerUrl(rawUrl, allowCleartext)
        val response = withContext(Dispatchers.IO) { apiFactory(url, null).joinTeam(code, name) }
        // Start from cursor 0 so the first sync downloads all existing team jobs and entries.
        val session = response.session.toSession(url, response.token, lastSeq = 0)
        clearAllTeamTables()
        store.saveServerUrl(url)
        store.save(session)
        return session
    }

    suspend fun leaveTeam() {
        // Wait for an in-flight sync, so it cannot write team rows back after leaving.
        syncMutex.withLock {
            val current = requireSession()
            if (current.isOwner) throw TeamException(TeamError.OWNER_CANNOT_LEAVE)
            try {
                withContext(Dispatchers.IO) { apiFactory(current.serverUrl, current.token).leaveTeam() }
            } catch (error: TeamException) {
                if (error.error != TeamError.UNAUTHORIZED) throw error
            }
            forgetTeamLocked()
        }
    }

    /** Removes the local team copy and session. The caller must hold syncMutex. */
    private suspend fun forgetTeamLocked() {
        val current = store.load() ?: return
        database.withTransaction {
            dao.clearTeamEntries(current.teamId)
            dao.clearTeamJobs(current.teamId)
        }
        store.clear()
    }

    suspend fun refreshOverview(): List<TeamMemberDto> {
        val current = requireSession()
        val info = withContext(Dispatchers.IO) { apiFactory(current.serverUrl, current.token).getTeam() }
        saveIfStillMember(current) {
            it.copy(
                teamName = info.session.teamName,
                memberName = info.session.memberName,
                role = info.session.role,
                inviteCode = info.session.inviteCode,
            )
        }
        return info.members
    }

    suspend fun rotateInvite(): String {
        val current = requireSession()
        if (!current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        val code = withContext(Dispatchers.IO) { apiFactory(current.serverUrl, current.token).rotateInvite() }
        saveIfStillMember(current) { it.copy(inviteCode = code) }
        return code
    }

    /** The user may leave, or a sync may move the cursor, while a request runs. Change only the latest session. */
    private suspend fun saveIfStillMember(before: TeamSession, change: (TeamSession) -> TeamSession) = syncMutex.withLock {
        val latest = store.load()
        if (latest != null && latest.token == before.token) store.save(change(latest))
    }

    suspend fun removeMember(memberId: String) {
        val current = requireSession()
        if (!current.isOwner) throw TeamException(TeamError.FORBIDDEN)
        withContext(Dispatchers.IO) { apiFactory(current.serverUrl, current.token).removeMember(memberId) }
    }

    /**
     * Pushes local changes, pulls server changes since the last cursor, and clears the dirty
     * mark only for records that were actually part of this sync. A local edit made during
     * the network call stays dirty for the next sync.
     */
    suspend fun sync(): TeamSyncResult = syncMutex.withLock {
        val current = store.load() ?: return@withLock TeamSyncResult()
        val dirtyJobs = dao.getDirtyTeamJobs(current.teamId)
        val dirtyEntries = dao.getDirtyTeamEntries(current.teamId)
        val sentJobTimes = dirtyJobs.associate { it.id to it.updatedAt }
        val sentEntryTimes = dirtyEntries.associate { it.id to it.updatedAt }
        val response = try {
            withContext(Dispatchers.IO) {
                apiFactory(current.serverUrl, current.token)
                    .sync(current.lastSeq, dirtyJobs.map { it.toDto() }, dirtyEntries.map { it.toDto() })
            }
        } catch (error: TeamException) {
            if (error.error == TeamError.UNAUTHORIZED) runCatching { forgetTeamLocked() }
            throw error
        }
        database.withTransaction {
            val localJobs = dao.getAllTeamJobs(current.teamId).associateBy { it.id }
            val jobsToSave = response.jobs.mapNotNull { remote ->
                val local = localJobs[remote.id]
                val sentAt = sentJobTimes[remote.id]
                if (local != null && local.dirty && (sentAt == null || local.updatedAt > sentAt)) null
                else remote.toEntity(current.teamId, dirty = false)
            }
            if (jobsToSave.isNotEmpty()) dao.upsertTeamJobs(jobsToSave)

            val localEntries = dao.getAllTeamEntries(current.teamId).associateBy { it.id }
            val entriesToSave = response.entries.mapNotNull { remote ->
                val local = localEntries[remote.id]
                val sentAt = sentEntryTimes[remote.id]
                if (local != null && local.dirty && (sentAt == null || local.updatedAt > sentAt)) null
                else remote.toEntity(current.teamId, dirty = false)
            }
            if (entriesToSave.isNotEmpty()) dao.upsertTeamEntries(entriesToSave)
        }
        store.updateLastSeq(current.teamId, response.seq)
        TeamSyncResult(members = response.members)
    }

    suspend fun saveJob(
        jobId: String?,
        title: String,
        description: String,
        address: String,
        workDate: Long,
        currency: String,
    ): String {
        val current = requireSession()
        val cleanTitle = title.trim()
        val cleanDescription = description.trim()
        val cleanAddress = address.trim()
        if (cleanTitle.isEmpty() || cleanTitle.length > 200) throw TeamException(TeamError.INVALID_INPUT)
        if (cleanDescription.length > 4000 || cleanAddress.length > 500) throw TeamException(TeamError.INVALID_INPUT)
        if (workDate < 0 || workDate > 3_000_000) throw TeamException(TeamError.INVALID_INPUT)
        if (currency !in CURRENCIES) throw TeamException(TeamError.INVALID_INPUT)
        val existing = jobId?.let { dao.getTeamJob(it, current.teamId) ?: throw TeamException(TeamError.NOT_FOUND) }
        if (existing != null && existing.createdBy != current.memberId && !current.isOwner) {
            throw TeamException(TeamError.FORBIDDEN)
        }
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
        )
        dao.upsertTeamJobs(listOf(row))
        return id
    }

    suspend fun deleteJob(jobId: String) {
        val current = requireSession()
        val existing = dao.getTeamJob(jobId, current.teamId) ?: throw TeamException(TeamError.NOT_FOUND)
        if (existing.createdBy != current.memberId && !current.isOwner) throw TeamException(TeamError.FORBIDDEN)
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
        if (minutes !in 0..1440 || expenseMinor < 0) throw TeamException(TeamError.INVALID_INPUT)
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

    private suspend fun requireSession(): TeamSession =
        store.load() ?: throw TeamException(TeamError.UNAUTHORIZED)

    private suspend fun clearAllTeamTables() {
        database.withTransaction {
            dao.clearAllTeamEntries()
            dao.clearAllTeamJobs()
        }
    }

    private fun nextTimestamp(previous: Long?): Long =
        maxOf(System.currentTimeMillis(), (previous ?: 0L) + 1L)

    companion object {
        private val CURRENCIES = setOf("GBP", "EUR", "NOK")
    }
}
