package com.jarvis.app.messaging

import android.os.Build
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [shouldAskNotificationPermission] — the once-per-install gate: ask only when the permission
 * exists (API 33+), is not already granted, and has not already been asked this install.
 */
class NotificationPermissionTest {

    private val below33 = Build.VERSION_CODES.TIRAMISU - 1

    @Test
    fun `asks on API 33+ when not granted and not already asked`() {
        assertTrue(shouldAskNotificationPermission(sdkInt = Build.VERSION_CODES.TIRAMISU, granted = false, alreadyAsked = false))
    }

    @Test
    fun `does not ask when already granted`() {
        assertFalse(shouldAskNotificationPermission(sdkInt = Build.VERSION_CODES.TIRAMISU, granted = true, alreadyAsked = false))
    }

    @Test
    fun `does not ask when already asked this install`() {
        assertFalse(shouldAskNotificationPermission(sdkInt = Build.VERSION_CODES.TIRAMISU, granted = false, alreadyAsked = true))
    }

    @Test
    fun `does not ask below API 33 — the permission does not exist yet`() {
        assertFalse(shouldAskNotificationPermission(sdkInt = below33, granted = false, alreadyAsked = false))
    }

    @Test
    fun `below API 33 stays a no-op even if granted and already-asked also say no`() {
        assertFalse(shouldAskNotificationPermission(sdkInt = below33, granted = true, alreadyAsked = true))
    }
}
