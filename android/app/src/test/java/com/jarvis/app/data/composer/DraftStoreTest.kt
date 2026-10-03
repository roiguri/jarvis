package com.jarvis.app.data.composer

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [DataStoreDraftStore] round-trips. Its `DataStore` is a process-wide singleton (the
 * `preferencesDataStore` delegate caches one instance), so each test clears it first rather than
 * assuming it starts empty — otherwise the suite would depend on what ran before it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DraftStoreTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store: DraftStore = DataStoreDraftStore(context)

    @Test
    fun `a saved draft is read back exactly, trailing space included`() = runTest {
        store.clear()

        store.save("remind me about ")

        assertEquals("remind me about ", store.read())
    }

    @Test
    fun `saving an empty draft removes the saved one`() = runTest {
        store.clear()
        store.save("remind me")

        store.save("")

        assertEquals("", store.read())
    }

    @Test
    fun `clear removes the saved draft`() = runTest {
        store.save("remind me")

        store.clear()

        assertEquals("", store.read())
    }
}
