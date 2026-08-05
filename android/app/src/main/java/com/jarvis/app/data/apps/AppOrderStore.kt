package com.jarvis.app.data.apps

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The order the owner dragged their apps into.
 *
 * **Device-local and never sent anywhere.** An arrangement is a preference about this
 * screen on this phone, not a fact about the agent, so there is nothing for the hub to
 * hold and no contract to extend. It is lost on reinstall, which is accepted: the cost of
 * re-dragging a handful of icons is smaller than the cost of a server-side per-device
 * setting.
 */
interface AppOrderStore {
    /** Empty until the owner has rearranged something — which means "use the default order". */
    suspend fun order(): List<String>

    suspend fun store(order: List<String>)
}

private val Context.appOrderDataStore by preferencesDataStore(name = "app_order")

class DataStoreAppOrderStore(context: Context) : AppOrderStore {
    private val dataStore = context.applicationContext.appOrderDataStore

    override suspend fun order(): List<String> = dataStore.data
        .map { prefs -> prefs[ORDER].orEmpty() }
        .first()
        .split(SEPARATOR)
        .filter { it.isNotBlank() }

    override suspend fun store(order: List<String>) {
        dataStore.edit { prefs -> prefs[ORDER] = order.joinToString(SEPARATOR) }
    }

    private companion object {
        val ORDER = stringPreferencesKey("app_order")

        /**
         * Safe as a separator rather than merely convenient: a namespace is a contract
         * identifier restricted to lowercase letters, digits and underscore, so it can
         * never contain this character and the join can never become ambiguous. A set
         * preference would have been the obvious store and is the wrong one — it does not
         * keep order, which is the only thing being saved.
         */
        const val SEPARATOR = ","
    }
}
