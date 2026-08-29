package com.jarvis.app.messaging

import android.app.NotificationManager
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.cache.SendState
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.outbox.MessageSubmitter
import com.jarvis.app.data.outbox.Outbox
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
 * The shade's Mark-read and Reply buttons: [messageIdFromIntent]/[replyTextFromIntent]'s own
 * extraction, [markReadAndCancelConversation] wiring [MessageCache.markRead] and
 * [Notifier.cancelConversation] together, and [replyFromShade] wiring [MessageSubmitter],
 * [MessageCache.markRead] and [Notifier.repostAfterReply] together — all against a real cache, a
 * real [Notifier] and (for the reply) a real [MessageSubmitter]. What `onReceive` itself does —
 * the [android.content.BroadcastReceiver.goAsync] plumbing, the cast to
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
    private lateinit var workManager: WorkManager
    private lateinit var submitter: MessageSubmitter

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java).allowMainThreadQueries().build()
        cache = RoomMessageCache(db, cacheDir = { context.cacheDir })
        notifier = Notifier(
            context = context,
            messageCache = cache,
            chatForeground = { false },
            imageResolver = ConversationImageResolver { null },
        )
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        workManager = WorkManager.getInstance(context)
        submitter = MessageSubmitter(cache, Outbox(workManager))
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

    /** A broadcast carrying a `RemoteInput` result the same way the system fills one in after
     * the user types into the shade's Reply field — `null` builds one with no result at all,
     * simulating a broadcast this receiver was never the intended target of. */
    private fun intentWithReply(text: CharSequence?): Intent {
        val intent = Intent(ACTION_REPLY)
        if (text != null) {
            val remoteInput = RemoteInput.Builder(KEY_REPLY_TEXT).build()
            val results = Bundle().apply { putCharSequence(KEY_REPLY_TEXT, text) }
            RemoteInput.addResultsToIntent(arrayOf(remoteInput), intent, results)
        }
        return intent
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

    // --- replyTextFromIntent ---

    @Test
    fun `the reply text rides the intent's own RemoteInput result`() {
        val intent = intentWithReply("sure, go ahead")
        assertEquals("sure, go ahead", replyTextFromIntent(intent))
    }

    @Test
    fun `a broadcast with no RemoteInput result answers null, not a made-up reply`() {
        assertEquals(null, replyTextFromIntent(Intent(ACTION_REPLY)))
    }

    @Test
    fun `a blank reply answers null, the same guard the composer's own send button applies`() {
        val intent = intentWithReply("   ")
        assertEquals(null, replyTextFromIntent(intent))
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

    // --- replyFromShade, end to end against a real cache, a real Notifier and a real MessageSubmitter ---

    @Test
    fun `a reply stages and enqueues through the same seam the composer sends through`() = runTest {
        assistantMessage()

        replyFromShade(cache, notifier, submitter, "sure, go ahead")

        val row = db.messages().all().single { it.text == "sure, go ahead" }
        assertEquals(SendState.QUEUED.name, row.sendState)
    }

    @Test
    fun `a reply marks read to the true newest unread id, the same id decision 8 uses for Mark read`() = runTest {
        val message = assistantMessage()

        replyFromShade(cache, notifier, submitter, "sure")

        assertEquals(message.id, cache.lastReadId())
    }

    @Test
    fun `a reply marks read past a newest message that never earned a line`() = runTest {
        assistantMessage(text = "hello")
        // Nothing to render, so it never becomes a line on the card — but it is still unread, and
        // a reply that advanced only as far as the newest DRAWN line would strand it as unread
        // forever, invisible and unreachable by either action.
        val invisible = assistantMessage(text = "")

        replyFromShade(cache, notifier, submitter, "sure")

        assertEquals(invisible.id, cache.lastReadId())
    }

    @Test
    fun `a reply reposts the card rather than cancelling it, so a second reply still works`() = runTest {
        assistantMessage()
        notifier.notifyConversation()

        replyFromShade(cache, notifier, submitter, "sure")

        assertNotNull(shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID))
    }

    @Test
    fun `a reply with nothing unread still sends and reposts, without advancing a cursor that has nowhere to go`() = runTest {
        replyFromShade(cache, notifier, submitter, "hi")

        assertNotNull(shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID))
        assertEquals(0, cache.lastReadId())
        assertEquals(1, db.messages().all().size)
    }
}
