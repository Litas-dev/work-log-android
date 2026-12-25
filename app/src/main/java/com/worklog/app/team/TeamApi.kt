package com.worklog.app.team

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

class TeamApi(
    baseUrl: String,
    private val token: String? = null,
) {
    private val baseUrl = baseUrl.trimEnd('/')
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun createTeam(name: String, ownerName: String): AuthResponse {
        val body = json.encodeToString(CreateTeamRequest(name = name, ownerName = ownerName))
        return json.decodeFromString(execute("POST", "/api/teams", body))
    }

    fun joinTeam(inviteCode: String, name: String): AuthResponse {
        val body = json.encodeToString(JoinTeamRequest(inviteCode = inviteCode.trim().uppercase(), name = name))
        return json.decodeFromString(execute("POST", "/api/teams/join", body))
    }

    fun getTeam(): TeamInfoResponse = json.decodeFromString(execute("GET", "/api/team"))

    fun rotateInvite(): String =
        json.decodeFromString<InviteResponse>(execute("POST", "/api/teams/invite/rotate", "{}")).inviteCode

    fun removeMember(memberId: String) {
        execute("DELETE", "/api/team/members/${encodePath(memberId)}")
    }

    fun leaveTeam() {
        execute("POST", "/api/team/leave", "{}")
    }

    fun sync(since: Long, jobs: List<TeamJobDto>, entries: List<TeamEntryDto>): SyncResponse {
        val body = json.encodeToString(SyncRequest(since = since, jobs = jobs, entries = entries))
        return json.decodeFromString(execute("POST", "/api/sync", body))
    }

    private fun encodePath(value: String): String =
        value.replace(Regex("[^A-Za-z0-9-]"), "")

    private fun execute(method: String, path: String, body: String? = null): String {
        val connection = try {
            (URL(baseUrl + path).openConnection() as HttpURLConnection)
        } catch (error: Exception) {
            throw TeamException(TeamError.INVALID_SERVER_URL, error)
        }
        try {
            connection.requestMethod = method
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            connection.useCaches = false
            // Do not forward the bearer token to a redirect target.
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/json")
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { output -> output.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (status !in 200..299) throw mapError(status, text)
            return text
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

    private fun mapError(status: Int, text: String): TeamException {
        val code = runCatching { json.decodeFromString<ErrorResponse>(text).error }.getOrDefault("")
        val error = when (code) {
            "INVITE_INVALID" -> TeamError.INVITE_INVALID
            "UNAUTHORIZED" -> TeamError.UNAUTHORIZED
            "FORBIDDEN" -> TeamError.FORBIDDEN
            "JOB_NOT_FOUND", "NOT_FOUND", "MEMBER_NOT_FOUND" -> TeamError.NOT_FOUND
            "OWNER_CANNOT_LEAVE" -> TeamError.OWNER_CANNOT_LEAVE
            "TEAM_FULL" -> TeamError.TEAM_FULL
            else -> when {
                status == 401 -> TeamError.UNAUTHORIZED
                status == 403 -> TeamError.FORBIDDEN
                status >= 500 -> TeamError.SERVER
                else -> TeamError.INVALID_INPUT
            }
        }
        return TeamException(error)
    }

    companion object {
        /**
         * Accepts HTTPS for all hosts. Plain HTTP is accepted only for local test hosts and
         * only when the caller allows it (debug builds and automated tests).
         */
        fun normalizeServerUrl(input: String, allowCleartext: Boolean): String {
            val raw = input.trim().trimEnd('/')
            if (raw.isEmpty() || raw.length > 300) throw TeamException(TeamError.INVALID_SERVER_URL)
            val uri = runCatching { URI(raw) }.getOrNull() ?: throw TeamException(TeamError.INVALID_SERVER_URL)
            if (uri.userInfo != null || uri.query != null || uri.fragment != null) {
                throw TeamException(TeamError.INVALID_SERVER_URL)
            }
            val host = uri.host?.lowercase().orEmpty()
            if (host.isEmpty()) throw TeamException(TeamError.INVALID_SERVER_URL)
            val scheme = uri.scheme?.lowercase().orEmpty()
            val localHost = host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2"
            val allowed = scheme == "https" || (scheme == "http" && allowCleartext && localHost)
            if (!allowed) throw TeamException(TeamError.INVALID_SERVER_URL)
            val port = if (uri.port >= 0) ":${uri.port}" else ""
            val path = uri.rawPath?.trimEnd('/').orEmpty()
            if (path.contains("..")) throw TeamException(TeamError.INVALID_SERVER_URL)
            return "$scheme://$host$port$path"
        }
    }
}
