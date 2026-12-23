package com.worklog.app.update

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

private val Context.updateCacheDataStore: DataStore<Preferences> by preferencesDataStore(name = "update_cache")

/**
 * Last background or foreground update-check result. This uses its own DataStore file so a
 * background WorkManager check never races the UI preferences writer.
 */
class UpdateCacheStore(context: Context) {
    private val dataStore = context.applicationContext.updateCacheDataStore
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val key = stringPreferencesKey("cached_update")

    val cached: Flow<CachedUpdate?> = dataStore.data
        .catch { error ->
            if (error is IOException) {
                Log.w("UpdateCacheStore", "Could not read update cache", error)
                emit(emptyPreferences())
            } else {
                throw error
            }
        }
        .map { prefs ->
            val raw = prefs[key] ?: return@map null
            runCatching { json.decodeFromString<CachedUpdate>(raw) }.getOrNull()
        }

    suspend fun read(): CachedUpdate? = cached.first()

    suspend fun save(release: ReleaseInfo?, checkedAt: Long = System.currentTimeMillis()) {
        val encoded = json.encodeToString(CachedUpdate(release = release, checkedAt = checkedAt))
        dataStore.edit { prefs -> prefs[key] = encoded }
    }

    suspend fun clear() {
        dataStore.edit { prefs -> prefs.remove(key) }
    }
}
