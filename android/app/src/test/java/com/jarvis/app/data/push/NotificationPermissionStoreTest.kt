package com.jarvis.app.data.push

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [DataStoreNotificationPermissionStore] — the once-per-install flag the `POST_NOTIFICATIONS`
 * ask persists so a decline is never re-offered. Its own backing `DataStore` is a process-wide
 * singleton (see [NotifiedCursorStoreTest]'s own note), so this only asserts the write survives
 * a read-back, not a fresh-install `false` — a hardcoded starting value would make this
 * order-dependent on whatever ran earlier in the same test process.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationPermissionStoreTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store: NotificationPermissionStore = DataStoreNotificationPermissionStore(context)

    @Test
    fun `markAsked is read back by wasAsked`() = runTest {
        store.markAsked()

        assertTrue(store.wasAsked())
    }
}
