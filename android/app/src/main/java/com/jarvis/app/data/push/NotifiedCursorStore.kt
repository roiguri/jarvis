package com.jarvis.app.data.push

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * How far a closed-app tickle's own notifications have gotten — the id of the newest
 * assistant message already posted. Persisted so a process restart between two tickles
 * does not re-notify everything [EventStream.syncOnce][com.jarvis.app.data.events.EventStream.syncOnce]
 * re-merges; an in-memory cursor would reset on every process death, which is exactly when
 * a closed app is woken.
 */
interface NotifiedCursorStore {
    suspend fun lastNotifiedId(): Int

    /** Monotonic, like [com.jarvis.app.data.cache.MessageCache.markRead] — a stale id (an
     * older tickle's callback landing after a newer one already advanced it) never rewinds it. */
    suspend fun markNotified(id: Int)

    /**
     * Drops the cursor back to unset — a distinct operation from [markNotified], not a
     * weakening of it. [markNotified]'s monotonic guard protects against a stale tickle
     * callback rewinding the cursor mid-world; this is for a world change (sign-out, a `D20`
     * hub rebuild), where the id space the old cursor pointed into no longer means anything
     * and every id under it must read as never-notified again.
     */
    suspend fun reset()
}

private val Context.notifiedCursorDataStore by preferencesDataStore(name = "notified_cursor")

class DataStoreNotifiedCursorStore(context: Context) : NotifiedCursorStore {
    private val dataStore = context.applicationContext.notifiedCursorDataStore

    override suspend fun lastNotifiedId(): Int =
        dataStore.data.map { it[LAST_NOTIFIED_ID] ?: 0 }.first()

    override suspend fun markNotified(id: Int) {
        dataStore.edit { prefs ->
            val current = prefs[LAST_NOTIFIED_ID] ?: 0
            if (id > current) prefs[LAST_NOTIFIED_ID] = id
        }
    }

    override suspend fun reset() {
        dataStore.edit { prefs -> prefs.remove(LAST_NOTIFIED_ID) }
    }

    private companion object {
        val LAST_NOTIFIED_ID = intPreferencesKey("last_notified_id")
    }
}
