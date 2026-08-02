package com.jarvis.app.data.connect

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The [HealthResponse.historyEpoch] this device last synced its cache against — its own
 * DataStore, outside Room and [com.jarvis.app.data.session.ConnectionStore], because what it
 * answers has to survive the very wipes it triggers: [com.jarvis.app.data.cache.MessageCache.resetHistory]
 * clears Room and [com.jarvis.app.data.cache.MessageCache.clear] clears it on sign-out, and
 * either wiping this too would make "which epoch did we last see" indistinguishable from
 * "we have never synced" right when [ContractGuard] most needs to tell those apart.
 */
interface HistoryEpochStore {
    /** Null until a hub has ever been synced against. */
    suspend fun epoch(): String?

    suspend fun store(epoch: String)
}

private val Context.historyEpochDataStore by preferencesDataStore(name = "history_epoch")

class DataStoreHistoryEpochStore(context: Context) : HistoryEpochStore {
    private val dataStore = context.applicationContext.historyEpochDataStore

    override suspend fun epoch(): String? = dataStore.data.map { it[EPOCH] }.first()

    override suspend fun store(epoch: String) {
        dataStore.edit { prefs -> prefs[EPOCH] = epoch }
    }

    private companion object {
        val EPOCH = stringPreferencesKey("history_epoch")
    }
}
