package com.jarvis.app.ui.widgets

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.jarvis.app.R
import com.jarvis.app.data.navigation.DeepLinkRoute
import com.jarvis.app.ui.apps.AppCatalog
import com.jarvis.app.ui.shortcuts.CollectionShortcutPalette
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * One configurable icon slot inside the resizable [JarvisDockWidget].
 */
@Serializable
sealed interface JarvisDockSlot {
    /** Stable identity used for deduplicating built-ins and keyed UI lists. */
    val stableKey: String

    fun toDeepLinkRoute(): DeepLinkRoute

    fun displayLabel(context: Context): String

    @Serializable
    @SerialName("live")
    data object Live : JarvisDockSlot {
        override val stableKey: String = "live"
        override fun toDeepLinkRoute(): DeepLinkRoute = DeepLinkRoute.Live
        override fun displayLabel(context: Context): String = context.getString(R.string.widget_live_label)
    }

    @Serializable
    @SerialName("voice")
    data object Voice : JarvisDockSlot {
        override val stableKey: String = "voice"
        override fun toDeepLinkRoute(): DeepLinkRoute = DeepLinkRoute.Voice
        override fun displayLabel(context: Context): String = context.getString(R.string.widget_voice_label)
    }

    @Serializable
    @SerialName("mini_app")
    data class MiniApp(val ns: String) : JarvisDockSlot {
        override val stableKey: String get() = "mini_app:$ns"
        override fun toDeepLinkRoute(): DeepLinkRoute = DeepLinkRoute.MiniApp(ns)
        override fun displayLabel(context: Context): String = miniAppDisplayLabel(ns)
    }

    @Serializable
    @SerialName("collection")
    data class Collection(
        val collectionId: Int,
        val name: String,
        val swatchId: String = CollectionShortcutPalette.swatches.first().id,
        val glyphId: String = CollectionShortcutPalette.glyphs.first().id,
    ) : JarvisDockSlot {
        override val stableKey: String get() = "collection:$collectionId"
        override fun toDeepLinkRoute(): DeepLinkRoute = DeepLinkRoute.Collection(collectionId)
        override fun displayLabel(context: Context): String = name.trim().ifEmpty { "Collection" }
    }
}

object JarvisDockConfig {
    const val MIN_SLOTS: Int = 1
    const val MAX_SLOTS: Int = 5

    val DEFAULT_SLOTS: List<JarvisDockSlot> = listOf(
        JarvisDockSlot.Live,
        JarvisDockSlot.Voice,
        JarvisDockSlot.MiniApp("memory"),
        JarvisDockSlot.MiniApp("travel"),
        JarvisDockSlot.MiniApp("collections"),
    )

    val BUILT_IN_SLOTS: List<JarvisDockSlot> = listOf(
        JarvisDockSlot.Live,
        JarvisDockSlot.Voice,
        JarvisDockSlot.MiniApp("memory"),
        JarvisDockSlot.MiniApp("travel"),
        JarvisDockSlot.MiniApp("fitness"),
        JarvisDockSlot.MiniApp("collections"),
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val listSerializer = ListSerializer(JarvisDockSlot.serializer())

    /**
     * Maps the current widget width in dp to the number of visible icon slots (`2` at `2x1`,
     * `3` at `3x1`, `4` at `4x1`, `5` at `5x1`).
     */
    fun slotCountForWidth(widthDp: Float): Int = when {
        widthDp < 175f -> 2
        widthDp < 240f -> 3
        widthDp < 305f -> 4
        else -> 5
    }

    fun encodeSlots(slots: List<JarvisDockSlot>): String =
        json.encodeToString(listSerializer, sanitizeSlots(slots))

    fun decodeSlots(raw: String?): List<JarvisDockSlot> {
        if (raw.isNullOrBlank()) return DEFAULT_SLOTS
        val decoded = runCatching { json.decodeFromString(listSerializer, raw) }.getOrNull()
            ?: return DEFAULT_SLOTS
        return sanitizeSlots(decoded)
    }

    fun sanitizeSlots(slots: List<JarvisDockSlot>): List<JarvisDockSlot> {
        val cleaned = slots
            .filter { slot ->
                when (slot) {
                    is JarvisDockSlot.MiniApp -> slot.ns in AppCatalog.entries
                    is JarvisDockSlot.Collection -> slot.collectionId >= 0
                    JarvisDockSlot.Live, JarvisDockSlot.Voice -> true
                }
            }
            .distinctBy { it.stableKey }
            .take(MAX_SLOTS)
        return cleaned.ifEmpty { DEFAULT_SLOTS }
    }

    fun moveSlot(slots: List<JarvisDockSlot>, fromIndex: Int, toIndex: Int): List<JarvisDockSlot> {
        if (fromIndex !in slots.indices || toIndex !in slots.indices || fromIndex == toIndex) {
            return slots
        }
        val mutable = slots.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(toIndex, item)
        return mutable
    }

    fun addSlot(slots: List<JarvisDockSlot>, slot: JarvisDockSlot): List<JarvisDockSlot> {
        if (slots.size >= MAX_SLOTS) return slots
        val existingIndex = slots.indexOfFirst { it.stableKey == slot.stableKey }
        if (existingIndex >= 0) {
            // Allow updating a collection's style in place if re-picked.
            if (slot is JarvisDockSlot.Collection) {
                val mutable = slots.toMutableList()
                mutable[existingIndex] = slot
                return mutable
            }
            return slots
        }
        return slots + slot
    }

    fun removeSlot(slots: List<JarvisDockSlot>, index: Int): List<JarvisDockSlot> {
        if (slots.size <= MIN_SLOTS || index !in slots.indices) return slots
        return slots.filterIndexed { i, _ -> i != index }
    }
}

internal fun miniAppDisplayLabel(ns: String): String = when (ns) {
    "memory" -> "Memory"
    "travel" -> "Travel"
    "fitness" -> "Fitness"
    "collections" -> "Collections"
    else -> ns.replaceFirstChar { it.uppercase() }
}

/**
 * Per-`appWidgetId` persistence for [JarvisDockWidget] slot configurations.
 */
interface JarvisDockConfigStore {
    suspend fun get(appWidgetId: Int): List<JarvisDockSlot>
    fun observe(appWidgetId: Int): Flow<List<JarvisDockSlot>>
    suspend fun save(appWidgetId: Int, slots: List<JarvisDockSlot>)
    suspend fun delete(appWidgetId: Int)
}

private val Context.jarvisDockConfigDataStore by preferencesDataStore(name = "jarvis_dock_widget_config")

class DataStoreJarvisDockConfigStore(context: Context) : JarvisDockConfigStore {
    private val dataStore = context.applicationContext.jarvisDockConfigDataStore

    override suspend fun get(appWidgetId: Int): List<JarvisDockSlot> =
        observe(appWidgetId).first()

    override fun observe(appWidgetId: Int): Flow<List<JarvisDockSlot>> = dataStore.data
        .map { prefs -> JarvisDockConfig.decodeSlots(prefs[keyFor(appWidgetId)]) }
        .distinctUntilChanged()

    override suspend fun save(appWidgetId: Int, slots: List<JarvisDockSlot>) {
        val encoded = JarvisDockConfig.encodeSlots(slots)
        dataStore.edit { prefs -> prefs[keyFor(appWidgetId)] = encoded }
    }

    override suspend fun delete(appWidgetId: Int) {
        dataStore.edit { prefs -> prefs.remove(keyFor(appWidgetId)) }
    }

    private companion object {
        fun keyFor(appWidgetId: Int) = stringPreferencesKey("dock_slots_$appWidgetId")
    }
}

class InMemoryJarvisDockConfigStore : JarvisDockConfigStore {
    private val rawById = MutableStateFlow<Map<Int, String>>(emptyMap())

    override suspend fun get(appWidgetId: Int): List<JarvisDockSlot> =
        JarvisDockConfig.decodeSlots(rawById.value[appWidgetId])

    override fun observe(appWidgetId: Int): Flow<List<JarvisDockSlot>> = rawById
        .map { entries -> JarvisDockConfig.decodeSlots(entries[appWidgetId]) }
        .distinctUntilChanged()

    override suspend fun save(appWidgetId: Int, slots: List<JarvisDockSlot>) {
        val encoded = JarvisDockConfig.encodeSlots(slots)
        rawById.update { it + (appWidgetId to encoded) }
    }

    override suspend fun delete(appWidgetId: Int) {
        rawById.update { it - appWidgetId }
    }

    fun hasEntry(appWidgetId: Int): Boolean = appWidgetId in rawById.value
}
