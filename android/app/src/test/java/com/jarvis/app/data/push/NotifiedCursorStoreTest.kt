package com.jarvis.app.data.push

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [DataStoreNotifiedCursorStore] — the persisted cursor a closed-app tickle advances. Its own
 * backing `DataStore` is a process-wide singleton (the `preferencesDataStore` delegate caches
 * one instance), so these baseline every assertion off whatever [NotifiedCursorStore.lastNotifiedId]
 * already reads rather than assuming a fresh 0 — a hardcoded starting value would make this
 * suite order-dependent on whatever ran earlier in the same test process.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotifiedCursorStoreTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store: NotifiedCursorStore = DataStoreNotifiedCursorStore(context)

    @Test
    fun `markNotified is read back by lastNotifiedId`() = runTest {
        val next = store.lastNotifiedId() + 10

        store.markNotified(next)

        assertEquals(next, store.lastNotifiedId())
    }

    @Test
    fun `an out-of-order lower id never rewinds the cursor`() = runTest {
        val high = store.lastNotifiedId() + 100
        store.markNotified(high)

        store.markNotified(high - 50) // a stale tickle's callback, landing after a newer one

        assertEquals(high, store.lastNotifiedId())
    }

    @Test
    fun `a genuinely higher id still advances after a rewind attempt`() = runTest {
        val high = store.lastNotifiedId() + 100
        store.markNotified(high)
        store.markNotified(high - 50) // ignored, per the test above

        store.markNotified(high + 1)

        assertEquals(high + 1, store.lastNotifiedId())
    }

    @Test
    fun `reset drops the cursor back to unset`() = runTest {
        store.markNotified(store.lastNotifiedId() + 100)

        store.reset()

        assertEquals(0, store.lastNotifiedId())
    }

    @Test
    fun `a lower id is honoured again once reset has run`() = runTest {
        // Without a reset, this is exactly `markNotified`'s guard rejecting a stale rewind
        // (the test above) — reset is what makes a lower id legitimate again, for a new world
        // where the old ceiling no longer means anything.
        store.markNotified(store.lastNotifiedId() + 100)
        store.reset()

        store.markNotified(1)

        assertEquals(1, store.lastNotifiedId())
    }
}
