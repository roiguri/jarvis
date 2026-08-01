package com.jarvis.app.data.push

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Whether this install has already put the `POST_NOTIFICATIONS` dialog in front of the user.
 * Android itself hard-blocks a second system dialog after one denial, but that is the OS's
 * behaviour, not this app's — persisting the ask here is what keeps "don't re-nag a decline"
 * true independent of that, and survives the process death a closed app restarts from.
 */
interface NotificationPermissionStore {
    suspend fun wasAsked(): Boolean

    suspend fun markAsked()
}

private val Context.notificationPermissionDataStore by preferencesDataStore(name = "notification_permission")

class DataStoreNotificationPermissionStore(context: Context) : NotificationPermissionStore {
    private val dataStore = context.applicationContext.notificationPermissionDataStore

    override suspend fun wasAsked(): Boolean =
        dataStore.data.map { it[ASKED] ?: false }.first()

    override suspend fun markAsked() {
        dataStore.edit { prefs -> prefs[ASKED] = true }
    }

    private companion object {
        val ASKED = booleanPreferencesKey("asked")
    }
}
