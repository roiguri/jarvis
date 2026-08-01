package com.jarvis.app.messaging

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * [Notifier] — the plain notification a synced assistant message becomes: the [MESSAGES_CHANNEL_ID]
 * channel, created idempotently, and a body with no title (one sender; the header names it).
 * The body text itself is [com.jarvis.app.ui.richtext.markdownToPlainText]'s own job — pinned
 * here only enough to confirm [Notifier] actually calls it rather than posting raw markdown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotifierTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val notifier = Notifier(context)

    private fun assistantMessage(id: Int = 1, text: String) =
        Message(id = id, role = Role.ASSISTANT, createdAt = "2026-07-11T12:00:00Z", text = text)

    @Test
    fun `posting a message creates the messages channel at default importance`() {
        notifier.notify(assistantMessage(text = "hello"))

        val channel = manager.getNotificationChannel(MESSAGES_CHANNEL_ID)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
    }

    @Test
    fun `a text message posts with no title and its markdown stripped to plain text`() {
        notifier.notify(assistantMessage(id = 42, text = "**bold** plan"))

        val notification = shadowOf(manager).getNotification(42)
        assertNotNull(notification)
        assertNull(notification.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals("bold plan", notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test
    fun `a blank-text message is skipped — nothing posted, no channel forced into existence`() {
        notifier.notify(assistantMessage(id = 7, text = "   "))

        assertNull(shadowOf(manager).getNotification(7))
        assertNull(manager.getNotificationChannel(MESSAGES_CHANNEL_ID))
    }

    @Test
    fun `each message posts under its own hub id, so two messages never collide`() {
        notifier.notify(assistantMessage(id = 1, text = "first"))
        notifier.notify(assistantMessage(id = 2, text = "second"))

        assertNotNull(shadowOf(manager).getNotification(1))
        assertNotNull(shadowOf(manager).getNotification(2))
    }
}
