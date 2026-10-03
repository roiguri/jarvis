package com.jarvis.app.data.composer

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The composer's unsent text, kept on disk so it outlives the process.
 *
 * **The typed text alone.** Staged document chips and a media preview's caption are not here:
 * their content URIs carry read grants that do not survive the process, and a restored chip whose
 * grant has lapsed could not be sent. A caption is written about photos that cannot come back,
 * so it goes with them.
 *
 * Device-local and never sent anywhere, like the app order — the hub has no use for a message
 * the user has not sent.
 */
interface DraftStore {
    /** Empty when nothing is saved. */
    suspend fun read(): String

    /** An empty [text] removes the saved draft rather than storing an empty one. */
    suspend fun save(text: String)

    suspend fun clear()
}

private val Context.composerDraftDataStore by preferencesDataStore(name = "composer_draft")

class DataStoreDraftStore(context: Context) : DraftStore {
    private val dataStore = context.applicationContext.composerDraftDataStore

    override suspend fun read(): String = dataStore.data.map { prefs -> prefs[DRAFT].orEmpty() }.first()

    override suspend fun save(text: String) {
        dataStore.edit { prefs -> if (text.isEmpty()) prefs.remove(DRAFT) else prefs[DRAFT] = text }
    }

    override suspend fun clear() {
        dataStore.edit { prefs -> prefs.remove(DRAFT) }
    }

    private companion object {
        val DRAFT = stringPreferencesKey("draft")
    }
}
