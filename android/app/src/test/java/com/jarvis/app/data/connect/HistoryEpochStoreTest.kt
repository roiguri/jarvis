package com.jarvis.app.data.connect

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [DataStoreHistoryEpochStore] — no monotonicity here (unlike
 * [com.jarvis.app.data.push.NotifiedCursorStore]'s cursor): an epoch is a bare identity string,
 * and the latest served value always wins.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HistoryEpochStoreTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store: HistoryEpochStore = DataStoreHistoryEpochStore(context)

    @Test
    fun `store is read back by epoch`() = runTest {
        store.store("a1b2c3")

        assertEquals("a1b2c3", store.epoch())
    }

    @Test
    fun `a later store replaces the earlier value`() = runTest {
        store.store("epoch-old")

        store.store("epoch-new")

        assertEquals("epoch-new", store.epoch())
    }
}
