package com.worklog.app.team

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/** Base addresses of the Firebase services. Tests point them to the local emulators. */
data class FirebaseEndpoints(
    val firestore: String = "https://firestore.googleapis.com",
    val identity: String = "https://identitytoolkit.googleapis.com",
    val token: String = "https://securetoken.googleapis.com",
)

/**
 * Team backend on Firebase: anonymous Firebase Authentication plus Cloud Firestore.
 *
 * Data layout (all access is checked by Firestore security rules):
 *   teams/{teamId}                       name, ownerUid, seq, memberCount, pendingCount, createdAt
 *   teams/{teamId}/private/invite        code (owner read only)
 *   teams/{teamId}/members/{uid}         name, role, joinedAt, uid, jobsRev, status (+ inviteCode only while a request waits)
 *   teams/{teamId}/jobs/{jobId}          job fields + serverSeq
 *   teams/{teamId}/entries/{entryId}     work entry fields + serverSeq
 *   teams/{teamId}/payments/{paymentId}  collected payment or correction (write-once)
 *   users/{uid}                          teamId pointer (sign-in on a new phone)
 *   inviteCodes/{code}                   teamId, ownerUid
 *
 * A person who joins with the invite code first gets a pending member document (status = pending).
 * The owner accepts or declines it. Only an active member (status missing or active) can read the
 * team data. A pending requester can read only the team document (name, owner id, counters)
 * and the own member document. The invite code is stored in the pending member document only
 * while the request waits: the joiner clears it at once, the owner clears it on accept, and the
 * app clears it from member documents written by older app versions.
 *
 * The app talks to the Firebase REST API directly, so it needs no Firebase SDK or
 * google-services.json. Member IDs are the Firebase anonymous user IDs, which lets the
 * security rules check membership with one document lookup.
 */
class FirebaseTeamApi(
    private val projectId: String,
    private val apiKey: String,
    session: TeamSession? = null,
    private val endpoints: FirebaseEndpoints = FirebaseEndpoints(),
    /** Sent to the sign-in services, so the API key can be restricted to this Android app. */
    private val clientHeaders: Map<String, String> = emptyMap(),
) : TeamBackend {
    private val teamId: String? = session?.teamId?.takeIf { it.isNotBlank() }
    private val memberId: String? = session?.memberId?.takeIf { it.isNotBlank() }
    private val pendingSession: Boolean = session?.pending == true
    private val accountEmail: String? = session?.email?.takeIf { it.isNotBlank() }

    override var refreshToken: String? = session?.token
        private set
    private var idToken: String? = null
    private var idTokenExpiresAt: Long = 0L
    private var uid: String? = memberId

    private val documents =
        "${endpoints.firestore}/v1/projects/$projectId/databases/(default)/documents"
    private val documentPrefix = "projects/$projectId/databases/(default)/documents"

    // ------------------------------------------------------------------
    // Public TeamBackend API
    // ------------------------------------------------------------------

    override fun createTeam(name: String, ownerName: String): AuthResponse {
        val userId = requireUid()
        val created = System.currentTimeMillis()
        val newTeamId = UUID.randomUUID().toString()
        val code = newInviteCode()
        // 1. Create the team document. The owner membership is added in step 2, because
        //    Firestore rules see the pre-commit state when several documents change together.
        retrying {
            commit(
                listOf(
                    writeUpdate(
                        "teams/$newTeamId",
                        fields(
                            "name" to name,
                            "ownerUid" to userId,
                            "seq" to 0L,
                            "memberCount" to 1L,
                            "createdAt" to created,
                        ),
                        listOf("name", "ownerUid", "seq", "memberCount", "createdAt"),
                        mustNotExist = true,
                    ),
                ),
            )
            // 2. Add the owner to the members, publish the invite code and store the
            //    owner-only copy of the code.
            commit(
                listOf(
                    writeUpdate(
                        "teams/$newTeamId/members/$userId",
                        fields(
                            "name" to ownerName,
                            "role" to "owner",
                            "joinedAt" to created,
                            "uid" to userId,
                            "jobsRev" to 0L,
                        ),
                        listOf("name", "role", "joinedAt", "uid", "jobsRev"),
                        mustNotExist = true,
                    ),
                    writeUpdate(
                        "inviteCodes/$code",
                        fields("teamId" to newTeamId, "ownerUid" to userId),
                        listOf("teamId", "ownerUid"),
                        mustNotExist = true,
                    ),
                    writeUpdate(
                        "teams/$newTeamId/private/invite",
                        fields("code" to code),
                        listOf("code"),
                        mustNotExist = true,
                    ),
                ),
            )
        }
        // 3. Remember the team of this account so email sign-in on a new phone finds it. The
        //    team exists already, so a failure here must not fail the creation; linkEmail
        //    writes the pointer again.
        rememberUserTeam(userId, newTeamId)
        return AuthResponse(
            token = refreshToken ?: throw TeamException(TeamError.UNAUTHORIZED),
            session = TeamInfoDto(
                teamId = newTeamId,
                teamName = name,
                memberId = userId,
                memberName = ownerName,
                role = "owner",
                inviteCode = code,
            ),
            members = listOf(TeamMemberDto(userId, ownerName, "owner", created)),
            seq = 0,
        )
    }

    override fun joinTeam(inviteCode: String, name: String): AuthResponse {
        val userId = requireUid()
        val code = inviteCode.trim().uppercase()
        if (code.length != 8 || code.any { it !in INVITE_ALPHABET }) throw TeamException(TeamError.INVITE_INVALID)
        val invite = getDoc("inviteCodes/$code", allowMissing = true)
            ?: throw TeamException(TeamError.INVITE_INVALID)
        val joinedTeamId = invite.str("teamId")
        if (joinedTeamId.isBlank()) throw TeamException(TeamError.INVITE_INVALID)

        // Already a member or a pending requester (for example after a retry or a new sign-in).
        val existingMember = getDocAllowForbidden("teams/$joinedTeamId/members/$userId")
        val memberName = existingMember?.str("name")?.ifBlank { null } ?: name
        if (existingMember == null) {
            // The joiner cannot read the team document before requesting to join. The rules
            // check the invite code and the team limit, and count the request atomically. The
            // owner must accept the request before the member sees any team data.
            try {
                retrying {
                    commit(
                        listOf(
                            writeUpdate(
                                "teams/$joinedTeamId/members/$userId",
                                fields(
                                    "name" to name,
                                    "role" to "member",
                                    "joinedAt" to System.currentTimeMillis(),
                                    "uid" to userId,
                                    "inviteCode" to code,
                                    "jobsRev" to 0L,
                                    "status" to TeamMemberStatus.PENDING,
                                ),
                                listOf("name", "role", "joinedAt", "uid", "inviteCode", "jobsRev", "status"),
                                mustNotExist = true,
                            ),
                            writeIncrement("teams/$joinedTeamId", "pendingCount", 1L),
                        ),
                    )
                }
            } catch (error: TeamException) {
                // The code is valid, so the rules refuse a request only when the team is full.
                if (error.error == TeamError.FORBIDDEN) throw TeamException(TeamError.TEAM_FULL, error)
                throw error
            }
        }
        // The invite code is only needed for the request itself. Clear it at once, so the
        // pending member document does not keep a usable code while the owner decides.
        clearOwnInviteCode(joinedTeamId, userId)
        rememberUserTeam(userId, joinedTeamId)
        val team = getDoc("teams/$joinedTeamId", allowMissing = true)
            ?: throw TeamException(TeamError.UNAUTHORIZED)
        val status = existingMember?.str("status")?.ifBlank { TeamMemberStatus.ACTIVE } ?: TeamMemberStatus.PENDING
        if (status == TeamMemberStatus.PENDING) {
            // A pending requester reads only the team document and the own member document.
            return AuthResponse(
                token = refreshToken ?: throw TeamException(TeamError.UNAUTHORIZED),
                session = TeamInfoDto(
                    teamId = joinedTeamId,
                    teamName = team.str("name"),
                    memberId = userId,
                    memberName = memberName,
                    role = existingMember?.str("role")?.ifBlank { "member" } ?: "member",
                    inviteCode = "",
                    pending = true,
                ),
                members = emptyList(),
                seq = team.long("seq"),
            )
        }
        val members = listMembers(joinedTeamId)
        return AuthResponse(
            token = refreshToken ?: throw TeamException(TeamError.UNAUTHORIZED),
            session = TeamInfoDto(
                teamId = joinedTeamId,
                teamName = team.str("name"),
                memberId = userId,
                memberName = memberName,
                role = members.firstOrNull { it.id == userId }?.role ?: "member",
                // The invite code is for the owner only.
                inviteCode = "",
            ),
            members = members,
            seq = team.long("seq"),
        )
    }

    override fun getTeam(): TeamInfoResponse {
        val sessionTeamId = requireTeamId()
        val userId = requireUid()
        val member = getDoc("teams/$sessionTeamId/members/$userId", allowMissing = true)
            ?: throw TeamException(if (pendingSession) TeamError.REQUEST_DECLINED else TeamError.UNAUTHORIZED)
        val team = getDoc("teams/$sessionTeamId", allowMissing = true)
            ?: throw TeamException(TeamError.UNAUTHORIZED)
        val role = member.str("role")
        val owner = team.str("ownerUid") == userId
        if (member.str("status") == TeamMemberStatus.PENDING) {
            // Waiting for the owner: pending requesters cannot list the members. Clear the
            // invite code from the own pending document if an older app kept it there.
            scrubLegacyInviteCodes(sessionTeamId, userId, own = member, owner = false, docs = emptyList())
            return TeamInfoResponse(
                session = TeamInfoDto(
                    teamId = sessionTeamId,
                    teamName = team.str("name"),
                    memberId = userId,
                    memberName = member.str("name"),
                    role = role,
                    inviteCode = "",
                    pending = true,
                ),
                members = emptyList(),
                seq = team.long("seq"),
            )
        }
        val memberDocs = listMemberDocs(sessionTeamId)
        // Older app versions stored the invite code in member documents. A member clears own
        // copy; the owner clears every member document. Best effort, so a failed cleanup never
        // blocks the Team screen; the next refresh tries again.
        scrubLegacyInviteCodes(sessionTeamId, userId, own = member, owner = owner, docs = memberDocs)
        return TeamInfoResponse(
            session = TeamInfoDto(
                teamId = sessionTeamId,
                teamName = team.str("name"),
                memberId = userId,
                memberName = member.str("name"),
                role = role,
                // Members never read the invite code.
                inviteCode = if (owner) ownerInviteCode(sessionTeamId, team) else "",
            ),
            members = memberDocs.map(::memberFromDoc),
            seq = team.long("seq"),
        )
    }

    /** Reads the owner-only invite code. Migrates a 1.3.0 team that still has it in the team document. */
    private fun ownerInviteCode(sessionTeamId: String, team: FirestoreDoc): String {
        val secret = getDoc("teams/$sessionTeamId/private/invite", allowMissing = true)
        val stored = secret?.str("code").orEmpty()
        if (stored.isNotBlank()) return stored
        val legacy = team.str("inviteCode")
        if (legacy.isBlank()) return ""
        // Teams created by app version 1.3.0 store the code in the team document, where every
        // member could read it. Move it to the owner-only document and remove the field.
        runCatching {
            val kept = listOf(
                "name" to team.str("name"),
                "ownerUid" to team.str("ownerUid"),
                "seq" to team.long("seq"),
                "memberCount" to team.long("memberCount"),
                "createdAt" to team.long("createdAt"),
            )
            commit(
                listOf(
                    writeUpdate(
                        "teams/$sessionTeamId/private/invite",
                        fields("code" to legacy),
                        listOf("code"),
                        mustNotExist = true,
                    ),
                    writeUpdate(
                        "teams/$sessionTeamId",
                        fields(*kept.toTypedArray()),
                        kept.map { it.first },
                        updateTime = team.updateTime,
                    ),
                ),
            )
        }
        return legacy
    }

    override fun rotateInvite(): String = retrying { rotateInviteOnce() }

    private fun rotateInviteOnce(): String {
        val sessionTeamId = requireTeamId()
        val userId = requireUid()
        val team = getDoc("teams/$sessionTeamId", allowMissing = true)
            ?: throw TeamException(TeamError.UNAUTHORIZED)
        if (team.str("ownerUid") != userId) throw TeamException(TeamError.FORBIDDEN)
        val secret = getDoc("teams/$sessionTeamId/private/invite", allowMissing = true)
        val oldCode = secret?.str("code")?.takeIf { it.isNotBlank() } ?: ownerInviteCode(sessionTeamId, team)
        val newCode = newInviteCode()
        // Create the new code first, then switch the owner-only copy, then remove the old
        // code, so a failure never leaves the team with a code that does not resolve.
        commit(
            listOf(
                writeUpdate(
                    "inviteCodes/$newCode",
                    fields("teamId" to sessionTeamId, "ownerUid" to userId),
                    listOf("teamId", "ownerUid"),
                    mustNotExist = true,
                ),
            ),
        )
        val latestSecret = getDoc("teams/$sessionTeamId/private/invite", allowMissing = true)
        commit(
            listOf(
                writeUpdate(
                    "teams/$sessionTeamId/private/invite",
                    fields("code" to newCode),
                    listOf("code"),
                    mustNotExist = latestSecret == null,
                    updateTime = latestSecret?.updateTime,
                ),
            ),
        )
        if (oldCode.isNotBlank() && oldCode != newCode) {
            runCatching { commit(listOf(writeDelete("inviteCodes/$oldCode"))) }
        }
        return newCode
    }

    override fun removeMember(memberId: String) = retrying { removeMemberOnce(memberId) }

    private fun removeMemberOnce(memberId: String) {
        val sessionTeamId = requireTeamId()
        val userId = requireUid()
        val team = getDoc("teams/$sessionTeamId", allowMissing = true)
            ?: throw TeamException(TeamError.UNAUTHORIZED)
        if (team.str("ownerUid") != userId) throw TeamException(TeamError.FORBIDDEN)
        if (memberId == team.str("ownerUid")) throw TeamException(TeamError.OWNER_CANNOT_LEAVE)
        val target = getDoc("teams/$sessionTeamId/members/$memberId", allowMissing = true)
            ?: throw TeamException(TeamError.NOT_FOUND)
        if (target.str("status") == TeamMemberStatus.PENDING) {
            // Removing a pending request lowers pendingCount, not memberCount.
            commit(
                listOf(
                    writeDelete("teams/$sessionTeamId/members/$memberId", target.updateTime),
                    writeUpdate(
                        "teams/$sessionTeamId",
                        fields("pendingCount" to maxOf(0L, team.long("pendingCount") - 1L)),
                        listOf("pendingCount"),
                        updateTime = team.updateTime,
                    ),
                ),
            )
            return
        }
        commit(
            listOf(
                writeDelete("teams/$sessionTeamId/members/$memberId", target.updateTime),
                writeUpdate(
                    "teams/$sessionTeamId",
                    fields("memberCount" to maxOf(0L, team.long("memberCount") - 1L)),
                    listOf("memberCount"),
                    updateTime = team.updateTime,
                ),
            ),
        )
    }

    override fun acceptMember(memberId: String) = retrying { acceptMemberOnce(memberId) }

    private fun acceptMemberOnce(memberId: String) {
        val sessionTeamId = requireTeamId()
        val userId = requireUid()
        val team = getDoc("teams/$sessionTeamId", allowMissing = true)
            ?: throw TeamException(TeamError.UNAUTHORIZED)
        if (team.str("ownerUid") != userId) throw TeamException(TeamError.FORBIDDEN)
        if (memberId == team.str("ownerUid")) throw TeamException(TeamError.INVALID_INPUT)
        val path = "teams/$sessionTeamId/members/$memberId"
        // A request cancelled while the owner looked at it is already gone: nothing to accept.
        val target = getDoc(path, allowMissing = true) ?: return
        if (target.str("status") != TeamMemberStatus.PENDING) return
        val active = team.long("memberCount")
        val pending = team.long("pendingCount")
        if (active >= MAX_TEAM_MEMBERS) throw TeamException(TeamError.TEAM_FULL)
        if (pending <= 0) throw TeamException(TeamError.SERVER)
        commit(
            listOf(
                // Accept and clear the invite code in the same update: the rules require the
                // code to be gone, so no member can read it from the members list.
                writeUpdate(
                    path,
                    fields("status" to TeamMemberStatus.ACTIVE),
                    listOf("status", "inviteCode"),
                    updateTime = target.updateTime,
                ),
                writeUpdate(
                    "teams/$sessionTeamId",
                    fields("memberCount" to active + 1L, "pendingCount" to pending - 1L),
                    listOf("memberCount", "pendingCount"),
                    updateTime = team.updateTime,
                ),
            ),
        )
    }

    override fun declineMember(memberId: String) = retrying { declineMemberOnce(memberId) }

    private fun declineMemberOnce(memberId: String) {
        val sessionTeamId = requireTeamId()
        val userId = requireUid()
        val team = getDoc("teams/$sessionTeamId", allowMissing = true)
            ?: throw TeamException(TeamError.UNAUTHORIZED)
        if (team.str("ownerUid") != userId) throw TeamException(TeamError.FORBIDDEN)
        val path = "teams/$sessionTeamId/members/$memberId"
        val target = getDoc(path, allowMissing = true) ?: return
        if (target.str("role") == "owner" || target.str("status") != TeamMemberStatus.PENDING) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        val pending = team.long("pendingCount")
        if (pending <= 0) throw TeamException(TeamError.SERVER)
        commit(
            listOf(
                writeDelete(path, target.updateTime),
                writeUpdate(
                    "teams/$sessionTeamId",
                    fields("pendingCount" to pending - 1L),
                    listOf("pendingCount"),
                    updateTime = team.updateTime,
                ),
            ),
        )
    }

    override fun leaveTeam() = retrying { leaveTeamOnce() }

    private fun leaveTeamOnce() {
        val sessionTeamId = requireTeamId()
        val userId = requireUid()
        val team = getDoc("teams/$sessionTeamId", allowMissing = true)
            ?: throw TeamException(TeamError.UNAUTHORIZED)
        val member = getDoc("teams/$sessionTeamId/members/$userId", allowMissing = true)
            ?: throw TeamException(TeamError.UNAUTHORIZED)
        if (member.str("role") == "owner" || team.str("ownerUid") == userId) {
            throw TeamException(TeamError.OWNER_CANNOT_LEAVE)
        }
        // A pending requester who cancels lowers pendingCount, not memberCount.
        val pending = member.str("status") == TeamMemberStatus.PENDING
        val countField = if (pending) "pendingCount" else "memberCount"
        val before = if (pending) team.long("pendingCount") else team.long("memberCount")
        commit(
            listOf(
                writeDelete("teams/$sessionTeamId/members/$userId", member.updateTime),
                writeUpdate(
                    "teams/$sessionTeamId",
                    fields(countField to maxOf(0L, before - 1L)),
                    listOf(countField),
                    updateTime = team.updateTime,
                ),
            ),
        )
    }

    override fun deleteTeam() = retrying { deleteTeamOnce() }

    /**
     * Deletes the Firebase account: a linked email account confirms its password first (fresh
     * sign-in), so a wrong password changes nothing. Then an owner's whole team or a member's
     * membership and join request are deleted, the account pointer is removed and the Firebase
     * sign-in is deleted last. A removed membership or a deleted team still deletes the account.
     */
    override fun deleteAccount(password: String?) {
        val email = accountEmail
        if (email != null) {
            val secret = password.orEmpty()
            if (secret.isEmpty()) throw TeamException(TeamError.INVALID_INPUT)
            val body = JSONObject()
                .put("email", email)
                .put("password", secret)
                .put("returnSecureToken", true)
            val response = try {
                http("POST", "${endpoints.identity}/v1/accounts:signInWithPassword?key=$apiKey", body, null)
            } catch (error: HttpError) {
                val message = error.value("message")
                val wrong = listOf("INVALID_PASSWORD", "INVALID_LOGIN_CREDENTIALS", "EMAIL_NOT_FOUND", "INVALID_EMAIL", "USER_DISABLED")
                throw TeamException(
                    if (wrong.any { message.contains(it, true) }) TeamError.BAD_CREDENTIALS else TeamError.SERVER,
                    error,
                )
            }
            val freshId = response.optString("idToken")
            val freshRefresh = response.optString("refreshToken")
            val localId = response.optString("localId")
            if (freshId.isBlank() || freshRefresh.isBlank() || localId.isBlank()) throw TeamException(TeamError.SERVER)
            idToken = freshId
            refreshToken = freshRefresh
            uid = localId
            val expires = response.optString("expiresIn").toLongOrNull() ?: 3600L
            idTokenExpiresAt = System.currentTimeMillis() + (expires - 60L).coerceAtLeast(30L) * 1000L
        }
        val userId = requireUid()
        val currentTeamId = teamId
        if (currentTeamId != null) {
            val team = try {
                getDoc("teams/$currentTeamId", allowMissing = true)
            } catch (error: TeamException) {
                // A removed member or an outsider cannot read the team any more. The account
                // still belongs to this user, so continue with the pointer and the sign-in.
                if (error.error == TeamError.UNAUTHORIZED) null else throw error
            }
            if (team != null) {
                if (team.str("ownerUid") == userId) {
                    try {
                        deleteTeamOnce()
                    } catch (error: TeamException) {
                        if (error.error == TeamError.FORBIDDEN) throw TeamException(TeamError.DELETE_REFUSED, error)
                        throw error
                    }
                } else {
                    try {
                        leaveTeamOnce()
                    } catch (error: TeamException) {
                        if (error.error != TeamError.UNAUTHORIZED && error.error != TeamError.NOT_FOUND) throw error
                    }
                }
            }
        }
        // A worker's pointer stays after leaving the team; delete it before the sign-in goes.
        val pointer = getDoc("users/$userId", allowMissing = true)
        if (pointer != null) {
            commit(listOf(writeDelete("users/$userId", pointer.updateTime)))
        }
        // Delete the Firebase Authentication user (anonymous or linked email/password).
        val body = JSONObject().put("idToken", authorise())
        try {
            http("POST", "${endpoints.identity}/v1/accounts:delete?key=$apiKey", body, null)
        } catch (error: HttpError) {
            val message = error.value("message")
            if (!message.contains("USER_NOT_FOUND", true)) throw TeamException(TeamError.SERVER, error)
        }
        idToken = null
        refreshToken = null
        idTokenExpiresAt = 0L
    }

    /**
     * Owner only: erases all team data from Firestore. The order keeps the data space closed
     * while it is emptied:
     * 0. a rules check: delete a job document that does not exist (a reserved id that no job
     *    can have). The new owner-delete rules allow this no-op and the older v1.4.4 rules
     *    refuse it, so old rules stop here with no change to team data or the account pointer;
     * 1. the invite code goes next, so no new join request can resolve the team;
     * 2. every other member is removed with the normal count protocol, so no worker can write
     *    new team data while the collections are deleted;
     * 3. jobs (also removed jobs with client contact details), entries, payments, days off and
     *    the owner-only invite copy are deleted in small commits;
     * 4. the owner membership, the team document and the owner's account pointer are deleted in
     *    one commit (the rules require this final shape). The pointer is deleted only here, so
     *    an interrupted wipe never blocks email sign-in while the team still exists.
     * The flow is retry-safe: a conflict or a network failure starts again with what is left.
     */
    private fun deleteTeamOnce() {
        val sessionTeamId = requireTeamId()
        val userId = requireUid()
        val team = getDoc("teams/$sessionTeamId", allowMissing = true) ?: return
        if (team.str("ownerUid") != userId) throw TeamException(TeamError.FORBIDDEN)

        // 0. Rules check: delete a missing job document. The reserved id is not a UUID, so no
        //    real job can have it. The new rules allow this no-op for the owner; older rules
        //    refuse it before any team data or the owner's account pointer changes.
        commit(listOf(writeDeleteMissing("teams/$sessionTeamId/jobs/$RULES_CHECK_JOB_ID")))

        // 1. Stop new joins before anything else. Without the inviteCodes document no request
        //    can resolve this team, and a pending request cannot become active.
        val secret = getDoc("teams/$sessionTeamId/private/invite", allowMissing = true)
        val inviteCode = secret?.str("code")?.takeIf { it.isNotBlank() } ?: team.str("inviteCode")
        if (inviteCode.isNotBlank() && getDoc("inviteCodes/$inviteCode", allowMissing = true) != null) {
            commit(listOf(writeDelete("inviteCodes/$inviteCode")))
        }

        // 2. Remove all other members with the count rules. After this only the owner can write.
        //    A member who leaves or cancels at the same moment is already gone (NOT_FOUND).
        for (member in listMembers(sessionTeamId)) {
            if (member.id == userId) continue
            try {
                removeMemberOnce(member.id)
            } catch (error: TeamException) {
                if (error.error != TeamError.NOT_FOUND) throw error
            }
        }

        // 3. Delete every team record. Another owner phone can still sync (only workers were
        //    blocked), so remember the team version and compare it after the sweep: a change
        //    means that phone wrote new team data, and the whole attempt starts again.
        val teamBeforeSweep = getDoc("teams/$sessionTeamId", allowMissing = true) ?: return
        deleteCollection(sessionTeamId, "jobs")
        deleteCollection(sessionTeamId, "entries")
        deleteCollection(sessionTeamId, "payments")
        deleteCollection(sessionTeamId, "daysOff")
        if (secret != null) {
            commit(listOf(writeDelete("teams/$sessionTeamId/private/invite", secret.updateTime)))
        }

        // 4. Final atomic commit: team, owner membership and the owner's account pointer.
        //    The pointer is deleted only here, so an interrupted wipe keeps email sign-in
        //    working. The updateTime preconditions make a concurrent sync or another owner
        //    phone fail the commit; retrying() then deletes what that phone wrote.
        val latestTeam = getDoc("teams/$sessionTeamId", allowMissing = true) ?: return
        if (latestTeam.updateTime != teamBeforeSweep.updateTime) throw RetryConflict()
        val ownerMember = getDoc("teams/$sessionTeamId/members/$userId", allowMissing = true)
        val writes = mutableListOf<JSONObject>()
        if (ownerMember != null) {
            writes += writeDelete("teams/$sessionTeamId/members/$userId", ownerMember.updateTime)
        }
        writes += writeDelete("teams/$sessionTeamId", latestTeam.updateTime)
        // Another signed-in device of this account may have written the pointer during the wipe.
        getDoc("users/$userId", allowMissing = true)?.let { pointerNow ->
            writes += writeDelete("users/$userId", pointerNow.updateTime)
        }
        commit(writes)
    }

    /** Deletes all documents of one team subcollection in batches. */
    private fun deleteCollection(sessionTeamId: String, collection: String) {
        var guard = 0
        while (guard++ < MAX_DELETE_LOOPS) {
            val page = firestore("GET", "/teams/$sessionTeamId/$collection?pageSize=$DELETE_PAGE_SIZE") ?: return
            val docs = page.optJSONArray("documents") ?: JSONArray()
            if (docs.length() == 0) return
            val paths = (0 until docs.length()).map { index ->
                "teams/$sessionTeamId/$collection/" + FirestoreDoc(docs.getJSONObject(index)).id
            }
            paths.chunked(DELETE_BATCH_SIZE).forEach { batch ->
                commit(batch.map { writeDelete(it) })
            }
        }
        throw TeamException(TeamError.SERVER)
    }

    /** [setUserTeam] for a team that was just created or joined: a failure is not fatal. */
    private fun rememberUserTeam(userId: String, targetTeamId: String) {
        try {
            retrying { setUserTeam(userId, targetTeamId) }
        } catch (_: TeamException) {
            // Without the pointer only email sign-in is affected, and linkEmail writes it again.
        }
    }

    /** Writes users/{uid}.teamId for this account (read and write by the same user only). */
    private fun setUserTeam(userId: String, targetTeamId: String) {
        val existing = getDoc("users/$userId", allowMissing = true)
        if (existing?.str("teamId") == targetTeamId) return
        commit(
            listOf(
                writeUpdate(
                    "users/$userId",
                    fields("teamId" to targetTeamId),
                    listOf("teamId"),
                    mustNotExist = existing == null,
                    updateTime = existing?.updateTime,
                ),
            ),
        )
    }

    override fun linkEmail(email: String, password: String): String {
        val clean = email.trim().lowercase()
        if (!clean.contains('@') || clean.length > 120 || password.length < 6) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        // Write the team pointer first. If this fails, the email is not linked yet and the user
        // can try again.
        val userId = requireUid()
        teamId?.let { current -> retrying { setUserTeam(userId, current) } }
        // accounts:signUp with the current idToken adds the email to the same account.
        // (accounts:update refuses a new email in projects with email enumeration protection.)
        val body = JSONObject()
            .put("idToken", authorise())
            .put("email", clean)
            .put("password", password)
            .put("returnSecureToken", true)
        val response = try {
            http("POST", "${endpoints.identity}/v1/accounts:signUp?key=$apiKey", body, null)
        } catch (error: HttpError) {
            val message = error.value("message")
            throw when {
                message.contains("EMAIL_EXISTS", true) -> TeamException(TeamError.EMAIL_IN_USE, error)
                message.contains("WEAK_PASSWORD", true) ||
                    message.contains("PASSWORD_DOES_NOT_MEET", true) ||
                    message.contains("INVALID_EMAIL", true) -> TeamException(TeamError.INVALID_INPUT, error)
                else -> TeamException(TeamError.SERVER, error)
            }
        }
        val newId = response.optString("idToken")
        if (newId.isNotBlank()) {
            idToken = newId
            val expires = response.optLong("expiresIn", 3600L)
            idTokenExpiresAt = System.currentTimeMillis() + (expires - 60L).coerceAtLeast(30L) * 1000L
        }
        val newRefresh = response.optString("refreshToken")
        if (newRefresh.isNotBlank()) refreshToken = newRefresh
        return response.optString("email").ifBlank { clean }
    }

    override fun sendPasswordReset(email: String) {
        val clean = email.trim().lowercase()
        if (!clean.contains('@') || clean.length > 120) throw TeamException(TeamError.INVALID_INPUT)
        val body = JSONObject().put("requestType", "PASSWORD_RESET").put("email", clean)
        try {
            http("POST", "${endpoints.identity}/v1/accounts:sendOobCode?key=$apiKey", body, null)
        } catch (error: HttpError) {
            val message = error.value("message")
            // Do not tell whether an account with this email exists.
            if (message.contains("EMAIL_NOT_FOUND", true)) return
            throw TeamException(
                if (message.contains("INVALID_EMAIL", true)) TeamError.INVALID_INPUT else TeamError.SERVER,
                error,
            )
        }
    }

    override fun signInWithEmail(email: String, password: String): AuthResponse {
        val clean = email.trim().lowercase()
        if (!clean.contains('@') || clean.length > 120 || password.isEmpty()) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        val body = JSONObject()
            .put("email", clean)
            .put("password", password)
            .put("returnSecureToken", true)
        val response = try {
            http("POST", "${endpoints.identity}/v1/accounts:signInWithPassword?key=$apiKey", body, null)
        } catch (error: HttpError) {
            val message = error.value("message")
            val wrong = listOf("INVALID_PASSWORD", "INVALID_LOGIN_CREDENTIALS", "EMAIL_NOT_FOUND", "INVALID_EMAIL", "USER_DISABLED")
            throw TeamException(
                if (wrong.any { message.contains(it, true) }) TeamError.BAD_CREDENTIALS else TeamError.SERVER,
                error,
            )
        }
        val newId = response.optString("idToken")
        val newRefresh = response.optString("refreshToken")
        val localId = response.optString("localId")
        if (newId.isBlank() || newRefresh.isBlank() || localId.isBlank()) {
            throw TeamException(TeamError.UNAUTHORIZED)
        }
        idToken = newId
        refreshToken = newRefresh
        uid = localId
        val expires = response.optString("expiresIn").toLongOrNull() ?: 3600L
        idTokenExpiresAt = System.currentTimeMillis() + (expires - 60L).coerceAtLeast(30L) * 1000L
        val pointer = getDoc("users/$localId", allowMissing = true)
        val targetTeamId = pointer?.str("teamId").orEmpty()
        if (targetTeamId.isBlank()) throw TeamException(TeamError.NO_TEAM)
        // The pointer stays after a member leaves or is removed.
        val member = getDoc("teams/$targetTeamId/members/$localId", allowMissing = true)
            ?: throw TeamException(TeamError.NO_TEAM)
        val team = getDoc("teams/$targetTeamId", allowMissing = true)
            ?: throw TeamException(TeamError.NO_TEAM)
        val role = member.str("role")
        val pending = member.str("status") == TeamMemberStatus.PENDING
        val owner = team.str("ownerUid") == localId
        return AuthResponse(
            token = newRefresh,
            session = TeamInfoDto(
                teamId = targetTeamId,
                teamName = team.str("name"),
                memberId = localId,
                memberName = member.str("name"),
                role = role,
                inviteCode = if (owner && !pending) ownerInviteCode(targetTeamId, team) else "",
                email = clean,
                pending = pending,
            ),
            members = if (pending) emptyList() else listMembers(targetTeamId),
            seq = team.long("seq"),
        )
    }

    override fun markPaymentHandedOver(paymentId: String, handedAt: Long) {
        val sessionTeamId = requireTeamId()
        val userId = requireUid()
        retrying {
            val team = getDoc("teams/$sessionTeamId", allowMissing = true)
                ?: throw TeamException(TeamError.UNAUTHORIZED)
            if (team.str("ownerUid") != userId) throw TeamException(TeamError.FORBIDDEN)
            val path = "teams/$sessionTeamId/payments/$paymentId"
            val existing = getDoc(path, allowMissing = true) ?: throw TeamException(TeamError.NOT_FOUND)
            if (existing.long("cashHandedOverAt") == 0L) {
                commit(
                    listOf(
                        writeUpdate(
                            path,
                            fields("cashHandedOverAt" to handedAt, "ownerConfirmed" to true),
                            listOf("cashHandedOverAt", "ownerConfirmed"),
                            updateTime = existing.updateTime,
                        ),
                    ),
                )
            }
        }
    }

    override fun sync(
        since: Long,
        jobs: List<TeamJobDto>,
        entries: List<TeamEntryDto>,
        payments: List<TeamPaymentDto>,
        daysOff: List<TeamDayOffDto>,
    ): SyncResponse {
        val sessionTeamId = requireTeamId()
        val userId = requireUid()
        // Confirm membership first; a removed member gets UNAUTHORIZED, a pending requester
        // cannot sync until the owner accepts.
        val me = getDoc("teams/$sessionTeamId/members/$userId", allowMissing = true)
            ?: throw TeamException(TeamError.UNAUTHORIZED)
        if (me.str("status") == TeamMemberStatus.PENDING) throw TeamException(TeamError.FORBIDDEN)
        val myRole = me.str("role")
        val myName = me.str("name")
        // Older app versions stored the invite code in the member document. Clear own copy
        // before the sync; the owner sync also clears it from the other member documents.
        scrubLegacyInviteCodes(sessionTeamId, userId, own = me, owner = false, docs = emptyList())

        // Workers push only their own status changes and entries, and pull only the
        // jobs assigned to them. The owner pushes and pulls all jobs.
        return retrying {
            if (myRole == "owner") {
                syncOnce(sessionTeamId, userId, myRole, myName, since, jobs, entries, payments, daysOff)
            } else {
                syncWorker(sessionTeamId, userId, myName, since, jobs, entries, payments, daysOff)
            }
        }
    }

    /** Repeats [block] with fresh data when another phone changed the same documents. */
    private fun <T> retrying(block: () -> T): T {
        repeat(MAX_CONFLICT_RETRIES) { attempt ->
            try {
                return block()
            } catch (conflict: RetryConflict) {
                if (attempt < MAX_CONFLICT_RETRIES - 1) Thread.sleep(100L * (attempt + 1) + (0..100L).random())
            }
        }
        throw TeamException(TeamError.SERVER)
    }

    /**
     * Writes changed records in small commits. The security rules evaluate at most 1000
     * expressions for one commit, so a phone that was offline for a long time cannot send
     * everything at once. Every commit moves the team sequence and requires that no other
     * phone moved it in the meantime. An interrupted sync continues safely: records that are
     * already stored are skipped the next time.
     */
    private inner class SequencedWriter(private val sessionTeamId: String, team: FirestoreDoc) {
        var seq = team.long("seq")
            private set
        private var teamUpdateTime = team.updateTime
        private val waiting = mutableListOf<JSONObject>()
        private var records = 0

        fun nextSeq(): Long = ++seq

        fun add(vararg writes: JSONObject) {
            waiting += writes
            records += 1
            if (records >= RECORDS_PER_COMMIT) flush()
        }

        fun flush() {
            if (waiting.isEmpty()) return
            waiting += writeUpdate(
                "teams/$sessionTeamId",
                fields("seq" to seq),
                listOf("seq"),
                updateTime = teamUpdateTime,
            )
            val results = commit(waiting.toList())?.optJSONArray("writeResults")
            teamUpdateTime = results?.optJSONObject(results.length() - 1)?.optString("updateTime").orEmpty()
            waiting.clear()
            records = 0
        }
    }

    // ------------------------------------------------------------------
    // Sync
    // ------------------------------------------------------------------

    private fun syncOnce(
        sessionTeamId: String,
        userId: String,
        myRole: String,
        myName: String,
        since: Long,
        jobs: List<TeamJobDto>,
        entries: List<TeamEntryDto>,
        payments: List<TeamPaymentDto>,
        daysOff: List<TeamDayOffDto>,
    ): SyncResponse {
        // No read/write transaction: every write is guarded by an updateTime precondition. A
        // concurrent change makes the commit fail with FAILED_PRECONDITION and the caller
        // retries with fresh data.
        val team = getDoc("teams/$sessionTeamId", allowMissing = true)
            ?: throw TeamException(TeamError.UNAUTHORIZED)
        if (team.long("seq") < 0) throw TeamException(TeamError.UNAUTHORIZED)
        val writer = SequencedWriter(sessionTeamId, team)
        val jobCache = mutableMapOf<String, JobState>()

        fun readJob(jobId: String): JobState {
            jobCache[jobId]?.let { return it }
            val doc = getDoc("teams/$sessionTeamId/jobs/$jobId", allowMissing = true)
            val state = JobState(doc, doc?.let { jobFromDoc(it) })
            jobCache[jobId] = state
            return state
        }

        // Echo of the final server state for every job and entry in this batch.
        val finalJobs = linkedMapOf<String, TeamJobDto>()
        val newlyAssigned = linkedSetOf<String>()
        val finalEntries = linkedMapOf<String, TeamEntryDto>()

        // Jobs first, so a new entry can point to a job in the same sync.
        // Only the owner creates and edits team jobs (enforced here and in the rules).
        if (jobs.isNotEmpty() && myRole != "owner") throw TeamException(TeamError.FORBIDDEN)
        for (input in jobs) {
            validateJob(input)
            val path = "teams/$sessionTeamId/jobs/${input.id}"
            val existingState = readJob(input.id)
            val existing = existingState.doc
            val existingJob = existingState.pair?.first
            if (existingJob != null && existingState.pair != null && existingJob.updatedAt >= input.updatedAt) {
                finalJobs[input.id] = existingJob
                continue
            }
            val seq = writer.nextSeq()
            val stored = input.copy(
                title = input.title.trim(),
                description = input.description.trim(),
                address = input.address.trim(),
                createdBy = existing?.str("createdBy")?.ifBlank { null } ?: userId,
                createdByName = existing?.str("createdByName")?.ifBlank { null } ?: myName,
            )
            val fields = jobFields(stored, seq)
            val keys = fields.keys().asSequence().toList()
            writer.add(
                if (existing == null) {
                    writeUpdate(path, fields, keys, mustNotExist = true)
                } else {
                    writeUpdate(path, fields, keys, updateTime = existing.updateTime)
                },
            )
            jobCache[input.id] = JobState(null, stored to seq)
            finalJobs[input.id] = stored
            // A new assignment moves the worker's job revision.
            newlyAssigned += stored.assignedUids.filter { it != userId && it !in existingJob?.assignedUids.orEmpty() }
        }
        writer.flush()
        // Once per worker: the rules allow the revision to grow by one in a commit.
        for (uid in newlyAssigned) {
            if (getDoc("teams/$sessionTeamId/members/$uid", allowMissing = true) != null) {
                commit(listOf(writeIncrement("teams/$sessionTeamId/members/$uid", "jobsRev", 1)))
            }
        }

        // Payments are written by workers only; the owner marks them handed over separately.
        if (payments.isNotEmpty()) throw TeamException(TeamError.FORBIDDEN)
        // Days off are marked by workers only; the owner reads them to warn before assigning.
        if (daysOff.isNotEmpty()) throw TeamException(TeamError.FORBIDDEN)

        for (input in entries) {
            validateEntry(input)
            val path = "teams/$sessionTeamId/entries/${input.id}"
            val existing = getDoc(path, allowMissing = true)
            if (existing != null &&
                myRole != "owner" &&
                existing.str("memberId") != userId
            ) {
                throw TeamException(TeamError.FORBIDDEN)
            }
            if (existing != null && existing.str("jobId") != input.jobId) {
                throw TeamException(TeamError.INVALID_INPUT)
            }
            val jobState = readJob(input.jobId)
            val jobExists = jobState.doc != null || jobState.pair != null
            val jobDeleted = jobState.doc?.bool("deleted") ?: jobState.pair?.first?.deleted ?: false
            if (existing == null && !jobExists) throw TeamException(TeamError.NOT_FOUND)

            val existingEntry = existing?.let { entryFromDoc(it).first }
            if (existingEntry != null && existingEntry.updatedAt >= input.updatedAt) {
                finalEntries[input.id] = existingEntry
                continue
            }
            val seq = writer.nextSeq()
            // A colleague may have added work offline before they learned the job was deleted.
            // Store it as a tombstone so their sync succeeds.
            val deleted = input.deleted || (existing == null && jobDeleted)
            val stored = input.copy(
                memberId = existing?.str("memberId")?.ifBlank { null } ?: userId,
                memberName = existing?.str("memberName")?.ifBlank { null } ?: myName,
                note = input.note.trim(),
                deleted = deleted,
            )
            val fields = entryFields(stored, seq)
            val keys = fields.keys().asSequence().toList()
            writer.add(
                if (existing == null) {
                    writeUpdate(path, fields, keys, mustNotExist = true)
                } else {
                    writeUpdate(path, fields, keys, updateTime = existing.updateTime)
                },
            )
            finalEntries[input.id] = stored
        }

        writer.flush()

        // Pull everything that changed since the caller's cursor.
        val pulledJobs = queryServerSeqGt(sessionTeamId, "jobs", since).associate { doc ->
            val (job, _) = jobFromDoc(doc)
            job.id to job
        }
        val pulledEntries = queryServerSeqGt(sessionTeamId, "entries", since).associate { doc ->
            val (entry, _) = entryFromDoc(doc)
            entry.id to entry
        }
        val pulledDaysOff = queryServerSeqGt(sessionTeamId, "daysOff", since).associate { doc ->
            val dayOff = dayOffFromDoc(doc)
            dayOff.id to dayOff
        }
        val mergedJobs = LinkedHashMap<String, TeamJobDto>().apply {
            putAll(pulledJobs)
            putAll(finalJobs)
        }
        val mergedEntries = LinkedHashMap<String, TeamEntryDto>().apply {
            putAll(pulledEntries)
            putAll(finalEntries)
        }
        val memberDocs = listMemberDocs(sessionTeamId)
        // The owner clears the invite code from member documents written by older app versions.
        scrubLegacyInviteCodes(sessionTeamId, userId, own = null, owner = true, docs = memberDocs)
        return SyncResponse(
            seq = writer.seq,
            jobs = mergedJobs.values.toList(),
            entries = mergedEntries.values.toList(),
            members = memberDocs.map(::memberFromDoc),
            payments = listPayments(sessionTeamId),
            daysOff = pulledDaysOff.values.toList(),
        )
    }

    /**
     * Worker sync: push entries and own job status changes (Start / Finish), then pull the
     * complete list of jobs assigned to this worker and the entries changed since [since].
     */
    private fun syncWorker(
        sessionTeamId: String,
        userId: String,
        myName: String,
        since: Long,
        jobs: List<TeamJobDto>,
        entries: List<TeamEntryDto>,
        payments: List<TeamPaymentDto>,
        daysOff: List<TeamDayOffDto>,
    ): SyncResponse {
        val team = getDoc("teams/$sessionTeamId", allowMissing = true)
            ?: throw TeamException(TeamError.UNAUTHORIZED)
        val writer = SequencedWriter(sessionTeamId, team)
        val finalEntries = linkedMapOf<String, TeamEntryDto>()

        // Start / Finish: only the status may change on a job assigned to this worker.
        for (input in jobs) {
            validateJob(input)
            val path = "teams/$sessionTeamId/jobs/${input.id}"
            // The owner may have taken the job away, cancelled it or finished it while this phone
            // was offline. Then the server copy wins: one outdated change must not stop the
            // sync of everything else. The job list pulled below corrects this phone.
            val existing = getDocAllowForbidden(path) ?: continue
            val old = jobFromDoc(existing).first
            if (userId !in old.assignedUids) continue
            if (input.updatedAt <= old.updatedAt) continue
            if (!allowedWorkerStatusChange(old.status, input.status)) continue
            val seq = writer.nextSeq()
            writer.add(
                writeUpdate(
                    path,
                    fields("status" to input.status, "updatedAt" to input.updatedAt, "serverSeq" to seq),
                    listOf("status", "updatedAt", "serverSeq"),
                    updateTime = existing.updateTime,
                ),
            )
        }

        // Work entries use the same rules as the owner path.
        for (input in entries) {
            validateEntry(input)
            val path = "teams/$sessionTeamId/entries/${input.id}"
            val existing = getDoc(path, allowMissing = true)
            if (existing != null && existing.str("memberId") != userId) {
                throw TeamException(TeamError.FORBIDDEN)
            }
            if (existing != null && existing.str("jobId") != input.jobId) {
                throw TeamException(TeamError.INVALID_INPUT)
            }
            // Not readable when the owner took the job away; the work done before still counts.
            val jobDoc = getDocAllowForbidden("teams/$sessionTeamId/jobs/${input.jobId}")
            val jobDeleted = jobDoc?.bool("deleted") ?: false
            val existingEntry = existing?.let { entryFromDoc(it).first }
            if (existingEntry != null && existingEntry.updatedAt >= input.updatedAt) {
                finalEntries[input.id] = existingEntry
                continue
            }
            val seq = writer.nextSeq()
            val deleted = input.deleted || (existing == null && jobDeleted)
            val stored = input.copy(
                memberId = existing?.str("memberId")?.ifBlank { null } ?: userId,
                memberName = existing?.str("memberName")?.ifBlank { null } ?: myName,
                note = input.note.trim(),
                deleted = deleted,
            )
            val fields = entryFields(stored, seq)
            val keys = fields.keys().asSequence().toList()
            writer.add(
                if (existing == null) {
                    writeUpdate(path, fields, keys, mustNotExist = true)
                } else {
                    writeUpdate(path, fields, keys, updateTime = existing.updateTime)
                },
            )
            finalEntries[input.id] = stored
        }

        // Days off: a worker marks own days when they cannot work; the owner reads all of them.
        for (input in daysOff) {
            validateDayOff(input)
            val path = "teams/$sessionTeamId/daysOff/${input.id}"
            val existing = getDoc(path, allowMissing = true)
            if (existing != null && existing.str("memberId") != userId) throw TeamException(TeamError.FORBIDDEN)
            val existingDayOff = existing?.let { dayOffFromDoc(it) }
            if (existingDayOff != null && existingDayOff.updatedAt >= input.updatedAt) continue
            val seq = writer.nextSeq()
            val stored = input.copy(
                memberId = existing?.str("memberId")?.ifBlank { null } ?: userId,
                memberName = existing?.str("memberName")?.ifBlank { null } ?: myName,
                deleted = input.deleted,
            )
            val fields = dayOffFields(stored, seq)
            val keys = fields.keys().asSequence().toList()
            writer.add(
                if (existing == null) {
                    writeUpdate(path, fields, keys, mustNotExist = true)
                } else {
                    writeUpdate(path, fields, keys, updateTime = existing.updateTime)
                },
            )
        }

        writer.flush()

        // Collected payments are write-once: the document id is the local UUID, so a retry
        // rewrites nothing, and an existing document is never changed here.
        // Corrections go last, because the rules look up the stored original payment.
        for (input in payments.sortedBy { it.kind == TeamPaymentKind.CORRECTION }) {
            validatePayment(input)
            val path = "teams/$sessionTeamId/payments/${input.id}"
            val existing = getDoc(path, allowMissing = true)
            if (existing != null) {
                if (existing.str("workerUid") != userId) throw TeamException(TeamError.FORBIDDEN)
                continue
            }
            // The money was collected, also when the owner took the job away or changed it
            // afterwards. Keep the currency that the worker recorded.
            val stored = input.copy(
                workerUid = userId,
                workerName = myName,
                note = input.note.trim(),
                cashHandedOverAt = 0,
                ownerConfirmed = false,
            )
            val fields = paymentFields(stored)
            commit(listOf(writeUpdate(path, fields, fields.keys().asSequence().toList(), mustNotExist = true)))
        }

        // Assigned jobs: a full list, so an unassigned job disappears from this phone.
        val assigned = queryAssignedJobs(sessionTeamId, userId)
        val pulledEntries = queryServerSeqGt(sessionTeamId, "entries", since).associate { doc ->
            val (entry, _) = entryFromDoc(doc)
            entry.id to entry
        }
        val mergedEntries = LinkedHashMap<String, TeamEntryDto>().apply {
            putAll(pulledEntries)
            putAll(finalEntries)
        }
        return SyncResponse(
            seq = writer.seq,
            jobs = assigned,
            entries = mergedEntries.values.toList(),
            members = listMembers(sessionTeamId),
            jobsFullReplace = true,
            payments = queryPaymentsForWorker(sessionTeamId, userId),
            daysOff = queryDaysOffForWorker(sessionTeamId, userId),
            daysOffFullReplace = true,
        )
    }

    private fun allowedWorkerStatusChange(from: String, to: String): Boolean =
        (from == TeamJobStatus.PLANNED && (to == TeamJobStatus.STARTED || to == TeamJobStatus.DONE)) ||
            (from == TeamJobStatus.STARTED && to == TeamJobStatus.DONE)

    // ------------------------------------------------------------------
    // Validation
    // ------------------------------------------------------------------

    private fun validateJob(job: TeamJobDto) {
        val title = job.title.trim()
        if (job.id.isBlank() || job.id.length > 100) throw TeamException(TeamError.INVALID_INPUT)
        if (title.isEmpty() || title.length > 200) throw TeamException(TeamError.INVALID_INPUT)
        if (!job.deleted && title.isEmpty()) throw TeamException(TeamError.INVALID_INPUT)
        if (job.description.length > 4000 || job.address.length > 500) throw TeamException(TeamError.INVALID_INPUT)
        if (job.workDate < 0 || job.workDate > 3_000_000) throw TeamException(TeamError.INVALID_INPUT)
        if (job.currency !in CURRENCIES) throw TeamException(TeamError.INVALID_INPUT)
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
        if (job.amountToCollectMinor < 0 || job.amountToCollectMinor > MAX_AMOUNT_MINOR) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        if (job.status !in TeamJobStatus.ALL) throw TeamException(TeamError.INVALID_INPUT)
    }

    private fun validatePayment(payment: TeamPaymentDto) {
        if (payment.id.isBlank() || payment.id.length > 100) throw TeamException(TeamError.INVALID_INPUT)
        if (payment.jobId.isBlank() || payment.jobId.length > 100) throw TeamException(TeamError.INVALID_INPUT)
        if (payment.currency !in CURRENCIES) throw TeamException(TeamError.INVALID_INPUT)
        if (payment.method !in TeamPaymentMethod.ALL) throw TeamException(TeamError.INVALID_INPUT)
        if (payment.paidAt <= 0) throw TeamException(TeamError.INVALID_INPUT)
        if (payment.note.length > 500) throw TeamException(TeamError.INVALID_INPUT)
        if (payment.amountMinor == 0L || payment.amountMinor > MAX_AMOUNT_MINOR || payment.amountMinor < -MAX_AMOUNT_MINOR) {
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
        if (entry.expenseMinor < 0 || entry.expenseMinor > MAX_AMOUNT_MINOR) throw TeamException(TeamError.INVALID_INPUT)
        if (entry.note.length > 2000) throw TeamException(TeamError.INVALID_INPUT)
        if (!entry.deleted && entry.minutes == 0 && entry.expenseMinor == 0L) {
            throw TeamException(TeamError.INVALID_INPUT)
        }
        if (entry.updatedAt < 0) throw TeamException(TeamError.INVALID_INPUT)
    }

    // ------------------------------------------------------------------
    // Firestore REST helpers
    // ------------------------------------------------------------------

    private fun getDoc(
        path: String,
        allowMissing: Boolean = false,
    ): FirestoreDoc? {
        val json = firestore("GET", "/$path", allowMissing = allowMissing) ?: return null
        return FirestoreDoc(json)
    }

    /** Null when the document is missing or the rules do not let this user read it. */
    private fun getDocAllowForbidden(path: String): FirestoreDoc? {
        return try {
            FirestoreDoc(http("GET", "$documents/$path", null, authorise()))
        } catch (error: HttpError) {
            if (error.status == 404 || error.status == 403) null else throw mapFirestoreError(error)
        }
    }

    private fun commit(writes: List<JSONObject>): JSONObject? {
        if (writes.isEmpty()) return null
        val body = JSONObject().put("writes", JSONArray(writes))
        return firestore("POST", ":commit", body)
    }

    private fun listMemberDocs(sessionTeamId: String): List<FirestoreDoc> {
        val out = mutableListOf<FirestoreDoc>()
        var pageToken: String? = null
        var guard = 0
        while (guard++ < 20) {
            val suffix = buildString {
                append("/teams/").append(sessionTeamId).append("/members?pageSize=100")
                if (pageToken != null) append("&pageToken=").append(URLEncoder.encode(pageToken, "UTF-8"))
            }
            val page = firestore("GET", suffix) ?: break
            val docs = page.optJSONArray("documents") ?: JSONArray()
            for (index in 0 until docs.length()) {
                out += FirestoreDoc(docs.getJSONObject(index))
            }
            pageToken = page.optString("nextPageToken").takeIf { it.isNotBlank() }
            if (pageToken == null) break
        }
        return out
    }

    private fun memberFromDoc(doc: FirestoreDoc): TeamMemberDto = TeamMemberDto(
        id = doc.id,
        name = doc.str("name"),
        role = doc.str("role"),
        joinedAt = doc.long("joinedAt"),
        status = doc.str("status").ifBlank { TeamMemberStatus.ACTIVE },
    )

    private fun listMembers(sessionTeamId: String): List<TeamMemberDto> =
        listMemberDocs(sessionTeamId).map(::memberFromDoc)

    /**
     * Clears the invite code from the own member document and, for the owner, from every member
     * document (older app versions kept the code there, where the members list can read it).
     * Best effort: a failure leaves the documents unchanged and the next refresh tries again.
     */
    private fun scrubLegacyInviteCodes(
        sessionTeamId: String,
        userId: String,
        own: FirestoreDoc?,
        owner: Boolean,
        docs: List<FirestoreDoc>,
    ) {
        val writes = mutableListOf<JSONObject>()
        if (own != null && own.has("inviteCode")) {
            writes += writeClearInviteCode("teams/$sessionTeamId/members/$userId", own.updateTime)
        }
        if (owner) {
            for (doc in docs) {
                if (doc.id != userId && doc.has("inviteCode")) {
                    writes += writeClearInviteCode("teams/$sessionTeamId/members/${doc.id}", doc.updateTime)
                }
            }
        }
        if (writes.isEmpty()) return
        runCatching { commit(writes) }
    }

    /** Clears the invite code from the own member document after a join request. */
    private fun clearOwnInviteCode(sessionTeamId: String, userId: String) {
        runCatching {
            val own = getDoc("teams/$sessionTeamId/members/$userId", allowMissing = true) ?: return
            if (!own.has("inviteCode")) return
            commit(listOf(writeClearInviteCode("teams/$sessionTeamId/members/$userId", own.updateTime)))
        }
    }

    /** Jobs assigned to this worker. The query matches the rules (array-contains uid). */
    private fun queryAssignedJobs(sessionTeamId: String, uid: String): List<TeamJobDto> {
        val out = mutableListOf<TeamJobDto>()
        var offset = 0
        val pageSize = 300
        var guard = 0
        while (guard++ < 30) {
            val structured = JSONObject()
                .put("from", JSONArray().put(JSONObject().put("collectionId", "jobs")))
                .put(
                    "where",
                    JSONObject().put(
                        "fieldFilter",
                        JSONObject()
                            .put("field", JSONObject().put("fieldPath", "assignedUids"))
                            .put("op", "ARRAY_CONTAINS")
                            .put("value", JSONObject().put("stringValue", uid)),
                    ),
                )
                .put("limit", pageSize)
                .put("offset", offset)
            val body = JSONObject().put("structuredQuery", structured)
            val response = firestoreRawArray("POST", "/teams/$sessionTeamId:runQuery", body)
            var count = 0
            for (index in 0 until response.length()) {
                val item = response.optJSONObject(index) ?: continue
                val doc = item.optJSONObject("document") ?: continue
                val parsed = FirestoreDoc(doc)
                out += jobFromDoc(parsed).first
                count += 1
            }
            if (count < pageSize) break
            offset += pageSize
        }
        return out
    }

    /** Owner: every payment in the team. */
    private fun listPayments(sessionTeamId: String): List<TeamPaymentDto> {
        val out = mutableListOf<TeamPaymentDto>()
        var pageToken: String? = null
        var guard = 0
        while (guard++ < 20) {
            val suffix = buildString {
                append("/teams/").append(sessionTeamId).append("/payments?pageSize=300")
                if (pageToken != null) append("&pageToken=").append(URLEncoder.encode(pageToken, "UTF-8"))
            }
            val page = firestore("GET", suffix) ?: break
            val docs = page.optJSONArray("documents") ?: JSONArray()
            for (index in 0 until docs.length()) {
                out += paymentFromDoc(FirestoreDoc(docs.getJSONObject(index)))
            }
            pageToken = page.optString("nextPageToken").takeIf { it.isNotBlank() }
            if (pageToken == null) break
        }
        return out
    }

    /** Worker: own payments only (matches the rules filter on workerUid). */
    private fun queryPaymentsForWorker(sessionTeamId: String, uid: String): List<TeamPaymentDto> {
        val out = mutableListOf<TeamPaymentDto>()
        var offset = 0
        val pageSize = 300
        var guard = 0
        while (guard++ < 30) {
            val structured = JSONObject()
                .put("from", JSONArray().put(JSONObject().put("collectionId", "payments")))
                .put(
                    "where",
                    JSONObject().put(
                        "fieldFilter",
                        JSONObject()
                            .put("field", JSONObject().put("fieldPath", "workerUid"))
                            .put("op", "EQUAL")
                            .put("value", JSONObject().put("stringValue", uid)),
                    ),
                )
                .put("limit", pageSize)
                .put("offset", offset)
            val body = JSONObject().put("structuredQuery", structured)
            val response = firestoreRawArray("POST", "/teams/$sessionTeamId:runQuery", body)
            for (index in 0 until response.length()) {
                val item = response.optJSONObject(index) ?: continue
                val doc = item.optJSONObject("document") ?: continue
                out += paymentFromDoc(FirestoreDoc(doc))
            }
            if (response.length() < pageSize) break
            offset += pageSize
        }
        return out
    }

    /** Worker: own days off (matches the rules filter on memberId), including removed days. */
    private fun queryDaysOffForWorker(sessionTeamId: String, uid: String): List<TeamDayOffDto> {
        val out = mutableListOf<TeamDayOffDto>()
        var offset = 0
        val pageSize = 300
        var guard = 0
        while (guard++ < 30) {
            val structured = JSONObject()
                .put("from", JSONArray().put(JSONObject().put("collectionId", "daysOff")))
                .put(
                    "where",
                    JSONObject().put(
                        "fieldFilter",
                        JSONObject()
                            .put("field", JSONObject().put("fieldPath", "memberId"))
                            .put("op", "EQUAL")
                            .put("value", JSONObject().put("stringValue", uid)),
                    ),
                )
                .put("limit", pageSize)
                .put("offset", offset)
            val body = JSONObject().put("structuredQuery", structured)
            val response = firestoreRawArray("POST", "/teams/$sessionTeamId:runQuery", body)
            var count = 0
            for (index in 0 until response.length()) {
                val item = response.optJSONObject(index) ?: continue
                val doc = item.optJSONObject("document") ?: continue
                out += dayOffFromDoc(FirestoreDoc(doc))
                count += 1
            }
            if (count < pageSize) break
            offset += pageSize
        }
        return out
    }

    private fun queryServerSeqGt(sessionTeamId: String, collection: String, since: Long): List<FirestoreDoc> {
        val out = mutableListOf<FirestoreDoc>()
        var offset = 0
        val pageSize = 300
        var guard = 0
        while (guard++ < 30) {
            val structured = JSONObject()
                .put("from", JSONArray().put(JSONObject().put("collectionId", collection)))
                .put(
                    "where",
                    JSONObject().put(
                        "fieldFilter",
                        JSONObject()
                            .put("field", JSONObject().put("fieldPath", "serverSeq"))
                            .put("op", "GREATER_THAN")
                            .put("value", JSONObject().put("integerValue", since.toString())),
                    ),
                )
                .put(
                    "orderBy",
                    JSONArray().put(
                        JSONObject()
                            .put("field", JSONObject().put("fieldPath", "serverSeq"))
                            .put("direction", "ASCENDING"),
                    ),
                )
                .put("limit", pageSize)
                .put("offset", offset)
            val body = JSONObject().put("structuredQuery", structured)
            val response = firestoreRawArray("POST", "/teams/$sessionTeamId:runQuery", body)
            for (index in 0 until response.length()) {
                val item = response.optJSONObject(index) ?: continue
                val doc = item.optJSONObject("document") ?: continue
                out += FirestoreDoc(doc)
            }
            if (response.length() < pageSize) break
            offset += pageSize
        }
        return out
    }

    private fun firestore(
        method: String,
        suffix: String,
        body: JSONObject? = null,
        allowMissing: Boolean = false,
    ): JSONObject? {
        var refreshed = false
        while (true) {
            val token = authorise()
            try {
                return http(method, documents + suffix, body, token)
            } catch (error: HttpError) {
                if (error.status == 401 && !refreshed) {
                    refreshed = true
                    idToken = null
                    continue
                }
                if (allowMissing && error.status == 404) return null
                throw mapFirestoreError(error)
            }
        }
    }

    private fun firestoreRawArray(method: String, suffix: String, body: JSONObject?): JSONArray {
        var refreshed = false
        while (true) {
            val token = authorise()
            try {
                return httpArray(method, documents + suffix, body, token)
            } catch (error: HttpError) {
                if (error.status == 401 && !refreshed) {
                    refreshed = true
                    idToken = null
                    continue
                }
                throw mapFirestoreError(error)
            }
        }
    }

    private fun mapFirestoreError(error: HttpError): Exception {
        val statusString = error.value("status")
        val message = error.value("message")
        if (error.status == 409 ||
            statusString == "ABORTED" ||
            (error.status == 400 && (statusString == "FAILED_PRECONDITION" || message.contains("precondition", true)))
        ) {
            return RetryConflict()
        }
        return when {
            // UNAUTHORIZED makes the app remove its copy of the team, so report it only when the
            // server confirms that this user is not a member. Closed rules, an outage or a
            // refused token must never delete data on the phone.
            error.status == 401 -> TeamException(TeamError.SERVER, error)
            error.status == 403 ->
                TeamException(if (membershipRemoved()) TeamError.UNAUTHORIZED else TeamError.FORBIDDEN, error)
            error.status == 404 -> TeamException(TeamError.NOT_FOUND, error)
            error.status == 400 -> TeamException(TeamError.INVALID_INPUT, error)
            else -> TeamException(TeamError.SERVER, error)
        }
    }

    /** True only when the server says that this user has no member document in the team. */
    private fun membershipRemoved(): Boolean {
        val sessionTeamId = teamId ?: return false
        val userId = uid ?: return false
        return try {
            http("GET", "$documents/teams/$sessionTeamId/members/$userId", null, authorise())
            false
        } catch (error: HttpError) {
            error.status == 404
        } catch (_: TeamException) {
            false
        }
    }

    // ------------------------------------------------------------------
    // HTTP and JSON
    // ------------------------------------------------------------------

    private fun authorise(): String {
        val now = System.currentTimeMillis()
        if (idToken != null && now < idTokenExpiresAt) return idToken!!
        val token = refreshToken
        if (token == null) {
            val body = JSONObject().put("returnSecureToken", true)
            val response = try {
                http("POST", "${endpoints.identity}/v1/accounts:signUp?key=$apiKey", body, null)
            } catch (error: HttpError) {
                // A new account cannot be "removed": wrong key, sign-in switched off or too many tries.
                throw TeamException(TeamError.SERVER, error)
            }
            idToken = response.optString("idToken").takeIf { it.isNotBlank() }
            val newRefresh = response.optString("refreshToken")
            if (newRefresh.isNotBlank()) refreshToken = newRefresh
            uid = response.optString("localId").ifBlank { uid ?: "" }
            val expires = response.optLong("expiresIn", 3600L)
            idTokenExpiresAt = now + (expires - 60L).coerceAtLeast(30L) * 1000L
        } else {
            val body = JSONObject().put("grant_type", "refresh_token").put("refresh_token", token)
            val response = try {
                http("POST", "${endpoints.token}/v1/token?key=$apiKey", body, null)
            } catch (error: HttpError) {
                // Only these answers mean that the account itself is gone. A rejected API key also
                // answers 400 or 403, and it must not remove the team from the phone.
                val message = error.value("message")
                val accountGone = ACCOUNT_GONE.any { message.contains(it, true) }
                throw TeamException(if (accountGone) TeamError.UNAUTHORIZED else TeamError.SERVER, error)
            }
            idToken = response.optString("id_token").ifBlank { response.optString("idToken") }
                .takeIf { it.isNotBlank() }
            val newRefresh = response.optString("refresh_token").ifBlank { response.optString("refreshToken") }
            if (newRefresh.isNotBlank()) refreshToken = newRefresh
            uid = response.optString("user_id").ifBlank { response.optString("localId") }.ifBlank { uid ?: "" }
            val expires = response.optString("expires_in").ifBlank { response.optString("expiresIn") }
                .toLongOrNull() ?: 3600L
            idTokenExpiresAt = now + (expires - 60L).coerceAtLeast(30L) * 1000L
        }
        return idToken ?: throw TeamException(TeamError.UNAUTHORIZED)
    }

    private fun http(method: String, url: String, body: JSONObject?, token: String?): JSONObject {
        val text = requestText(method, url, body, token)
        if (text.isBlank()) return JSONObject()
        return runCatching { JSONObject(text) }.getOrElse { throw TeamException(TeamError.SERVER) }
    }

    private fun httpArray(method: String, url: String, body: JSONObject?, token: String?): JSONArray {
        val text = requestText(method, url, body, token)
        return runCatching { JSONArray(text) }.getOrElse { throw TeamException(TeamError.SERVER) }
    }

    private fun requestText(method: String, url: String, body: JSONObject?, token: String?): String {
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (error: Exception) {
            throw TeamException(TeamError.NETWORK, error)
        }
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 25_000
            connection.useCaches = false
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            if (token != null) {
                connection.setRequestProperty("Authorization", "Bearer $token")
            } else {
                clientHeaders.forEach { (name, value) -> connection.setRequestProperty(name, value) }
            }
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { output -> output.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (status !in 200..299) throw HttpError(status, text)
            return text
        } catch (error: HttpError) {
            throw error
        } catch (error: TeamException) {
            throw error
        } catch (error: IOException) {
            throw TeamException(TeamError.NETWORK, error)
        } catch (error: Exception) {
            throw TeamException(TeamError.NETWORK, error)
        } finally {
            connection.disconnect()
        }
    }

    private fun requireUid(): String {
        authorise()
        return uid?.takeIf { it.isNotBlank() } ?: throw TeamException(TeamError.UNAUTHORIZED)
    }

    private fun requireTeamId(): String = teamId?.takeIf { it.isNotBlank() }
        ?: throw TeamException(TeamError.UNAUTHORIZED)

    private fun newInviteCode(): String {
        val random = java.security.SecureRandom()
        val chars = CharArray(8) { INVITE_ALPHABET[random.nextInt(INVITE_ALPHABET.length)] }
        return String(chars)
    }

    // ------------------------------------------------------------------
    // Field helpers
    // ------------------------------------------------------------------

    private fun jobFields(job: TeamJobDto, serverSeq: Long): JSONObject = fields(
        "id" to job.id,
        "title" to job.title.trim(),
        "description" to job.description.trim(),
        "address" to job.address.trim(),
        "workDate" to job.workDate,
        "currency" to job.currency,
        "createdBy" to job.createdBy,
        "createdByName" to job.createdByName,
        "updatedAt" to job.updatedAt,
        "deleted" to job.deleted,
        "assignedUids" to job.assignedUids,
        "startMinute" to job.startMinute,
        "endMinute" to job.endMinute,
        "contactName" to job.contactName.trim(),
        "contactPhone" to job.contactPhone.trim(),
        "amountToCollectMinor" to job.amountToCollectMinor,
        "status" to job.status,
        "serverSeq" to serverSeq,
    )

    private fun entryFields(entry: TeamEntryDto, serverSeq: Long): JSONObject = fields(
        "id" to entry.id,
        "jobId" to entry.jobId,
        "memberId" to entry.memberId,
        "memberName" to entry.memberName,
        "workDate" to entry.workDate,
        "minutes" to entry.minutes,
        "expenseMinor" to entry.expenseMinor,
        "note" to entry.note.trim(),
        "updatedAt" to entry.updatedAt,
        "deleted" to entry.deleted,
        "serverSeq" to serverSeq,
    )

    private fun jobFromDoc(doc: FirestoreDoc): Pair<TeamJobDto, Long> = TeamJobDto(
        id = doc.str("id").ifBlank { doc.id },
        title = doc.str("title"),
        description = doc.str("description"),
        address = doc.str("address"),
        workDate = doc.long("workDate"),
        currency = doc.str("currency").ifBlank { "GBP" },
        createdBy = doc.str("createdBy"),
        createdByName = doc.str("createdByName"),
        updatedAt = doc.long("updatedAt"),
        deleted = doc.bool("deleted"),
        assignedUids = doc.strList("assignedUids"),
        startMinute = doc.intOr("startMinute", -1),
        endMinute = doc.intOr("endMinute", -1),
        contactName = doc.str("contactName"),
        contactPhone = doc.str("contactPhone"),
        amountToCollectMinor = doc.long("amountToCollectMinor"),
        status = doc.str("status").ifBlank { TeamJobStatus.PLANNED },
    ) to doc.long("serverSeq")

    private fun dayOffFields(dayOff: TeamDayOffDto, serverSeq: Long): JSONObject = fields(
        "id" to dayOff.id,
        "memberId" to dayOff.memberId,
        "memberName" to dayOff.memberName.trim(),
        "workDate" to dayOff.workDate,
        "updatedAt" to dayOff.updatedAt,
        "deleted" to dayOff.deleted,
        "serverSeq" to serverSeq,
    )

    private fun dayOffFromDoc(doc: FirestoreDoc): TeamDayOffDto = TeamDayOffDto(
        id = doc.str("id").ifBlank { doc.id },
        memberId = doc.str("memberId"),
        memberName = doc.str("memberName"),
        workDate = doc.long("workDate"),
        updatedAt = doc.long("updatedAt"),
        deleted = doc.bool("deleted"),
    )

    private fun paymentFields(payment: TeamPaymentDto): JSONObject = fields(
        "id" to payment.id,
        "jobId" to payment.jobId,
        "workerUid" to payment.workerUid,
        "workerName" to payment.workerName,
        "amountMinor" to payment.amountMinor,
        "currency" to payment.currency,
        "method" to payment.method,
        "paidAt" to payment.paidAt,
        "note" to payment.note.trim(),
        "kind" to payment.kind,
        "correctsId" to payment.correctsId,
        "cashHandedOverAt" to payment.cashHandedOverAt,
        "ownerConfirmed" to payment.ownerConfirmed,
    )

    private fun paymentFromDoc(doc: FirestoreDoc): TeamPaymentDto = TeamPaymentDto(
        id = doc.str("id").ifBlank { doc.id },
        jobId = doc.str("jobId"),
        workerUid = doc.str("workerUid"),
        workerName = doc.str("workerName"),
        amountMinor = doc.long("amountMinor"),
        currency = doc.str("currency").ifBlank { "GBP" },
        method = doc.str("method").ifBlank { TeamPaymentMethod.CASH },
        paidAt = doc.long("paidAt"),
        note = doc.str("note"),
        kind = doc.str("kind").ifBlank { TeamPaymentKind.PAYMENT },
        correctsId = doc.str("correctsId"),
        cashHandedOverAt = doc.long("cashHandedOverAt"),
        ownerConfirmed = doc.bool("ownerConfirmed"),
    )

    private fun entryFromDoc(doc: FirestoreDoc): Pair<TeamEntryDto, Long> = TeamEntryDto(
        id = doc.str("id").ifBlank { doc.id },
        jobId = doc.str("jobId"),
        memberId = doc.str("memberId"),
        memberName = doc.str("memberName"),
        workDate = doc.long("workDate"),
        minutes = doc.long("minutes").toInt(),
        expenseMinor = doc.long("expenseMinor"),
        note = doc.str("note"),
        updatedAt = doc.long("updatedAt"),
        deleted = doc.bool("deleted"),
    ) to doc.long("serverSeq")

    private fun fields(vararg pairs: Pair<String, Any?>): JSONObject {
        val out = JSONObject()
        for ((key, value) in pairs) {
            out.put(
                key,
                when (value) {
                    null -> JSONObject.NULL
                    is String -> JSONObject().put("stringValue", value)
                    is Boolean -> JSONObject().put("booleanValue", value)
                    is Int -> JSONObject().put("integerValue", value.toString())
                    is Long -> JSONObject().put("integerValue", value.toString())
                    is List<*> -> JSONObject().put(
                        "arrayValue",
                        JSONObject().put(
                            "values",
                            JSONArray().also { array -> value.forEach { item -> array.put(JSONObject().put("stringValue", item.toString())) } },
                        ),
                    )
                    else -> JSONObject().put("stringValue", value.toString())
                },
            )
        }
        return out
    }

    private fun writeUpdate(
        path: String,
        fields: JSONObject,
        fieldPaths: List<String>,
        updateTime: String? = null,
        mustNotExist: Boolean = false,
    ): JSONObject {
        val write = JSONObject()
            .put("update", JSONObject().put("name", "$documentPrefix/$path").put("fields", fields))
            .put("updateMask", JSONObject().put("fieldPaths", JSONArray(fieldPaths)))
        val condition = JSONObject()
        if (mustNotExist) condition.put("exists", false)
        else if (updateTime != null) condition.put("updateTime", updateTime)
        if (condition.length() > 0) write.put("currentDocument", condition)
        return write
    }

    private fun writeDelete(path: String, updateTime: String? = null): JSONObject {
        val write = JSONObject().put("delete", "$documentPrefix/$path")
        if (updateTime != null) write.put("currentDocument", JSONObject().put("updateTime", updateTime))
        return write
    }

    /** Removes the invite code field from a member document (the rules allow only this field). */
    private fun writeClearInviteCode(path: String, updateTime: String): JSONObject =
        writeUpdate(path, fields(), listOf("inviteCode"), updateTime = updateTime)

    /** Deletes a document only when it does not exist (the rules check before a team wipe). */
    private fun writeDeleteMissing(path: String): JSONObject =
        JSONObject()
            .put("delete", "$documentPrefix/$path")
            .put("currentDocument", JSONObject().put("exists", false))

    private fun writeIncrement(path: String, field: String, amount: Long): JSONObject {
        return JSONObject().put(
            "transform",
            JSONObject()
                .put("document", "$documentPrefix/$path")
                .put(
                    "fieldTransforms",
                    JSONArray().put(
                        JSONObject()
                            .put("fieldPath", field)
                            .put("increment", JSONObject().put("integerValue", amount.toString())),
                    ),
                ),
        )
    }

    private class FirestoreDoc(val json: JSONObject) {
        val id: String get() = json.getString("name").substringAfterLast('/')
        val updateTime: String get() = json.optString("updateTime")
        val fields: JSONObject get() = json.optJSONObject("fields") ?: JSONObject()

        fun has(key: String): Boolean = fields.has(key)

        fun str(key: String): String = fields.optJSONObject(key)?.optString("stringValue") ?: ""

        fun long(key: String): Long =
            fields.optJSONObject(key)?.optString("integerValue")?.toLongOrNull() ?: 0L

        fun bool(key: String): Boolean = fields.optJSONObject(key)?.optBoolean("booleanValue") ?: false

        fun intOr(key: String, fallback: Int): Int =
            fields.optJSONObject(key)?.optString("integerValue")?.toIntOrNull() ?: fallback

        fun strList(key: String): List<String> {
            val values = fields.optJSONObject(key)?.optJSONObject("arrayValue")?.optJSONArray("values") ?: return emptyList()
            val out = mutableListOf<String>()
            for (index in 0 until values.length()) {
                val item = values.optJSONObject(index) ?: continue
                val text = item.optString("stringValue")
                if (text.isNotBlank()) out += text
            }
            return out
        }
    }

    /** A job read from Firestore, or the state written by this sync when the job is new. */
    private class JobState(val doc: FirestoreDoc?, val pair: Pair<TeamJobDto, Long>?)

    private class HttpError(val status: Int, private val body: String) : Exception("HTTP $status") {
        val parsed: JSONObject by lazy { runCatching { JSONObject(body) }.getOrNull() ?: JSONObject() }
        fun value(key: String): String {
            val error = parsed.optJSONObject("error")
            if (error != null) return error.optString(key)
            return parsed.optString(key)
        }
    }

    private class RetryConflict : Exception()

    companion object {
        const val DEFAULT_PROJECT_ID = "kostas-coding-ai"
        const val MAX_TEAM_MEMBERS = 50L
        const val MAX_AMOUNT_MINOR = 100_000_000_000L
        private const val MAX_CONFLICT_RETRIES = 5
        private const val RECORDS_PER_COMMIT = 3
        private const val DELETE_PAGE_SIZE = 100
        private const val DELETE_BATCH_SIZE = 50
        /** Job id for the rules check before a team wipe. Real job ids are UUIDs. */
        private const val RULES_CHECK_JOB_ID = "owner-delete-rules-check"
        private const val MAX_DELETE_LOOPS = 500
        private val ACCOUNT_GONE = listOf("TOKEN_EXPIRED", "USER_DISABLED", "USER_NOT_FOUND", "INVALID_REFRESH_TOKEN")
        private const val INVITE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val CURRENCIES = setOf("GBP", "EUR", "NOK")
    }
}
