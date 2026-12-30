package com.worklog.app.team

import java.security.SecureRandom
import java.util.UUID

/**
 * In-memory team backend for tests (debug builds only). It has the same rules and
 * protocol as [FirebaseTeamApi], so unit and instrumented tests run without network access.
 */
object InMemoryTeamStore {
    /** Set to true to simulate a network failure on every backend call. */
    @Volatile
    var networkDown: Boolean = false

    val lock = Any()
    val teams = linkedMapOf<String, Team>()
    val invites = mutableMapOf<String, String>()
    /** Owner-only invite code per team (mirrors teams/{teamId}/private/invite). */
    val privateInvites = mutableMapOf<String, String>()
    /** Email accounts linked to a user id: email -> (uid, password). */
    val accounts = mutableMapOf<String, Pair<String, String>>()
    /** Team of each account (mirrors users/{uid}.teamId). */
    val userTeams = mutableMapOf<String, String>()

    class Team(
        val id: String,
        val name: String,
        val ownerUid: String,
        val createdAt: Long,
    ) {
        var seq: Long = 0
        val members = linkedMapOf<String, Member>()
        val jobs = linkedMapOf<String, TeamJobDto>()
        val jobSeqs = mutableMapOf<String, Long>()
        val entries = linkedMapOf<String, TeamEntryDto>()
        val entrySeqs = mutableMapOf<String, Long>()
        val payments = linkedMapOf<String, TeamPaymentDto>()
        val daysOff = linkedMapOf<String, TeamDayOffDto>()
        val dayOffSeqs = mutableMapOf<String, Long>()
    }

    class Member(val uid: String, val name: String, val role: String, val joinedAt: Long) {
        var jobsRev: Long = 0
        var status: String = TeamMemberStatus.ACTIVE
        /** The invite code while a join request waits (Firestore member document field). */
        var inviteCode: String = ""
        val isPending: Boolean get() = status == TeamMemberStatus.PENDING
    }

    fun reset() {
        synchronized(lock) {
            networkDown = false
            teams.clear()
            invites.clear()
            privateInvites.clear()
            accounts.clear()
            userTeams.clear()
        }
    }
}

class InMemoryTeamBackend(session: TeamSession? = null) : TeamBackend {
    private val teamId: String? = session?.teamId
    private val pendingSession: Boolean = session?.pending == true
    private var uid: String? = session?.memberId?.takeIf { it.isNotBlank() }
        ?: session?.token?.takeIf { it.startsWith("mem:") }?.removePrefix("mem:")
    private var accountEmail: String? = session?.email?.takeIf { it.isNotBlank() }

    override var refreshToken: String? = session?.token?.takeIf { it.startsWith("mem:") }
        private set

    private val random = SecureRandom()

    override fun createTeam(name: String, ownerName: String): AuthResponse = guarded {
        val userId = requireUid()
        val id = UUID.randomUUID().toString()
        val code = newInviteCode()
        val now = System.currentTimeMillis()
        val team = InMemoryTeamStore.Team(id, name, userId, now)
        team.members[userId] = InMemoryTeamStore.Member(userId, ownerName, "owner", now)
        InMemoryTeamStore.teams[id] = team
        InMemoryTeamStore.invites[code] = id
        InMemoryTeamStore.privateInvites[id] = code
        InMemoryTeamStore.userTeams[userId] = id
        AuthResponse(
            token = refreshToken!!,
            session = TeamInfoDto(
                teamId = id,
                teamName = name,
                memberId = userId,
                memberName = ownerName,
                role = "owner",
                inviteCode = code,
            ),
            members = listOf(TeamMemberDto(userId, ownerName, "owner", now)),
            seq = 0,
        )
    }

    override fun joinTeam(inviteCode: String, name: String): AuthResponse = guarded {
        val userId = requireUid()
        val code = inviteCode.trim().uppercase()
        val joinedTeamId = InMemoryTeamStore.invites[code] ?: throw TeamException(TeamError.INVITE_INVALID)
        val team = InMemoryTeamStore.teams[joinedTeamId] ?: throw TeamException(TeamError.INVITE_INVALID)
        val existing = team.members[userId]
        if (existing == null && team.members.size >= FirebaseTeamApi.MAX_TEAM_MEMBERS) {
            throw TeamException(TeamError.TEAM_FULL)
        }
        val member = existing ?: InMemoryTeamStore.Member(userId, name, "member", System.currentTimeMillis()).also {
            it.status = TeamMemberStatus.PENDING
            team.members[userId] = it
        }
        // The code is only needed for the request itself: the joiner clears it at once.
        member.inviteCode = ""
        val memberName = member.name.ifBlank { name }
        InMemoryTeamStore.userTeams[userId] = joinedTeamId
        if (member.isPending) {
            // The owner must accept the request first. Only the team name is readable.
            return@guarded AuthResponse(
                token = refreshToken!!,
                session = TeamInfoDto(
                    teamId = joinedTeamId,
                    teamName = team.name,
                    memberId = userId,
                    memberName = memberName,
                    role = member.role,
                    inviteCode = "",
                    pending = true,
                ),
                members = emptyList(),
                seq = team.seq,
            )
        }
        AuthResponse(
            token = refreshToken!!,
            session = TeamInfoDto(
                teamId = joinedTeamId,
                teamName = team.name,
                memberId = userId,
                memberName = memberName,
                role = member.role,
                inviteCode = "",
            ),
            members = membersOf(team),
            seq = team.seq,
        )
    }

    override fun getTeam(): TeamInfoResponse = guarded {
        val currentTeamId = teamId ?: throw TeamException(TeamError.UNAUTHORIZED)
        val userId = requireUid()
        val team = InMemoryTeamStore.teams[currentTeamId] ?: throw TeamException(TeamError.UNAUTHORIZED)
        val me = team.members[userId]
            ?: throw TeamException(if (pendingSession) TeamError.REQUEST_DECLINED else TeamError.UNAUTHORIZED)
        // Older app versions stored the invite code in member documents: the owner clears every
        // member document on refresh, a member clears their own.
        me.inviteCode = ""
        if (team.ownerUid == userId) team.members.values.forEach { it.inviteCode = "" }
        if (me.isPending) {
            return@guarded TeamInfoResponse(
                session = TeamInfoDto(
                    teamId = team.id,
                    teamName = team.name,
                    memberId = userId,
                    memberName = me.name,
                    role = me.role,
                    inviteCode = "",
                    pending = true,
                ),
                members = emptyList(),
                seq = team.seq,
            )
        }
        TeamInfoResponse(
            session = TeamInfoDto(
                teamId = team.id,
                teamName = team.name,
                memberId = userId,
                memberName = me.name,
                role = me.role,
                inviteCode = if (team.ownerUid == userId) InMemoryTeamStore.privateInvites[team.id].orEmpty() else "",
            ),
            members = membersOf(team),
            seq = team.seq,
        )
    }

    override fun rotateInvite(): String = guarded {
        val (team, userId) = requireMembership()
        if (team.ownerUid != userId) throw TeamException(TeamError.FORBIDDEN)
        val oldCode = InMemoryTeamStore.privateInvites[team.id]
        var newCode = newInviteCode()
        while (InMemoryTeamStore.invites.containsKey(newCode)) newCode = newInviteCode()
        if (oldCode != null) InMemoryTeamStore.invites.remove(oldCode)
        InMemoryTeamStore.invites[newCode] = team.id
        InMemoryTeamStore.privateInvites[team.id] = newCode
        newCode
    }

    override fun removeMember(memberId: String) = guarded {
        val (team, userId) = requireMembership()
        if (team.ownerUid != userId) throw TeamException(TeamError.FORBIDDEN)
        if (memberId == team.ownerUid) throw TeamException(TeamError.OWNER_CANNOT_LEAVE)
        if (team.members.remove(memberId) == null) throw TeamException(TeamError.NOT_FOUND)
    }

    override fun acceptMember(memberId: String) = guarded {
        val (team, userId) = requireMembership()
        if (team.ownerUid != userId) throw TeamException(TeamError.FORBIDDEN)
        val target = team.members[memberId] ?: return@guarded
        if (target.role == "owner") throw TeamException(TeamError.INVALID_INPUT)
        if (!target.isPending) return@guarded
        target.status = TeamMemberStatus.ACTIVE
        target.inviteCode = ""
    }

    override fun declineMember(memberId: String) = guarded {
        val (team, userId) = requireMembership()
        if (team.ownerUid != userId) throw TeamException(TeamError.FORBIDDEN)
        val target = team.members[memberId] ?: return@guarded
        if (target.role == "owner" || !target.isPending) throw TeamException(TeamError.INVALID_INPUT)
        team.members.remove(memberId)
    }

    override fun leaveTeam() {
        guarded {
            val currentTeamId = teamId ?: throw TeamException(TeamError.UNAUTHORIZED)
            val userId = requireUid()
            val team = InMemoryTeamStore.teams[currentTeamId] ?: throw TeamException(TeamError.UNAUTHORIZED)
            val me = team.members[userId] ?: throw TeamException(TeamError.UNAUTHORIZED)
            if (me.role == "owner" || team.ownerUid == userId) throw TeamException(TeamError.OWNER_CANNOT_LEAVE)
            team.members.remove(userId)
            Unit
        }
    }

    override fun deleteTeam() = guarded {
        val (team, userId) = requireMembership()
        if (team.ownerUid != userId) throw TeamException(TeamError.FORBIDDEN)
        // The team object holds every member, job, entry, payment and day off, so removing it
        // mirrors the Firestore delete. The invite goes with it; only the owner's pointer is
        // removed (a worker's sign-in then finds no team, like the real backend).
        InMemoryTeamStore.teams.remove(team.id)
        InMemoryTeamStore.privateInvites.remove(team.id)
        InMemoryTeamStore.invites.entries.removeAll { it.value == team.id }
        InMemoryTeamStore.userTeams.remove(team.ownerUid)
        Unit
    }

    override fun deleteAccount(password: String?) = guarded {
        val userId = requireUid()
        accountEmail?.let { mail ->
            val account = InMemoryTeamStore.accounts[mail]
            if (account == null || account.first != userId || account.second != password.orEmpty()) {
                throw TeamException(TeamError.BAD_CREDENTIALS)
            }
        }
        val team = teamId?.let { InMemoryTeamStore.teams[it] }
        if (team != null && userId in team.members) {
            if (team.ownerUid == userId) {
                InMemoryTeamStore.teams.remove(team.id)
                InMemoryTeamStore.privateInvites.remove(team.id)
                InMemoryTeamStore.invites.entries.removeAll { it.value == team.id }
            } else {
                team.members.remove(userId)
            }
        }
        // The account pointer goes too (a worker pointer stays after leaving a team).
        InMemoryTeamStore.userTeams.remove(userId)
        InMemoryTeamStore.accounts.entries.removeAll { it.value.first == userId }
        refreshToken = null
        uid = ""
        Unit
    }

    override fun linkEmail(email: String, password: String): String = guarded {
        val userId = requireUid()
        val clean = email.trim().lowercase()
        if (!clean.contains('@') || clean.length > 120 || password.length < 6) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        val existing = InMemoryTeamStore.accounts[clean]
        if (existing != null && existing.first != userId) throw TeamException(TeamError.EMAIL_IN_USE)
        InMemoryTeamStore.accounts[clean] = userId to password
        accountEmail = clean
        clean
    }

    override fun sendPasswordReset(email: String) = guarded {
        if (!email.contains('@')) throw TeamException(TeamError.INVALID_INPUT)
    }

    override fun signInWithEmail(email: String, password: String): AuthResponse = guarded {
        val clean = email.trim().lowercase()
        val account = InMemoryTeamStore.accounts[clean]
        if (account == null || account.second != password) throw TeamException(TeamError.BAD_CREDENTIALS)
        val userId = account.first
        uid = userId
        accountEmail = clean
        refreshToken = "mem:$userId"
        val targetTeamId = InMemoryTeamStore.userTeams[userId] ?: throw TeamException(TeamError.NO_TEAM)
        val team = InMemoryTeamStore.teams[targetTeamId] ?: throw TeamException(TeamError.NO_TEAM)
        val me = team.members[userId] ?: throw TeamException(TeamError.NO_TEAM)
        return AuthResponse(
            token = refreshToken!!,
            session = TeamInfoDto(
                teamId = team.id,
                teamName = team.name,
                memberId = userId,
                memberName = me.name,
                role = me.role,
                inviteCode = if (!me.isPending && team.ownerUid == userId) InMemoryTeamStore.privateInvites[team.id].orEmpty() else "",
                email = clean,
                pending = me.isPending,
            ),
            members = if (me.isPending) emptyList() else membersOf(team),
            seq = team.seq,
        )
    }

    override fun markPaymentHandedOver(paymentId: String, handedAt: Long) = guarded {
        val (team, userId) = requireMembership()
        if (team.ownerUid != userId) throw TeamException(TeamError.FORBIDDEN)
        val existing = team.payments[paymentId] ?: throw TeamException(TeamError.NOT_FOUND)
        if (existing.cashHandedOverAt > 0) return@guarded
        team.payments[paymentId] = existing.copy(cashHandedOverAt = handedAt, ownerConfirmed = true)
    }

    override fun sync(
        since: Long,
        jobs: List<TeamJobDto>,
        entries: List<TeamEntryDto>,
        payments: List<TeamPaymentDto>,
        daysOff: List<TeamDayOffDto>,
    ): SyncResponse = guarded {
        val (team, userId) = requireMembership()
        val me = team.members.getValue(userId)
        // Older app versions stored the invite code in member documents: the owner clears every
        // member document on sync, a member clears their own.
        me.inviteCode = ""
        if (me.role == "owner") team.members.values.forEach { it.inviteCode = "" }
        if (me.role == "owner") return@guarded syncOwner(team, me, userId, since, jobs, entries, payments, daysOff)
        return@guarded syncWorker(team, me, userId, since, jobs, entries, payments, daysOff)
    }

    /** Owner: push every job and entry change, pull everything changed since the cursor. */
    private fun syncOwner(
        team: InMemoryTeamStore.Team,
        me: InMemoryTeamStore.Member,
        userId: String,
        since: Long,
        jobs: List<TeamJobDto>,
        entries: List<TeamEntryDto>,
        payments: List<TeamPaymentDto>,
        daysOff: List<TeamDayOffDto>,
    ): SyncResponse {
        var seq = team.seq
        val finalJobs = linkedMapOf<String, TeamJobDto>()
        val finalEntries = linkedMapOf<String, TeamEntryDto>()

        for (input in jobs) {
            validateJob(input)
            val existing = team.jobs[input.id]
            if (existing != null && existing.updatedAt >= input.updatedAt) {
                finalJobs[input.id] = existing
                continue
            }
            seq += 1
            val stored = input.copy(
                title = input.title.trim(),
                description = input.description.trim(),
                address = input.address.trim(),
                contactName = input.contactName.trim(),
                contactPhone = input.contactPhone.trim(),
                createdBy = existing?.createdBy?.ifBlank { null } ?: userId,
                createdByName = existing?.createdByName?.ifBlank { null } ?: me.name,
            )
            team.jobs[input.id] = stored
            team.jobSeqs[input.id] = seq
            finalJobs[input.id] = stored
            // A new assignment bumps the worker's job revision (same as the Firestore rules).
            val oldAssigned = existing?.assignedUids ?: emptyList()
            for (uid in stored.assignedUids) {
                if (uid != userId && uid !in oldAssigned) {
                    team.members[uid]?.let { it.jobsRev += 1 }
                }
            }
        }

        if (payments.isNotEmpty()) throw TeamException(TeamError.FORBIDDEN)
        // Days off are marked by workers only; the owner reads them.
        if (daysOff.isNotEmpty()) throw TeamException(TeamError.FORBIDDEN)

        for (input in entries) {
            validateEntry(input)
            val existing = team.entries[input.id]
            if (existing != null && me.role != "owner" && existing.memberId != userId) {
                throw TeamException(TeamError.FORBIDDEN)
            }
            if (existing != null && existing.jobId != input.jobId) throw TeamException(TeamError.INVALID_INPUT)
            val job = team.jobs[input.jobId]
            if (existing == null && job == null) throw TeamException(TeamError.NOT_FOUND)
            if (existing != null && existing.updatedAt >= input.updatedAt) {
                finalEntries[input.id] = existing
                continue
            }
            seq += 1
            val stored = input.copy(
                memberId = existing?.memberId?.ifBlank { null } ?: userId,
                memberName = existing?.memberName?.ifBlank { null } ?: me.name,
                note = input.note.trim(),
                deleted = input.deleted || (existing == null && job?.deleted == true),
            )
            team.entries[input.id] = stored
            team.entrySeqs[input.id] = seq
            finalEntries[input.id] = stored
        }
        team.seq = seq

        val pulledJobs = team.jobs.filter { (team.jobSeqs[it.key] ?: 0L) > since }
        val pulledEntries = team.entries.filter { (team.entrySeqs[it.key] ?: 0L) > since }
        val pulledDaysOff = team.daysOff.filter { (team.dayOffSeqs[it.key] ?: 0L) > since }
        return SyncResponse(
            seq = seq,
            jobs = LinkedHashMap<String, TeamJobDto>().apply {
                putAll(pulledJobs)
                putAll(finalJobs)
            }.values.toList(),
            entries = LinkedHashMap<String, TeamEntryDto>().apply {
                putAll(pulledEntries)
                putAll(finalEntries)
            }.values.toList(),
            members = membersOf(team),
            payments = team.payments.values.toList(),
            daysOff = pulledDaysOff.values.toList(),
        )
    }

    /** Worker: push own status changes and entries, pull all assigned jobs and changed entries. */
    private fun syncWorker(
        team: InMemoryTeamStore.Team,
        me: InMemoryTeamStore.Member,
        userId: String,
        since: Long,
        jobs: List<TeamJobDto>,
        entries: List<TeamEntryDto>,
        payments: List<TeamPaymentDto>,
        daysOff: List<TeamDayOffDto>,
    ): SyncResponse {
        var seq = team.seq
        val finalEntries = linkedMapOf<String, TeamEntryDto>()

        for (input in jobs) {
            validateJob(input)
            // Same as FirebaseTeamApi: only the status is used, and an outdated change is skipped.
            val existing = team.jobs[input.id] ?: continue
            if (userId !in existing.assignedUids) continue
            if (input.updatedAt <= existing.updatedAt) continue
            if (!allowedWorkerStatusChange(existing.status, input.status)) continue
            seq += 1
            val stored = existing.copy(status = input.status, updatedAt = input.updatedAt)
            team.jobs[input.id] = stored
            team.jobSeqs[input.id] = seq
        }

        for (input in entries) {
            validateEntry(input)
            val existing = team.entries[input.id]
            if (existing != null && existing.memberId != userId) {
                throw TeamException(TeamError.FORBIDDEN)
            }
            if (existing != null && existing.jobId != input.jobId) throw TeamException(TeamError.INVALID_INPUT)
            val job = team.jobs[input.jobId]
            if (existing == null && job == null) throw TeamException(TeamError.NOT_FOUND)
            if (existing != null && existing.updatedAt >= input.updatedAt) {
                finalEntries[input.id] = existing
                continue
            }
            seq += 1
            val stored = input.copy(
                memberId = existing?.memberId?.ifBlank { null } ?: userId,
                memberName = existing?.memberName?.ifBlank { null } ?: me.name,
                note = input.note.trim(),
                deleted = input.deleted || (existing == null && job?.deleted == true),
            )
            team.entries[input.id] = stored
            team.entrySeqs[input.id] = seq
            finalEntries[input.id] = stored
        }

        // Days off: a worker marks own days when they cannot work.
        for (input in daysOff) {
            validateDayOff(input)
            val existing = team.daysOff[input.id]
            if (existing != null && existing.memberId != userId) throw TeamException(TeamError.FORBIDDEN)
            if (existing != null && existing.updatedAt >= input.updatedAt) continue
            seq += 1
            val stored = input.copy(
                memberId = existing?.memberId?.ifBlank { null } ?: userId,
                memberName = existing?.memberName?.ifBlank { null } ?: me.name,
                deleted = input.deleted,
            )
            team.daysOff[input.id] = stored
            team.dayOffSeqs[input.id] = seq
        }

        // Payments are write-once: an existing document never changes and a retry is a no-op.
        for (input in payments.sortedBy { it.kind == TeamPaymentKind.CORRECTION }) {
            validatePayment(input)
            val existing = team.payments[input.id]
            if (existing != null) {
                if (existing.workerUid != userId) throw TeamException(TeamError.FORBIDDEN)
                continue
            }
            if (input.jobId !in team.jobs) throw TeamException(TeamError.FORBIDDEN)
            if (input.kind == TeamPaymentKind.CORRECTION) {
                val original = team.payments[input.correctsId] ?: throw TeamException(TeamError.NOT_FOUND)
                if (original.workerUid != userId ||
                    original.jobId != input.jobId ||
                    original.kind != TeamPaymentKind.PAYMENT
                ) {
                    throw TeamException(TeamError.FORBIDDEN)
                }
            }
            team.payments[input.id] = input.copy(
                workerUid = userId,
                workerName = me.name,
                note = input.note.trim(),
                cashHandedOverAt = 0,
                ownerConfirmed = false,
            )
        }
        team.seq = seq

        val assignedJobs = team.jobs.values.filter { userId in it.assignedUids }
        val pulledEntries = team.entries.filter { (team.entrySeqs[it.key] ?: 0L) > since }
        return SyncResponse(
            seq = seq,
            jobs = assignedJobs,
            entries = LinkedHashMap<String, TeamEntryDto>().apply {
                putAll(pulledEntries)
                putAll(finalEntries)
            }.values.toList(),
            members = membersOf(team),
            jobsFullReplace = true,
            payments = team.payments.values.filter { it.workerUid == userId },
            daysOff = team.daysOff.values.filter { it.memberId == userId },
            daysOffFullReplace = true,
        )
    }

    private fun allowedWorkerStatusChange(from: String, to: String): Boolean =
        (from == TeamJobStatus.PLANNED && (to == TeamJobStatus.STARTED || to == TeamJobStatus.DONE)) ||
            (from == TeamJobStatus.STARTED && to == TeamJobStatus.DONE)

    private inline fun <T> guarded(block: () -> T): T = synchronized(InMemoryTeamStore.lock) {
        if (InMemoryTeamStore.networkDown) throw TeamException(TeamError.NETWORK)
        block()
    }

    private fun requireUid(): String {
        uid?.takeIf { it.isNotBlank() }?.let { return it }
        val newUid = UUID.randomUUID().toString()
        uid = newUid
        refreshToken = "mem:$newUid"
        return newUid
    }

    private fun requireMembership(): Pair<InMemoryTeamStore.Team, String> {
        val currentTeamId = teamId ?: throw TeamException(TeamError.UNAUTHORIZED)
        val userId = requireUid()
        val team = InMemoryTeamStore.teams[currentTeamId] ?: throw TeamException(TeamError.UNAUTHORIZED)
        val me = team.members[userId] ?: throw TeamException(TeamError.UNAUTHORIZED)
        // A pending requester has no access to team data until the owner accepts.
        if (me.isPending) throw TeamException(TeamError.FORBIDDEN)
        return team to userId
    }

    private fun membersOf(team: InMemoryTeamStore.Team): List<TeamMemberDto> =
        team.members.values
            .sortedWith(compareBy({ it.joinedAt }, { it.uid }))
            .map { TeamMemberDto(it.uid, it.name, it.role, it.joinedAt, it.status) }

    private fun newInviteCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return String(CharArray(8) { alphabet[random.nextInt(alphabet.length)] })
    }

    private fun validateJob(job: TeamJobDto) {
        val title = job.title.trim()
        if (job.id.isBlank() || job.id.length > 100) throw TeamException(TeamError.INVALID_INPUT)
        if (title.isEmpty() || title.length > 200) throw TeamException(TeamError.INVALID_INPUT)
        if (job.description.length > 4000 || job.address.length > 500) throw TeamException(TeamError.INVALID_INPUT)
        if (job.workDate < 0 || job.workDate > 3_000_000) throw TeamException(TeamError.INVALID_INPUT)
        if (job.currency !in setOf("GBP", "EUR", "NOK")) throw TeamException(TeamError.INVALID_INPUT)
        if (job.updatedAt < 0) throw TeamException(TeamError.INVALID_INPUT)
        if (job.startMinute < -1 || job.startMinute > 1440 || job.endMinute < -1 || job.endMinute > 1440) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        if (job.startMinute >= 0 && job.endMinute >= 0 && job.endMinute < job.startMinute) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        if (job.contactName.length > 80 || job.contactPhone.length > 40) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        if (job.assignedUids.size > 50 || job.assignedUids.any { it.isBlank() || it.length > 128 }) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        if (job.assignedUids.distinct().size != job.assignedUids.size) throw TeamException(TeamError.INVALID_INPUT)
        if (job.amountToCollectMinor < 0 || job.amountToCollectMinor > FirebaseTeamApi.MAX_AMOUNT_MINOR) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        if (job.status !in TeamJobStatus.ALL) throw TeamException(TeamError.INVALID_INPUT)
    }

    private fun validatePayment(payment: TeamPaymentDto) {
        if (payment.id.isBlank() || payment.id.length > 100) throw TeamException(TeamError.INVALID_INPUT)
        if (payment.jobId.isBlank() || payment.jobId.length > 100) throw TeamException(TeamError.INVALID_INPUT)
        if (payment.currency !in setOf("GBP", "EUR", "NOK")) throw TeamException(TeamError.INVALID_INPUT)
        if (payment.method !in TeamPaymentMethod.ALL) throw TeamException(TeamError.INVALID_INPUT)
        if (payment.paidAt <= 0) throw TeamException(TeamError.INVALID_INPUT)
        if (payment.note.length > 500) throw TeamException(TeamError.INVALID_INPUT)
        if (payment.amountMinor == 0L || payment.amountMinor > FirebaseTeamApi.MAX_AMOUNT_MINOR || payment.amountMinor < -FirebaseTeamApi.MAX_AMOUNT_MINOR) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        when (payment.kind) {
            TeamPaymentKind.PAYMENT -> if (payment.amountMinor <= 0) throw TeamException(TeamError.INVALID_INPUT)
            TeamPaymentKind.CORRECTION -> {
                if (payment.amountMinor >= 0) throw TeamException(TeamError.INVALID_INPUT)
                if (payment.correctsId.isBlank() || payment.correctsId.length > 100) {
                    throw TeamException(TeamError.INVALID_INPUT)
                }
            }
            else -> throw TeamException(TeamError.INVALID_INPUT)
        }
    }

    private fun validateDayOff(dayOff: TeamDayOffDto) {
        if (dayOff.id.isBlank() || dayOff.id.length > 160) throw TeamException(TeamError.INVALID_INPUT)
        if (dayOff.memberId.isBlank() || dayOff.memberId.length > 128) throw TeamException(TeamError.INVALID_INPUT)
        if (dayOff.memberName.length > 80) throw TeamException(TeamError.INVALID_INPUT)
        if (dayOff.workDate < 0 || dayOff.workDate > 3_000_000) throw TeamException(TeamError.INVALID_INPUT)
        if (dayOff.updatedAt < 0) throw TeamException(TeamError.INVALID_INPUT)
    }

    private fun validateEntry(entry: TeamEntryDto) {
        if (entry.id.isBlank() || entry.id.length > 100) throw TeamException(TeamError.INVALID_INPUT)
        if (entry.jobId.isBlank() || entry.jobId.length > 100) throw TeamException(TeamError.INVALID_INPUT)
        if (entry.workDate < 0 || entry.workDate > 3_000_000) throw TeamException(TeamError.INVALID_INPUT)
        if (entry.minutes !in 0..(24 * 60)) throw TeamException(TeamError.INVALID_INPUT)
        if (entry.expenseMinor < 0) throw TeamException(TeamError.INVALID_INPUT)
        if (entry.note.length > 2000) throw TeamException(TeamError.INVALID_INPUT)
        if (!entry.deleted && entry.minutes == 0 && entry.expenseMinor == 0L) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        if (entry.updatedAt < 0) throw TeamException(TeamError.INVALID_INPUT)
    }
}
