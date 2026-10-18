package com.jarvis.app.data.composer

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.protocolJson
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
 * **A started reply is kept beside the text** — the quote the next send will carry — so the
 * draft comes back whole: a reply cut off by a rotation or a system kill is still a reply. It is
 * the quote snapshot itself, not an id to look up, because the original may not be cached when
 * the draft is restored. It is not part of the text, so an empty draft can still hold one.
 *
 * Device-local and never sent anywhere, like the app order — the hub has no use for a message
 * the user has not sent.
 */
interface DraftStore {
    /** Empty when nothing is saved. */
    suspend fun read(): String

    /** An empty [text] removes the saved draft rather than storing an empty one. */
    suspend fun save(text: String)

    /** The started reply, or null when none is saved (or the saved one cannot be read). */
    suspend fun readReply(): ReplyQuote?

    suspend fun saveReply(quote: ReplyQuote)

    suspend fun clearReply()

    /** Forgets the whole draft: the text and the started reply. */
    suspend fun clear()
}

private val Context.composerDraftDataStore by preferencesDataStore(name = "composer_draft")

class DataStoreDraftStore(context: Context) : DraftStore {
    private val dataStore = context.applicationContext.composerDraftDataStore

    override suspend fun read(): String = dataStore.data.map { prefs -> prefs[DRAFT].orEmpty() }.first()

    override suspend fun save(text: String) {
        dataStore.edit { prefs -> if (text.isEmpty()) prefs.remove(DRAFT) else prefs[DRAFT] = text }
    }

    override suspend fun readReply(): ReplyQuote? {
        val raw = dataStore.data.map { prefs -> prefs[REPLY] }.first() ?: return null
        return runCatching { protocolJson.decodeFromString(ReplyQuote.serializer(), raw) }.getOrNull()
    }

    override suspend fun saveReply(quote: ReplyQuote) {
        val raw = protocolJson.encodeToString(ReplyQuote.serializer(), quote)
        dataStore.edit { prefs -> prefs[REPLY] = raw }
    }

    override suspend fun clearReply() {
        dataStore.edit { prefs -> prefs.remove(REPLY) }
    }

    override suspend fun clear() {
        dataStore.edit { prefs ->
            prefs.remove(DRAFT)
            prefs.remove(REPLY)
        }
    }

    private companion object {
        val DRAFT = stringPreferencesKey("draft")
        val REPLY = stringPreferencesKey("reply")
    }
}
