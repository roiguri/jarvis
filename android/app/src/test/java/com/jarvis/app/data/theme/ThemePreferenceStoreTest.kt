package com.jarvis.app.data.theme

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [DataStoreThemePreferenceStore]. The backing `DataStore` is a process-wide singleton, so this
 * asserts each write is read back rather than a fresh-install default, which would depend on what
 * ran earlier in the same test process.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ThemePreferenceStoreTest {

    private val store: ThemePreferenceStore =
        DataStoreThemePreferenceStore(ApplicationProvider.getApplicationContext<Context>())

    private fun fileStore(dir: java.io.File, contents: ByteArray?, scope: kotlinx.coroutines.CoroutineScope):
        ThemePreferenceStore {
        val file = java.io.File(dir, "theme.preferences_pb")
        if (contents != null) file.writeBytes(contents)
        val dataStore = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            corruptionHandler = themeCorruptionHandler,
            scope = scope,
            produceFile = { file },
        )
        return DataStoreThemePreferenceStore(dataStore)
    }

    @Test
    fun `an unreadable file reads as System`() = runTest {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val store = fileStore(dir, byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), backgroundScope)

        assertEquals(ThemeChoice.System, store.choice.first())
    }

    @Test
    fun `an unknown stored value reads as System`() = runTest {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val dataStore = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { java.io.File(dir, "theme.preferences_pb") },
        )
        dataStore.edit { it[androidx.datastore.preferences.core.stringPreferencesKey("choice")] = "Sepia" }

        assertEquals(ThemeChoice.System, DataStoreThemePreferenceStore(dataStore).choice.first())
    }

    @Test
    fun `every choice is read back`() = runTest {
        ThemeChoice.entries.forEach { choice ->
            store.set(choice)

            assertEquals(choice, store.choice.first())
        }
    }
}
