package com.jarvis.app.data.session

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** The verified connection — non-secret, so plain DataStore Preferences. */
data class Connection(
    val baseUrl: String,
    val userId: String,
    val displayName: String,
    val deviceId: String,
)

/**
 * Behind an interface so SessionRepositoryImpl - which owns a security-relevant
 * ordering rule - can be unit-tested against the REAL implementation with fakes,
 * rather than against a copy of its logic that could silently drift.
 */
interface ConnectionStore {
    val connection: Flow<Connection?>
    suspend fun read(): Connection?
    suspend fun save(connection: Connection)
    suspend fun clear()
}

private val Context.connectionDataStore by preferencesDataStore(name = "connection")

class DataStoreConnectionStore(context: Context) : ConnectionStore {
    private val dataStore = context.applicationContext.connectionDataStore

    override val connection: Flow<Connection?> = dataStore.data.map { prefs ->
        val baseUrl = prefs[BASE_URL] ?: return@map null
        Connection(
            baseUrl = baseUrl,
            userId = prefs[USER_ID].orEmpty(),
            displayName = prefs[DISPLAY_NAME].orEmpty(),
            deviceId = prefs[DEVICE_ID].orEmpty(),
        )
    }

    override suspend fun read(): Connection? = connection.first()

    override suspend fun save(connection: Connection) {
        dataStore.edit { prefs ->
            prefs[BASE_URL] = connection.baseUrl
            prefs[USER_ID] = connection.userId
            prefs[DISPLAY_NAME] = connection.displayName
            prefs[DEVICE_ID] = connection.deviceId
        }
    }

    override suspend fun clear() {
        dataStore.edit { it.clear() }
    }

    private companion object {
        val BASE_URL = stringPreferencesKey("base_url")
        val USER_ID = stringPreferencesKey("user_id")
        val DISPLAY_NAME = stringPreferencesKey("display_name")
        val DEVICE_ID = stringPreferencesKey("device_id")
    }
}
