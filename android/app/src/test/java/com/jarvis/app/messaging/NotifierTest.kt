package com.jarvis.app.messaging

import android.app.Notification
import android.app.NotificationManager
import android.app.Person
import android.content.Context
import android.content.pm.ShortcutManager
import android.net.Uri
import android.os.Parcelable
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * [Notifier] — the conversation card a rebuild becomes: [MESSAGES_CHANNEL_ID] and
 * [CONVERSATION_SHORTCUT_ID], both ensured idempotently; [NotificationBody.lineFor]'s lines
 * wired through [Notification.MessagingStyle]; [MESSAGES_GROUP_KEY] carried by the one card
 * that ever posts; suppressed entirely while the chat is foreground; [Notifier.captureUnread]'s
 * own atomic snapshot and [Notifier.repostAfterReply]'s repost built from it, never a fresh
 * Room read. Backed by a real, in-memory Room database via [RoomMessageCache] rather than a fake — the query is [Notifier]'s
 * own material now (`push.md` §14), and [com.jarvis.app.data.cache.MessageCacheTest] already
 * proves the DAO on its own; this file only has to prove [Notifier] reads it correctly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotifierTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java).allowMainThreadQueries().build()
        cache = RoomMessageCache(db, cacheDir = { context.cacheDir })
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun notifier(chatForeground: Boolean = false, imageResolver: ConversationImageResolver = ConversationImageResolver { null }) =
        Notifier(context = context, messageCache = cache, chatForeground = { chatForeground }, imageResolver = imageResolver)

    private var nextId = 1

    /** Merges one unread assistant message straight into [cache] — every row [Notifier] itself
     * reads is a synced, unread one, the same shape a real tickle's sync leaves behind. */
    private suspend fun assistantMessage(text: String = "", attachments: List<Attachment> = emptyList()): Message {
        val message = Message(
            id = nextId++,
            role = Role.ASSISTANT,
            createdAt = "2026-07-11T12:00:00Z",
            text = text,
            attachments = attachments,
        )
        cache.merge(listOf(message))
        return message
    }

    private fun Notification.messagingLines(): List<CharSequence> {
        val array = extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java) ?: return emptyList()
        return Notification.MessagingStyle.Message.getMessagesFromBundleArray(array).map { it.text }
    }

    private fun Notification.messagingSenderNames(): List<String?> {
        val array = extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java) ?: return emptyList()
        return Notification.MessagingStyle.Message.getMessagesFromBundleArray(array).map { it.senderPerson?.name?.toString() }
    }

    // --- The channel + the shortcut + the basic post ---

    @Test
    fun `posting creates the messages channel at default importance`() = runTest {
        assistantMessage(text = "hello")

        notifier().notifyConversation()

        val channel = manager.getNotificationChannel(MESSAGES_CHANNEL_ID)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
    }

    @Test
    fun `posting pushes the conversation's shortcut, short-labelled Jarvis`() = runTest {
        assistantMessage(text = "hello")

        notifier().notifyConversation()

        val shortcutManager = context.getSystemService(ShortcutManager::class.java)
        val shortcut = shortcutManager.dynamicShortcuts.single { it.id == CONVERSATION_SHORTCUT_ID }
        assertEquals("Jarvis", shortcut.shortLabel.toString())
    }

    @Test
    fun `the card carries the conversation shortcut id`() = runTest {
        assistantMessage(text = "hello")

        notifier().notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(CONVERSATION_SHORTCUT_ID, notification.shortcutId)
    }

    @Test
    fun `a text message posts as one line, its markdown syntax reduced to plain text`() = runTest {
        assistantMessage(text = "**bold** plan")

        notifier().notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(listOf("bold plan"), notification.messagingLines())
    }

    @Test
    fun `nothing unread posts nothing, no channel or shortcut forced into existence`() = runTest {
        notifier().notifyConversation()

        assertNull(shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID))
        assertNull(manager.getNotificationChannel(MESSAGES_CHANNEL_ID))
    }

    @Test
    fun `unread rows that are all content-less post nothing`() = runTest {
        assistantMessage(text = "   ")

        notifier().notifyConversation()

        assertNull(shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID))
    }

    @Test
    fun `a text-less image message posts the synthesised Photo line`() = runTest {
        val image = Attachment(id = "i1", kind = "image", mimeType = "image/jpeg", size = 1)
        assistantMessage(attachments = listOf(image))

        notifier().notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(listOf("📷 Photo"), notification.messagingLines())
    }

    // --- The card's own inline picture ---

    private fun Notification.messagingDataUris(): List<Uri?> {
        val array = extras.getParcelableArray(Notification.EXTRA_MESSAGES, Parcelable::class.java) ?: return emptyList()
        return Notification.MessagingStyle.Message.getMessagesFromBundleArray(array).map { it.dataUri }
    }

    @Test
    fun `an image message resolved to a uri carries it on the line as its picture`() = runTest {
        val image = Attachment(id = "i1", kind = "image", mimeType = "image/jpeg", size = 1)
        assistantMessage(attachments = listOf(image))
        val resolvedUri = Uri.parse("content://com.jarvis.app.fileprovider/attachment_files/i1/photo.jpg")

        notifier(imageResolver = ConversationImageResolver { resolvedUri }).notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        // Both are set on the Message: the platform draws the picture in place of the text where
        // the URI resolves (observed on device), so the line is what this same message renders as
        // when there is no picture — which is why the text must still be right here.
        assertEquals(listOf("📷 Photo"), notification.messagingLines())
        assertEquals(listOf(resolvedUri), notification.messagingDataUris())
    }

    @Test
    fun `an image whose resolver comes back empty still posts its Photo line, and the rest of the card`() = runTest {
        val image = Attachment(id = "i1", kind = "image", mimeType = "image/jpeg", size = 1)
        assistantMessage(attachments = listOf(image))
        assistantMessage(text = "and a second line")

        // A null resolver stands in for every fallback path (no session, a slow or failed fetch,
        // a failed write) — Notifier reacts to all of them the same way, so one fake covers them.
        notifier(imageResolver = ConversationImageResolver { null }).notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(listOf("📷 Photo", "and a second line"), notification.messagingLines())
        assertEquals(listOf<Uri?>(null, null), notification.messagingDataUris())
    }

    @Test
    fun `a message with 2 or more images asks the resolver nothing, since that line already folds to a summary`() = runTest {
        val images = listOf(
            Attachment(id = "i1", kind = "image", mimeType = "image/jpeg", size = 1),
            Attachment(id = "i2", kind = "image", mimeType = "image/jpeg", size = 1),
        )
        assistantMessage(attachments = images)

        val notifier = notifier(imageResolver = ConversationImageResolver { error("must not be asked for a multi-image line") })
        notifier.notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(listOf("📷 2 photos"), notification.messagingLines())
    }

    @Test
    fun `a captioned image asks the resolver nothing, since text already wins the line`() = runTest {
        val image = Attachment(id = "i1", kind = "image", mimeType = "image/jpeg", size = 1)
        assistantMessage(text = "look at this", attachments = listOf(image))

        val notifier = notifier(imageResolver = ConversationImageResolver { error("must not be asked when text already owns the line") })
        notifier.notifyConversation()

        // Marked, not pictured: the caption keeps the line, and the mark is what stops the card
        // reading as though no photo had arrived at all.
        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(listOf("📷 look at this"), notification.messagingLines())
    }

    // --- One card, rebuilt, never stacked ---

    @Test
    fun `several unread messages become lines on the one card, oldest first`() = runTest {
        assistantMessage(text = "first")
        assistantMessage(text = "second")
        assistantMessage(text = "third")

        notifier().notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(listOf("first", "second", "third"), notification.messagingLines())
    }

    @Test
    fun `a message with nothing to say contributes no line, the rest of the batch still shows`() = runTest {
        assistantMessage(text = "first")
        assistantMessage(text = "   ")
        assistantMessage(text = "third")

        notifier().notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(listOf("first", "third"), notification.messagingLines())
    }

    @Test
    fun `a later rebuild replaces the same card's lines instead of stacking a new one`() = runTest {
        assistantMessage(text = "first")
        val notifier = notifier()
        notifier.notifyConversation()

        assistantMessage(text = "second")
        notifier.notifyConversation()

        assertEquals(1, shadowOf(manager).allNotifications.size)
        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(listOf("first", "second"), notification.messagingLines())
    }

    // --- The display cap and its stated overflow ---

    @Test
    fun `a run past 8 unread shows exactly 8 lines, newest, plus the true unread count`() = runTest {
        repeat(10) { assistantMessage(text = "m${it + 1}") }

        notifier().notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals((3..10).map { "m$it" }, notification.messagingLines())
        assertEquals("10 unread", notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT).toString())
    }

    @Test
    fun `8 or fewer unread carries no subtext`() = runTest {
        repeat(8) { assistantMessage(text = "m${it + 1}") }

        notifier().notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertNull(notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
    }

    // --- The Mark-read action ---

    @Test
    fun `the card's Mark-read action carries the newest unread id past the display cap`() = runTest {
        repeat(10) { assistantMessage(text = "m${it + 1}") }

        notifier().notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        val action = notification.actions.first { it.title == "Mark read" }
        val savedIntent = shadowOf(action.actionIntent).savedIntent
        assertEquals(10, savedIntent.getIntExtra(EXTRA_MESSAGE_ID, -1))
    }

    @Test
    fun `a newest message with nothing to show still sets the Mark-read id`() = runTest {
        repeat(8) { assistantMessage(text = "m${it + 1}") }
        // Nothing to render: no text, no attachment, no block — `lineFor` returns null, so this
        // message never becomes a line. It is still unread, so marking read must advance past it;
        // deriving the id from the drawn lines instead would strand it as permanently unread.
        assistantMessage(text = "")

        notifier().notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(listOf("m1", "m2", "m3", "m4", "m5", "m6", "m7", "m8"), notification.messagingLines())
        val action = notification.actions.first { it.title == "Mark read" }
        val savedIntent = shadowOf(action.actionIntent).savedIntent
        assertEquals(9, savedIntent.getIntExtra(EXTRA_MESSAGE_ID, -1))
    }

    // --- The Reply action ---

    @Test
    fun `the card also carries a Reply action wired to a RemoteInput`() = runTest {
        assistantMessage(text = "hello")

        notifier().notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        val action = notification.actions.first { it.title == "Reply" }
        assertEquals(1, action.remoteInputs?.size)
        assertEquals(KEY_REPLY_TEXT, action.remoteInputs!!.single().resultKey)
    }

    @Test
    fun `the Reply action's PendingIntent is mutable so RemoteInput can fill it in, unlike Mark-read's`() = runTest {
        assistantMessage(text = "hello")

        notifier().notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertFalse(shadowOf(notification.actions.first { it.title == "Reply" }.actionIntent).isImmutable)
        assertTrue(shadowOf(notification.actions.first { it.title == "Mark read" }.actionIntent).isImmutable)
    }

    // --- captureUnread — the atomic snapshot behind both a rebuild and a shade reply ---

    @Test
    fun `captureUnread returns no newest id when nothing is unread`() = runTest {
        val snapshot = notifier().captureUnread()

        assertEquals(emptyList<Pair<Message, CharSequence>>(), snapshot.displayed)
        assertNull(snapshot.newestUnreadId)
    }

    @Test
    fun `captureUnread's newest id survives a content-less newest message even with nothing to display`() = runTest {
        val message = assistantMessage(text = "")

        val snapshot = notifier().captureUnread()

        assertEquals(emptyList<Pair<Message, CharSequence>>(), snapshot.displayed)
        assertEquals(message.id, snapshot.newestUnreadId)
    }

    // --- repostAfterReply — the shade reply's own repost, never a fresh Room read ---

    @Test
    fun `a reply repost is suppressed once the chat is foreground`() = runTest {
        assistantMessage(text = "hello")
        // Captured while the chat was still away — the send and the cursor write both suspend
        // after this, and the chat foregrounding during them has already cleared the shade.
        val captured = notifier(chatForeground = false).captureUnread()

        notifier(chatForeground = true).repostAfterReply(captured, "sure")

        assertNull(shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID))
    }

    @Test
    fun `a reply repost is never cancelled and appends the reply as the reader's own line`() = runTest {
        assistantMessage(text = "hello")
        val notifier = notifier()
        val captured = notifier.captureUnread()

        notifier.repostAfterReply(captured, "sure, go ahead")

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertNotNull(notification)
        assertEquals(listOf("hello", "sure, go ahead"), notification.messagingLines())
        assertEquals(listOf("Jarvis", "You"), notification.messagingSenderNames())
    }

    @Test
    fun `a reply repost sets onlyAlertOnce so the user's own reply doesn't re-buzz them`() = runTest {
        assistantMessage(text = "hello")
        val notifier = notifier()
        val captured = notifier.captureUnread()

        notifier.repostAfterReply(captured, "sure")

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertTrue((notification.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)
    }

    @Test
    fun `a reply repost keeps a picture the card was already showing`() = runTest {
        val image = Attachment(id = "i1", kind = "image", mimeType = "image/jpeg", size = 1)
        assistantMessage(attachments = listOf(image))
        val resolvedUri = Uri.parse("content://com.jarvis.app.fileprovider/attachment_files/i1/photo.jpg")
        val notifier = notifier(imageResolver = ConversationImageResolver { resolvedUri })
        val captured = notifier.captureUnread()

        notifier.repostAfterReply(captured, "nice one")

        // Answering a message must not change how it renders — a photo that drew before the reply
        // still draws after it, rather than falling back to its text line.
        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(listOf("📷 Photo", "nice one"), notification.messagingLines())
        assertEquals(listOf(resolvedUri, null), notification.messagingDataUris())
    }

    @Test
    fun `a reply repost offers no Mark-read action, since answering already read the thread`() = runTest {
        assistantMessage(text = "hello")
        val notifier = notifier()
        val captured = notifier.captureUnread()

        notifier.repostAfterReply(captured, "sure")

        // Reply still works from the reposted card; Mark read would claim something is unread
        // when the reply just read it, and would carry an already-applied id besides.
        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(listOf("Reply"), notification.actions.map { it.title.toString() })
    }

    @Test
    fun `a reply repost with nothing captured still posts just the reply, with no Mark-read action`() = runTest {
        val notifier = notifier()
        val captured = notifier.captureUnread()

        notifier.repostAfterReply(captured, "hi")

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(listOf("hi"), notification.messagingLines())
        assertTrue(notification.actions.none { it.title == "Mark read" })
    }

    // --- Persons ---

    @Test
    fun `every line is sent by a fixed Jarvis Person, and the style's own user is the reader`() = runTest {
        assistantMessage(text = "hello")

        notifier().notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(listOf("Jarvis"), notification.messagingSenderNames())
        val reader = notification.extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON, Person::class.java)
        assertEquals("You", reader?.name)
    }

    // --- Grouping ---

    @Test
    fun `the card carries the shared group key`() = runTest {
        assistantMessage(text = "hello")

        notifier().notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        assertEquals(MESSAGES_GROUP_KEY, notification.group)
    }

    // --- The tap payload ---

    @Test
    fun `the content intent carries the notification-tap extra, so a tap routes to Chat`() = runTest {
        assistantMessage(text = "hello")

        notifier().notifyConversation()

        val notification = shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID)
        val savedIntent = shadowOf(notification.contentIntent).savedIntent
        assertTrue(savedIntent.getBooleanExtra(EXTRA_NOTIFICATION_TAP, false))
    }

    // --- Suppression ---

    @Test
    fun `nothing posts while the chat is foreground, no channel or shortcut forced`() = runTest {
        assistantMessage(text = "hello")

        notifier(chatForeground = true).notifyConversation()

        assertNull(shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID))
        assertNull(manager.getNotificationChannel(MESSAGES_CHANNEL_ID))
    }

    @Test
    fun `the chat foregrounding between the two checks drops the post instead of letting it land after`() = runTest {
        // The first check (before the Room reads) passes; the second (right before manager.notify)
        // catches a cancelAll() that fired in between — the same race the old per-message post's
        // own image-fetch await used to open, now opened by the Room read itself.
        assistantMessage(text = "hello")
        var calls = 0
        val notifier = Notifier(
            context = context,
            messageCache = cache,
            chatForeground = { calls++ > 0 },
            imageResolver = ConversationImageResolver { null },
        )

        notifier.notifyConversation()

        assertNull(shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID))
    }

    @Test
    fun `cancelAll clears the posted card`() = runTest {
        assistantMessage(text = "hello")
        val notifier = notifier()
        notifier.notifyConversation()
        assertNotNull(shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID))

        notifier.cancelAll()

        assertNull(shadowOf(manager).getNotification(CONVERSATION_NOTIFICATION_ID))
    }
}
