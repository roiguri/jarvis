package com.jarvis.app.data.live

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** Avatar camera framing preference for Jarvis Live Mode. */
enum class LiveAvatarFraming(val storageValue: String, val label: String) {
    BUST("bust", "Bust"),
    FULL("full", "Full"),
    ;

    companion object {
        fun fromStorage(raw: String?): LiveAvatarFraming =
            entries.firstOrNull { it.storageValue == raw } ?: BUST
    }
}

/** Voice engine mode for Jarvis Live calls (forwarded verbatim to the agent via Hub). */
enum class LiveMode(val wireValue: String, val label: String) {
    GEMINI_LIVE("gemini_live", "Live"),
    PIPELINE("pipeline", "Pipeline"),
    ;

    companion object {
        fun fromStorage(raw: String?): LiveMode =
            entries.firstOrNull { it.wireValue == raw } ?: GEMINI_LIVE
    }
}

/** One selectable Gemini 4 Live voice with its bundled instant-play preview sample. */
data class LiveVoiceOption(
    val id: String,
    val tagline: String,
    val assetPath: String,
)

/**
 * The 8 Gemini 4 Live voices supported by the agent, in presentation order.
 * [DEFAULT_LIVE_VOICE] is first and is used whenever nothing has been persisted yet.
 */
val LIVE_VOICE_OPTIONS: List<LiveVoiceOption> = listOf(
    LiveVoiceOption(id = "Charon", tagline = "Calm & steady", assetPath = "voices/charon.m4a"),
    LiveVoiceOption(id = "Orus", tagline = "Firm & warm", assetPath = "voices/orus.m4a"),
    LiveVoiceOption(id = "Fenrir", tagline = "Deep & crisp", assetPath = "voices/fenrir.m4a"),
    LiveVoiceOption(id = "Puck", tagline = "Upbeat", assetPath = "voices/puck.m4a"),
    LiveVoiceOption(id = "Kore", tagline = "Clear", assetPath = "voices/kore.m4a"),
    LiveVoiceOption(id = "Aoede", tagline = "Bright", assetPath = "voices/aoede.m4a"),
    LiveVoiceOption(id = "Leda", tagline = "Gentle", assetPath = "voices/leda.m4a"),
    LiveVoiceOption(id = "Zephyr", tagline = "Airy", assetPath = "voices/zephyr.m4a"),
)

const val DEFAULT_LIVE_VOICE: String = "Charon"

fun resolveLiveVoice(raw: String?): String =
    LIVE_VOICE_OPTIONS.firstOrNull { it.id == raw }?.id ?: DEFAULT_LIVE_VOICE

data class LivePreferences(
    val voice: String = DEFAULT_LIVE_VOICE,
    val framing: LiveAvatarFraming = LiveAvatarFraming.BUST,
    val captionsEnabled: Boolean = true,
    val mode: LiveMode = LiveMode.GEMINI_LIVE,
)

/**
 * Device-local preferences for Jarvis Live Mode.
 *
 * Stored on-device via Preferences DataStore so voice, avatar framing, caption visibility,
 * and Live engine mode persist across app restarts without touching server state.
 */
interface LivePreferencesStore {
    val prefs: Flow<LivePreferences>

    suspend fun setVoice(voice: String)
    suspend fun setFraming(framing: LiveAvatarFraming)
    suspend fun setCaptionsEnabled(enabled: Boolean)
    suspend fun setMode(mode: LiveMode)
}

internal val livePreferencesCorruptionHandler =
    ReplaceFileCorruptionHandler<Preferences> { emptyPreferences() }

private val Context.livePreferencesDataStore by preferencesDataStore(
    name = "live_preferences",
    corruptionHandler = livePreferencesCorruptionHandler,
)

class DataStoreLivePreferencesStore internal constructor(
    private val dataStore: DataStore<Preferences>,
) : LivePreferencesStore {
    constructor(context: Context) : this(context.applicationContext.livePreferencesDataStore)

    override val prefs: Flow<LivePreferences> = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { store ->
            LivePreferences(
                voice = resolveLiveVoice(store[VOICE]),
                framing = LiveAvatarFraming.fromStorage(store[FRAMING]),
                captionsEnabled = store[CAPTIONS_ENABLED] ?: true,
                mode = LiveMode.fromStorage(store[MODE]),
            )
        }

    override suspend fun setVoice(voice: String) {
        val valid = resolveLiveVoice(voice)
        dataStore.edit { it[VOICE] = valid }
    }

    override suspend fun setFraming(framing: LiveAvatarFraming) {
        dataStore.edit { it[FRAMING] = framing.storageValue }
    }

    override suspend fun setCaptionsEnabled(enabled: Boolean) {
        dataStore.edit { it[CAPTIONS_ENABLED] = enabled }
    }

    override suspend fun setMode(mode: LiveMode) {
        dataStore.edit { it[MODE] = mode.wireValue }
    }

    private companion object {
        val VOICE = stringPreferencesKey("voice")
        val FRAMING = stringPreferencesKey("framing")
        val CAPTIONS_ENABLED = booleanPreferencesKey("captions_enabled")
        val MODE = stringPreferencesKey("mode")
    }
}
