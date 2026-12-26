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
    fun leaveTeam()
    fun sync(since: Long, jobs: List<TeamJobDto>, entries: List<TeamEntryDto>): SyncResponse
}

object TeamBackends {
    /** Test hook: when set, every backend call uses the returned implementation. */
    @Volatile
    var override: ((TeamSession?) -> TeamBackend)? = null

    fun create(projectId: String, apiKey: String, session: TeamSession?): TeamBackend =
        override?.invoke(session) ?: FirebaseTeamApi(projectId, apiKey, session)
}
