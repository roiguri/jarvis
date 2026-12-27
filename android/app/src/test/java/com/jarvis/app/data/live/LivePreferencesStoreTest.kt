package com.jarvis.app.data.live

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LivePreferencesStoreTest {

    private fun fileStore(
        dir: File,
        contents: ByteArray?,
        scope: CoroutineScope,
    ): LivePreferencesStore {
        val file = File(dir, "live_prefs.preferences_pb")
        if (contents != null) file.writeBytes(contents)
        val dataStore = PreferenceDataStoreFactory.create(
            corruptionHandler = livePreferencesCorruptionHandler,
            scope = scope,
            produceFile = { file },
        )
        return DataStoreLivePreferencesStore(dataStore)
    }

    @Test
    fun `fresh store returns Charon, Bust, captions on`() = runTest {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val store = fileStore(dir, null, backgroundScope)

        val prefs = store.prefs.first()
        assertEquals(DEFAULT_LIVE_VOICE, prefs.voice)
        assertEquals(LiveAvatarFraming.BUST, prefs.framing)
        assertTrue(prefs.captionsEnabled)
        assertEquals(LiveMode.GEMINI_LIVE, prefs.mode)
    }

    @Test
    fun `unreadable file falls back to defaults`() = runTest {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val store = fileStore(dir, byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), backgroundScope)

        assertEquals(LivePreferences(), store.prefs.first())
    }

    @Test
    fun `unknown stored voice and framing fall back safely`() = runTest {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val dataStore = PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { File(dir, "live_prefs.preferences_pb") },
        )
        dataStore.edit {
            it[stringPreferencesKey("voice")] = "NotARealVoice"
            it[stringPreferencesKey("framing")] = "cinematic"
            it[stringPreferencesKey("mode")] = "future_engine"
        }

        val prefs = DataStoreLivePreferencesStore(dataStore).prefs.first()
        assertEquals(DEFAULT_LIVE_VOICE, prefs.voice)
        assertEquals(LiveAvatarFraming.BUST, prefs.framing)
        assertEquals(LiveMode.GEMINI_LIVE, prefs.mode)
    }

    @Test
    fun `every voice, framing, and caption toggle persists and reads back`() = runTest {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val store = fileStore(dir, null, backgroundScope)

        LIVE_VOICE_OPTIONS.forEach { option ->
            store.setVoice(option.id)
            assertEquals(option.id, store.prefs.first().voice)
        }

        store.setFraming(LiveAvatarFraming.FULL)
        assertEquals(LiveAvatarFraming.FULL, store.prefs.first().framing)
        store.setFraming(LiveAvatarFraming.BUST)
        assertEquals(LiveAvatarFraming.BUST, store.prefs.first().framing)

        store.setCaptionsEnabled(false)
        assertFalse(store.prefs.first().captionsEnabled)
        store.setCaptionsEnabled(true)
        assertTrue(store.prefs.first().captionsEnabled)

        store.setMode(LiveMode.PIPELINE)
        assertEquals(LiveMode.PIPELINE, store.prefs.first().mode)
        store.setMode(LiveMode.GEMINI_LIVE)
        assertEquals(LiveMode.GEMINI_LIVE, store.prefs.first().mode)
    }
}
