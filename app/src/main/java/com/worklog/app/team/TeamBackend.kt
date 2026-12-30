package com.worklog.app.team

/**
 * Team sync backend used by [TeamRepository]. The app uses [FirebaseTeamApi] (Firestore);
 * tests replace it through [TeamBackends.override].
 */
interface TeamBackend {
    /** Latest Firebase refresh token after the last call, or null when none is available yet. */
    val refreshToken: String?

    fun createTeam(name: String, ownerName: String): AuthResponse
    fun joinTeam(inviteCode: String, name: String): AuthResponse
    fun getTeam(): TeamInfoResponse
    fun rotateInvite(): String
    fun removeMember(memberId: String)

    /** Owner only: accepts a pending join request. */
    fun acceptMember(memberId: String)

    /** Owner only: declines a pending join request. An already removed request is ignored. */
    fun declineMember(memberId: String)
    fun leaveTeam()

    /**
     * Owner only: deletes the team and all team data from the server: members, jobs (also
     * removed jobs with client contact details), entries, payments, days off, the invite code
     * and the owner's account pointer. An already deleted team is ignored.
     */
    fun deleteTeam()

    /**
     * Deletes this account: an owner's team and all team data, or a member's own membership and
     * join request, plus the account pointer and the Firebase sign-in. A linked email account
     * must send its password, which is checked first; a wrong password throws
     * [TeamError.BAD_CREDENTIALS] and changes nothing. An anonymous account passes null. A
     * removed membership or a deleted team still deletes the account.
     */
    fun deleteAccount(password: String?)
    fun sync(
        since: Long,
        jobs: List<TeamJobDto>,
        entries: List<TeamEntryDto>,
        payments: List<TeamPaymentDto> = emptyList(),
        daysOff: List<TeamDayOffDto> = emptyList(),
    ): SyncResponse

    /** Links an email and password to the current account (same user id). Returns the email. */
    fun linkEmail(email: String, password: String): String

    /** Sends the Firebase "reset your password" email. Does not tell whether the account exists. */
    fun sendPasswordReset(email: String)

    /** Signs in with email and password and returns the team session of that account. */
    fun signInWithEmail(email: String, password: String): AuthResponse

    /** Owner only: marks a recorded payment as cash handed over and confirmed. */
    fun markPaymentHandedOver(paymentId: String, handedAt: Long)
}

object TeamBackends {
    /** Test hook: when set, every backend call uses the returned implementation. */
    @Volatile
    var override: ((TeamSession?) -> TeamBackend)? = null

    /** X-Android-Package and X-Android-Cert, so the API key can be restricted to this app. */
    @Volatile
    var clientHeaders: Map<String, String> = emptyMap()

    fun create(projectId: String, apiKey: String, session: TeamSession?): TeamBackend =
        override?.invoke(session) ?: FirebaseTeamApi(projectId, apiKey, session, clientHeaders = clientHeaders)
}
