package com.worklog.app.data.repository

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.worklog.app.team.TeamSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

data class AppPreferences(
    val languageTag: String = "en",
    val themeKey: String = "system",
    val onboardingComplete: Boolean = false,
    val invoiceReminders: Boolean = true,
    /** Ask for the phone's fingerprint, face or screen lock when the app opens. */
    val appLock: Boolean = false,
    /** Jobs tab view: "list" or "week". */
    val jobsView: String = "list",
)

private val Context.appDataStore: DataStore<Preferences> by preferencesDataStore(name = "work_log_preferences")

class PreferencesRepository(context: Context) {
    private val dataStore = context.applicationContext.appDataStore

    private object Keys {
        val LANGUAGE = stringPreferencesKey("language")
        val THEME = stringPreferencesKey("theme")
        val ONBOARDING = booleanPreferencesKey("onboarding_complete")
        val DEMO_RECORDS = stringSetPreferencesKey("demo_records")
        val INVOICE_REMINDERS = booleanPreferencesKey("invoice_reminders")
        val APP_LOCK = booleanPreferencesKey("app_lock")
        val JOBS_VIEW = stringPreferencesKey("jobs_view")
        val TEAM_SESSION = stringPreferencesKey("team_session")
        val TEAM_SERVER_URL = stringPreferencesKey("team_server_url")
    }

    private val teamJson = Json { ignoreUnknownKeys = true }

    val preferences: Flow<AppPreferences> = dataStore.data
        .catch { error ->
            if (error is IOException) {
                Log.e("PreferencesRepository", "Could not read preferences", error)
                emit(emptyPreferences())
            } else {
                throw error
            }
        }
        .map { prefs ->
            AppPreferences(
                languageTag = prefs[Keys.LANGUAGE] ?: "en",
                themeKey = prefs[Keys.THEME] ?: "system",
                onboardingComplete = prefs[Keys.ONBOARDING] ?: false,
                invoiceReminders = prefs[Keys.INVOICE_REMINDERS] ?: true,
                appLock = prefs[Keys.APP_LOCK] ?: false,
                jobsView = prefs[Keys.JOBS_VIEW] ?: "list",
            )
        }

    val demoRecordKeys: Flow<Set<String>> = dataStore.data
        .catch { error ->
            if (error is IOException) {
                Log.e("PreferencesRepository", "Could not read demo records", error)
                emit(emptyPreferences())
            } else {
                throw error
            }
        }
        .map { prefs -> prefs[Keys.DEMO_RECORDS] ?: emptySet() }

    suspend fun snapshot(): AppPreferences = preferences.first()

    val teamSession: Flow<TeamSession?> = dataStore.data
        .catch { error ->
            if (error is IOException) {
                Log.e("PreferencesRepository", "Could not read team session", error)
                emit(emptyPreferences())
            } else {
                throw error
            }
        }
        .map { prefs ->
            prefs[Keys.TEAM_SESSION]?.let { raw ->
                runCatching { teamJson.decodeFromString<TeamSession>(raw) }.getOrNull()
            }
        }

    val teamServerUrl: Flow<String> = dataStore.data
        .catch { error ->
            if (error is IOException) emit(emptyPreferences()) else throw error
        }
        .map { prefs -> prefs[Keys.TEAM_SERVER_URL] ?: "" }

    suspend fun saveTeamServerUrl(url: String) {
        dataStore.edit { prefs -> prefs[Keys.TEAM_SERVER_URL] = url }
    }

    suspend fun saveTeamSession(session: TeamSession) {
        dataStore.edit { prefs -> prefs[Keys.TEAM_SESSION] = teamJson.encodeToString(session) }
    }

    suspend fun updateTeamLastSeq(teamId: String, seq: Long) {
        dataStore.edit { prefs ->
            val raw = prefs[Keys.TEAM_SESSION] ?: return@edit
            val current = runCatching { teamJson.decodeFromString<TeamSession>(raw) }.getOrNull() ?: return@edit
            if (current.teamId == teamId && seq > current.lastSeq) {
                prefs[Keys.TEAM_SESSION] = teamJson.encodeToString(current.copy(lastSeq = seq))
            }
        }
    }

    suspend fun clearTeamSession() {
        dataStore.edit { prefs -> prefs.remove(Keys.TEAM_SESSION) }
    }

    suspend fun addDemoRecordKeys(keys: Set<String>) {
        if (keys.isEmpty()) return
        dataStore.edit { prefs ->
            prefs[Keys.DEMO_RECORDS] = (prefs[Keys.DEMO_RECORDS] ?: emptySet()) + keys
        }
    }

    suspend fun clearDemoRecordKeys() {
        dataStore.edit { prefs -> prefs.remove(Keys.DEMO_RECORDS) }
    }

    suspend fun completeOnboarding(languageTag: String) {
        dataStore.edit { prefs ->
            prefs[Keys.LANGUAGE] = languageTag
            prefs[Keys.ONBOARDING] = true
        }
    }

    suspend fun setLanguage(languageTag: String) {
        dataStore.edit { prefs -> prefs[Keys.LANGUAGE] = languageTag }
    }

    suspend fun setTheme(themeKey: String) {
        dataStore.edit { prefs -> prefs[Keys.THEME] = themeKey }
    }

    suspend fun setInvoiceReminders(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.INVOICE_REMINDERS] = enabled }
    }

    suspend fun setAppLock(enabled: Boolean) {
        dataStore.edit { prefs -> prefs[Keys.APP_LOCK] = enabled }
    }

    suspend fun setJobsView(view: String) {
        dataStore.edit { prefs -> prefs[Keys.JOBS_VIEW] = view }
    }

    /** Used only by validated backup restore. */
    suspend fun replace(prefs: AppPreferences) {
        dataStore.edit { data ->
            data[Keys.LANGUAGE] = prefs.languageTag
            data[Keys.THEME] = prefs.themeKey
            data[Keys.ONBOARDING] = prefs.onboardingComplete
            data.remove(Keys.DEMO_RECORDS)
        }
    }
}
