package com.jarvis.app.data.signals

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Local opt-in state and last-synced snapshot for the `next_alarm` device signal.
 *
 * Opt-in defaults to `false` so secondary devices (e.g. a tablet) never overwrite
 * the primary phone's wake-up alarm unless the user explicitly enables it there.
 */
data class NextAlarmPrefs(
    val enabled: Boolean = false,
    val hasSyncedOnce: Boolean = false,
    val lastSyncedAlarmIso: String? = null,
    val lastSyncedTimezone: String? = null,
)

interface NextAlarmPreferenceStore {
    val prefs: Flow<NextAlarmPrefs>

    suspend fun current(): NextAlarmPrefs

    suspend fun setEnabled(enabled: Boolean)

    suspend fun recordSynced(alarmIso: String?, timezone: String)

    suspend fun clearAll()
}

internal val nextAlarmCorruptionHandler =
    ReplaceFileCorruptionHandler<Preferences> { emptyPreferences() }

private val Context.nextAlarmDataStore by preferencesDataStore(
    name = "next_alarm_signal",
    corruptionHandler = nextAlarmCorruptionHandler,
)

class DataStoreNextAlarmPreferenceStore internal constructor(
    private val dataStore: DataStore<Preferences>,
) : NextAlarmPreferenceStore {
    constructor(context: Context) : this(context.applicationContext.nextAlarmDataStore)

    override val prefs: Flow<NextAlarmPrefs> = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { p ->
            NextAlarmPrefs(
                enabled = p[ENABLED] ?: false,
                hasSyncedOnce = p[HAS_SYNCED_ONCE] ?: false,
                lastSyncedAlarmIso = p[LAST_ALARM_ISO],
                lastSyncedTimezone = p[LAST_TIMEZONE],
            )
        }

    override suspend fun current(): NextAlarmPrefs = prefs.first()

    override suspend fun setEnabled(enabled: Boolean) {
        dataStore.edit { p ->
            p[ENABLED] = enabled
            if (!enabled) {
                p.remove(HAS_SYNCED_ONCE)
                p.remove(LAST_ALARM_ISO)
                p.remove(LAST_TIMEZONE)
            }
        }
    }

    override suspend fun recordSynced(alarmIso: String?, timezone: String) {
        dataStore.edit { p ->
            p[HAS_SYNCED_ONCE] = true
            if (alarmIso != null) p[LAST_ALARM_ISO] = alarmIso else p.remove(LAST_ALARM_ISO)
            p[LAST_TIMEZONE] = timezone
        }
    }

    override suspend fun clearAll() {
        dataStore.edit { it.clear() }
    }

    private companion object {
        val ENABLED = booleanPreferencesKey("enabled")
        val HAS_SYNCED_ONCE = booleanPreferencesKey("has_synced_once")
        val LAST_ALARM_ISO = stringPreferencesKey("last_alarm_iso")
        val LAST_TIMEZONE = stringPreferencesKey("last_timezone")
    }
}
