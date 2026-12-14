package com.jarvis.app.data.apps

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** How one collection's items are laid out when its schema carries a `file` field. */
enum class CollectionLayout(val wire: String) {
    LIST("list"),
    CARDS("cards"),
    ;

    companion object {
        fun fromWire(value: String?): CollectionLayout =
            entries.firstOrNull { it.wire == value } ?: LIST
    }
}

/**
 * Per-collection layout preference (Compact list vs. Visual cards).
 *
 * Device-local and never sent anywhere — same reasoning as [AppOrderStore]: how a list reads on
 * this screen is a client presentation preference, not agent state.
 */
interface CollectionLayoutStore {
    fun layoutFlow(collectionId: Int): Flow<CollectionLayout>

    suspend fun setLayout(collectionId: Int, layout: CollectionLayout)
}

private val Context.collectionLayoutDataStore by preferencesDataStore(name = "collection_layout")

class DataStoreCollectionLayoutStore(context: Context) : CollectionLayoutStore {
    private val dataStore = context.applicationContext.collectionLayoutDataStore

    override fun layoutFlow(collectionId: Int): Flow<CollectionLayout> {
        val key = keyFor(collectionId)
        return dataStore.data.map { prefs -> CollectionLayout.fromWire(prefs[key]) }
    }

    override suspend fun setLayout(collectionId: Int, layout: CollectionLayout) {
        val key = keyFor(collectionId)
        dataStore.edit { prefs -> prefs[key] = layout.wire }
    }

    private fun keyFor(collectionId: Int) = stringPreferencesKey("layout_$collectionId")
}
