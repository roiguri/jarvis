package com.jarvis.app.ui.settings

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationSettingsTest {

    @Test
    fun `opens the app notification settings for the given package`() {
        val intent = appNotificationSettingsIntent("com.jarvis.app.debug")

        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, intent.action)
        assertEquals("com.jarvis.app.debug", intent.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }
}
