package com.jarvis.app.messaging

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The shade's Mark-read button: [messageIdFromIntent]'s own extraction, and
 * [markReadAndCancelConversation] wiring [MessageCache.markRead] and [Notifier.cancelConversation]
 * together against a real cache and a real [Notifier]. What `onReceive` itself does — the
 * [android.content.BroadcastReceiver.goAsync] plumbing, the cast to
 * [com.jarvis.app.JarvisApplication] — is exactly the sliver
 * [com.jarvis.app.messaging.JarvisMessagingService.onMessageReceived] leaves untested for the same
 * reason: a live broadcast dispatch buys nothing a direct call to the extracted logic doesn't.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationActionReceiverTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService(NotificationManager::class.java)

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var notifier: Notifier

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java).allowMainThreadQueries().build()
        cache = RoomMessageCache(db, cacheDir = { context.cacheDir })
        notifier = Notifier(context = context, messageCache = cache, chatForeground = { false })
    }

    @After
    fun tearDown() {
        db.close()
    }

    private var nextId = 1

    private suspend fun assistantMessage(text: String = "hello"): Message {
        val message = Message(id = nextId++, role = Role.ASSISTANT, createdAt = "2026-07-11T12:00:00Z", text = text)
        cache.merge(listOf(message))
        return message
    }

    // --- messageIdFromIntent ---

    @Test
    fun `the message id rides the intent's own extra`() {
        val intent = Intent(ACTION_MARK_READ).putExtra(EXTRA_MESSAGE_ID, 7)
        assertEquals(7, messageIdFromIntent(intent))
    }

    @Test
    fun `a broadcast with no message id extra answers null, not a made-up id`() {
        assertEquals(null, messageIdFromIntent(Intent(ACTION_MARK_READ)))
    }

    // --- markReadAndCancelConversation, end to end against a real cache and a real Notifier ---

    @Test
    fun `marking read advances the cursor and cancels the whole card`() = runTest {
        val message = assistantMessage()
        notifier.notifyConversation()
        assertNotNull(shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID))

        markReadAndCancelConversation(cache, notifier, message.id)

        assertNull(shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID))
        assertEquals(message.id, cache.lastReadId())
    }

    @Test
    fun `a stale action for an older id never rewinds the cursor already advanced by a newer one`() = runTest {
        markReadAndCancelConversation(cache, notifier, id = 5)
        markReadAndCancelConversation(cache, notifier, id = 3)

        assertEquals(5, cache.lastReadId())
    }
}
