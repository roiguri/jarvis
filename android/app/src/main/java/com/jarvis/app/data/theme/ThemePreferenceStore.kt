package com.jarvis.app.data.theme

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** Which palette the app draws. [System] defers to the phone's own light/dark setting. */
enum class ThemeChoice { Light, Dark, System }

/**
 * The owner's theme choice.
 *
 * **Device-local and never sent anywhere**, for the same reason the apps' order is: how this
 * phone looks is not a fact about the agent. Nothing stored — or a value this build no longer
 * knows — reads as [ThemeChoice.System], so an install that never opened Settings follows the
 * phone.
 */
interface ThemePreferenceStore {
    val choice: Flow<ThemeChoice>

    suspend fun set(choice: ThemeChoice)
}

/**
 * An unreadable file is replaced by an empty one — which reads as [ThemeChoice.System] — rather
 * than thrown at the two readers, one of which holds the splash until this answers.
 */
internal val themeCorruptionHandler = ReplaceFileCorruptionHandler<Preferences> { emptyPreferences() }

private val Context.themeDataStore by preferencesDataStore(
    name = "theme_preference",
    corruptionHandler = themeCorruptionHandler,
)

class DataStoreThemePreferenceStore internal constructor(
    private val dataStore: DataStore<Preferences>,
) : ThemePreferenceStore {
    constructor(context: Context) : this(context.applicationContext.themeDataStore)

    override val choice: Flow<ThemeChoice> = dataStore.data
        // A read that still fails (the disk itself) answers System too: the app must open, and the
        // next successful write corrects the stored value.
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { prefs ->
        prefs[CHOICE]
            ?.let { stored -> ThemeChoice.entries.firstOrNull { it.name == stored } }
            ?: ThemeChoice.System
    }

    override suspend fun set(choice: ThemeChoice) {
        dataStore.edit { prefs -> prefs[CHOICE] = choice.name }
    }

    private companion object {
        val CHOICE = stringPreferencesKey("choice")
    }
}
