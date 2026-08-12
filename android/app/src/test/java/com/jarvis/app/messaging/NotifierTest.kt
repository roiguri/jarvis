package com.jarvis.app.messaging

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.text.Spanned
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * [Notifier] — the notification a synced assistant message becomes: [MESSAGES_CHANNEL_ID],
 * created idempotently; [NotificationBody.forMessage]'s title/body wired through
 * [android.app.Notification.Builder]; [MESSAGES_GROUP_KEY] grouping via a shared group key the OS
 * bundles on its own (`minSdk` 29, no explicit summary); suppressed entirely while the chat is
 * foreground. The synth/plain-
 * text content itself is [NotificationBody]'s and
 * [com.jarvis.app.ui.richtext.markdownToPlainText]'s own job — pinned here only enough to
 * confirm [Notifier] actually wires them in.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotifierTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService(NotificationManager::class.java)

    private fun notifier(
        imageFetcher: AttachmentImageFetcher = AttachmentImageFetcher { null },
        baseUrl: String? = "https://hub.example",
        chatForeground: Boolean = false,
    ) = Notifier(
        context = context,
        imageFetcher = imageFetcher,
        baseUrlProvider = { baseUrl },
        chatForeground = { chatForeground },
    )

    private fun assistantMessage(
        id: Int = 1,
        text: String = "",
        attachments: List<Attachment> = emptyList(),
    ) = Message(id = id, role = Role.ASSISTANT, createdAt = "2026-07-11T12:00:00Z", text = text, attachments = attachments)

    // --- The channel + the basic post ---

    @Test
    fun `posting a message creates the messages channel at default importance`() = runTest {
        notifier().notify(assistantMessage(text = "hello"))

        val channel = manager.getNotificationChannel(MESSAGES_CHANNEL_ID)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
    }

    @Test
    fun `a text message posts with no title, and its markdown syntax is gone from the shown text`() = runTest {
        notifier().notify(assistantMessage(id = 42, text = "**bold** plan"))

        val notification = shadowOf(manager).getNotification(42)
        assertNotNull(notification)
        assertNull(notification.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals("bold plan", notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test
    fun `a text message's markdown emphasis is stripped to plain text in both the collapsed and expanded body`() = runTest {
        notifier().notify(assistantMessage(id = 42, text = "**bold** plan"))

        val extras = shadowOf(manager).getNotification(42).extras
        val collapsed = extras.getCharSequence(Notification.EXTRA_TEXT)
        val expanded = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
        assertEquals("bold plan", collapsed.toString())
        assertEquals("bold plan", expanded.toString())
        assertFalse("collapsed body must not carry a span — the target device does not render one", collapsed is Spanned)
        assertFalse("expanded body must not carry a span — the target device does not render one", expanded is Spanned)
    }

    @Test
    fun `a blank-text message with no attachment or block is skipped — nothing posted, no channel forced`() = runTest {
        notifier().notify(assistantMessage(id = 7, text = "   "))

        assertNull(shadowOf(manager).getNotification(7))
        assertNull(manager.getNotificationChannel(MESSAGES_CHANNEL_ID))
    }

    @Test
    fun `a text-less image message posts the synthesised Photo body`() = runTest {
        val image = Attachment(id = "i1", kind = "image", mimeType = "image/jpeg", size = 1)
        notifier().notify(assistantMessage(id = 9, attachments = listOf(image)))

        val notification = shadowOf(manager).getNotification(9)
        assertEquals("📷 Photo", notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test
    fun `each message posts under its own hub id, so two messages never collide`() = runTest {
        val notifier = notifier()
        notifier.notify(assistantMessage(id = 1, text = "first"))
        notifier.notify(assistantMessage(id = 2, text = "second"))

        assertNotNull(shadowOf(manager).getNotification(1))
        assertNotNull(shadowOf(manager).getNotification(2))
    }

    // --- BigPictureStyle ---

    @Test
    fun `an image message whose bitmap fetch succeeds attaches a BigPictureStyle picture`() = runTest {
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val image = Attachment(id = "i1", kind = "image", mimeType = "image/jpeg", size = 1)
        notifier(imageFetcher = AttachmentImageFetcher { bitmap }).notify(assistantMessage(id = 11, attachments = listOf(image)))

        val notification = shadowOf(manager).getNotification(11)
        assertNotNull(notification.extras.getParcelable(Notification.EXTRA_PICTURE, Bitmap::class.java))
    }

    @Test
    fun `an image message whose bitmap fetch returns nothing falls back to the plain body, still posts`() = runTest {
        val image = Attachment(id = "i1", kind = "image", mimeType = "image/jpeg", size = 1)
        notifier(imageFetcher = AttachmentImageFetcher { null }).notify(assistantMessage(id = 12, attachments = listOf(image)))

        val notification = shadowOf(manager).getNotification(12)
        assertNull(notification.extras.getParcelable(Notification.EXTRA_PICTURE, Bitmap::class.java))
        assertEquals("📷 Photo", notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test
    fun `an image message with no active session never attempts a fetch, still posts the plain body`() = runTest {
        val image = Attachment(id = "i1", kind = "image", mimeType = "image/jpeg", size = 1)
        var fetchCalled = false
        notifier(imageFetcher = AttachmentImageFetcher { fetchCalled = true; null }, baseUrl = null)
            .notify(assistantMessage(id = 13, attachments = listOf(image)))

        assertFalse(fetchCalled)
        assertNotNull(shadowOf(manager).getNotification(13))
    }

    // --- Large icon (collapsed indicator for a captioned/plain image) ---

    @Test
    fun `an image message whose bitmap fetch succeeds sets the large icon to that same bitmap`() = runTest {
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val image = Attachment(id = "i1", kind = "image", mimeType = "image/jpeg", size = 1)
        notifier(imageFetcher = AttachmentImageFetcher { bitmap })
            .notify(assistantMessage(id = 14, text = "**caption**", attachments = listOf(image)))

        val notification = shadowOf(manager).getNotification(14)
        assertNotNull(notification.getLargeIcon())
    }

    @Test
    fun `an image message whose bitmap fetch fails posts with no large icon, same as today`() = runTest {
        val image = Attachment(id = "i1", kind = "image", mimeType = "image/jpeg", size = 1)
        notifier(imageFetcher = AttachmentImageFetcher { null })
            .notify(assistantMessage(id = 15, attachments = listOf(image)))

        val notification = shadowOf(manager).getNotification(15)
        assertNull(notification.getLargeIcon())
    }

    @Test
    fun `a plain text message never gets a large icon — no image, no redundant robot mark`() = runTest {
        notifier().notify(assistantMessage(id = 16, text = "hello"))

        val notification = shadowOf(manager).getNotification(16)
        assertNull(notification.getLargeIcon())
    }

    // --- Grouping ---

    @Test
    fun `every child notification shares the same group key`() = runTest {
        notifier().notify(assistantMessage(id = 1, text = "first"))

        val notification = shadowOf(manager).getNotification(1)
        assertEquals(MESSAGES_GROUP_KEY, notification.group)
    }

    @Test
    fun `no explicit group summary is posted — the shared group key bundles on its own`() = runTest {
        val notifier = notifier()
        notifier.notify(assistantMessage(id = 1, text = "one"))
        notifier.notify(assistantMessage(id = 2, text = "two"))
        notifier.notify(assistantMessage(id = 3, text = "three"))

        // Only the three children; nothing carries FLAG_GROUP_SUMMARY. On `minSdk` 29 the OS
        // collapses a shared group with no summary node of our own — one would be dead weight.
        val posted = shadowOf(manager).allNotifications
        assertEquals(3, posted.size)
        assertTrue(posted.none { (it.flags and Notification.FLAG_GROUP_SUMMARY) != 0 })
    }

    // --- The tap payload ---

    @Test
    fun `the content intent carries the notification-tap extra, so a tap routes to Chat rather than resuming whatever was on top`() = runTest {
        notifier().notify(assistantMessage(id = 40, text = "hello"))

        val notification = shadowOf(manager).getNotification(40)
        val savedIntent = shadowOf(notification.contentIntent).savedIntent
        assertTrue(savedIntent.getBooleanExtra(EXTRA_NOTIFICATION_TAP, false))
    }

    // --- Suppression ---

    @Test
    fun `nothing posts while the chat is foreground, no channel forced into existence`() = runTest {
        notifier(chatForeground = true).notify(assistantMessage(id = 20, text = "hello"))

        assertNull(shadowOf(manager).getNotification(20))
        assertNull(manager.getNotificationChannel(MESSAGES_CHANNEL_ID))
    }

    @Test
    fun `the chat foregrounding during the image fetch drops the post instead of letting it land after`() = runTest {
        // The chat is background when notify() starts (the early check passes), but foregrounds
        // partway through fetchBigPicture's own await — the same window a real cancelAll() can
        // fire in. Flipping chatForeground from inside the fetch call stands in for that race.
        var foreground = false
        val notifier = Notifier(
            context = context,
            imageFetcher = AttachmentImageFetcher {
                foreground = true
                null
            },
            baseUrlProvider = { "https://hub.example" },
            chatForeground = { foreground },
        )
        val image = Attachment(id = "i1", kind = "image", mimeType = "image/jpeg", size = 1)

        notifier.notify(assistantMessage(id = 30, attachments = listOf(image)))

        assertNull(shadowOf(manager).getNotification(30))
    }

    @Test
    fun `cancelAll clears every posted notification`() = runTest {
        val notifier = notifier()
        notifier.notify(assistantMessage(id = 1, text = "one"))
        assertNotNull(shadowOf(manager).getNotification(1))

        notifier.cancelAll()

        assertNull(shadowOf(manager).getNotification(1))
    }
}
