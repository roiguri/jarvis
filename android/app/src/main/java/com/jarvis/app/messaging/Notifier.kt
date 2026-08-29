package com.jarvis.app.messaging

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import com.jarvis.app.MainActivity
import com.jarvis.app.R
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.model.Message
import com.jarvis.app.ui.chat.parseInstant

/** The one channel every push notification posts to: Jarvis is a single sender, so there is
 * exactly one channel and no per-conversation split — a channel's importance, sound and
 * visibility are the user's own to set in system settings, not this app's to expose in-app.
 * `internal` so [NotifierTest] can read the same id back rather than a copy of it. */
internal const val MESSAGES_CHANNEL_ID = "messages"

/** The one group key every notification this app posts carries — one member today, since there
 * is exactly one card ([CONVERSATION_NOTIFICATION_ID]), invisible for a party of one: the OS
 * bundles a lone group member the same as an ungrouped notification. It stays wired in because
 * it is exactly the mechanism a future per-block card (`push.md` §14) will need to bundle under
 * the conversation card the day one exists — removing it now only to re-add it later would be
 * churn on a zero-cost, zero-visible-effect line. */
internal const val MESSAGES_GROUP_KEY = "messages"

/** Marks a notification's own `contentIntent` as a tap on THIS app's notification, rather than an
 * ordinary launch — what `MainActivity` reads to route to Chat and force its landing at the
 * normal open position (`navigation.md`, ARCH §6c) instead of resuming whatever screen the tap
 * actually restored. Package-qualified so nothing else launching `MainActivity` (a launcher icon
 * tap, a pairing link) could collide with it by accident. Also carried by the conversation
 * shortcut's own intent, so a launcher long-press tap routes the same way a shade tap does. */
internal const val EXTRA_NOTIFICATION_TAP = "com.jarvis.app.NOTIFICATION_TAP"

/** The one id the conversation card ever posts under (`push.md` §14) — a constant, not
 * `message.id`, since there is only ever one card to rebuild rather than N to post. Also the
 * [PendingIntent] request code for the card's own tap: there is only ever one tap target now. */
internal const val CONVERSATION_NOTIFICATION_ID = 1

/** The one long-lived shortcut this app ever pushes. `MessagingStyle` alone renders the
 * bubble-shaped card; the conversation section, bubbles, and conversation-specific system
 * affordances need a valid shortcut wired via `setShortcutId` (`push.md` §14). `internal` so
 * [NotifierTest] can read the same id back rather than a copy of it. */
internal const val CONVERSATION_SHORTCUT_ID = "conversation"

/** How many lines the card ever shows at once (`push.md` §14) — the framework itself may still
 * draw fewer; this exists so a rebuild does not map a long backlog and (from M10.5) fetch images
 * for a card that only ever draws a handful. [com.jarvis.app.data.cache.MessageDao.unreadForNotification]'s
 * own wider fetch is what keeps a run of content-less rows from starving this cap. */
private const val DISPLAY_LIMIT = 8

/**
 * The conversation card: one [Notification.MessagingStyle] notification at
 * [CONVERSATION_NOTIFICATION_ID], rebuilt from Room on every tickle with something new
 * (`push.md` §10, §14) — never from the shade, never from the tickle's own payload. Tapping
 * routes to Chat's own normal open position, wherever the tap actually resumed
 * ([EXTRA_NOTIFICATION_TAP]) — deep-linking straight to the message that fired is deferred
 * (`ARCH` D8).
 */
class Notifier(
    private val context: Context,
    private val messageCache: MessageCache,
    private val chatForeground: () -> Boolean,
) {

    private val manager = context.getSystemService(NotificationManager::class.java)

    /** The reader's own [Person] — [Notification.MessagingStyle]'s own constructor argument. A
     * bare name is enough: nothing in this app names the signed-in user beyond that. Built once,
     * reused across rebuilds, the same as [jarvisPerson]. */
    private val readerPerson = Person.Builder().setName("You").build()

    /** Every Jarvis-authored line's sender. Built once, reused across rebuilds — a second
     * `Person` per rebuild would be a fresh identity for the same sender every time the card
     * reposts. */
    private val jarvisPerson = Person.Builder()
        .setName("Jarvis")
        .setIcon(Icon.createWithResource(context, R.drawable.ic_notification))
        .build()

    /**
     * Creating an already-existing channel is a no-op on every API level this app supports; the
     * existence check only skips re-reading the channel's strings on every call. The
     * conversation's shortcut rides the same call site: pushing it is cheap and idempotent by
     * design — `ShortcutManager.pushDynamicShortcut` exists precisely to be called on every
     * post, refreshing the shortcut's own ranking along with it — so there is no existence check
     * to skip there.
     */
    private fun ensureChannelAndShortcut() {
        if (manager.getNotificationChannel(MESSAGES_CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                MESSAGES_CHANNEL_ID,
                context.getString(R.string.notification_channel_messages_name),
                // Default, not HIGH — a chat message never heads-up over whatever the user is doing.
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.notification_channel_messages_description)
            }
            manager.createNotificationChannel(channel)
        }

        val shortcutManager = context.getSystemService(ShortcutManager::class.java)
        val shortcut = ShortcutInfo.Builder(context, CONVERSATION_SHORTCUT_ID)
            .setLongLived(true)
            .setShortLabel(context.getString(R.string.notification_shortcut_label))
            .setIcon(Icon.createWithResource(context, R.drawable.ic_notification))
            .setPerson(jarvisPerson)
            .setIntent(shortcutIntent())
            .build()
        shortcutManager.pushDynamicShortcut(shortcut)
    }

    /**
     * Rebuilds the conversation card from Room and posts it — replaces one notification per
     * message with one card that accumulates lines, since a message's own hub id no longer
     * names a shade entry to post under (`push.md` §14). [chatForeground] is checked before the
     * Room reads (a suppressed rebuild costs nothing beyond that — no channel or shortcut
     * forced into existence, no query run) and again immediately before the final
     * [manager]`.notify` — a Room read is a suspend hop, and the chat can foreground during it,
     * so only the second check catches a `cancelAll()` that fires mid-rebuild.
     */
    suspend fun notifyConversation() {
        if (!shouldPostNotification(chatForeground())) return

        val unread = messageCache.unreadForNotification()
        val displayed = unread.mapNotNull { message -> NotificationBody.lineFor(message)?.let { message to it } }
            .take(DISPLAY_LIMIT)
            // Oldest-first: MessagingStyle renders messages in the order they were added, and
            // [unread] itself reads newest-first (the direction its own display cap needs).
            .asReversed()
        if (displayed.isEmpty()) return

        // The true newest unread, not the newest DISPLAYED line (`push.md` §12) — a backlog past
        // DISPLAY_LIMIT, or a content-less newest row that never earned a line, must not be
        // silently excluded from what Mark read advances past. [unread] is the same 32-row
        // unfiltered window [displayed] was built from, so this is a plain max over rows already
        // in hand, never a second query.
        val newestUnreadId = unread.maxOf { it.id }

        ensureChannelAndShortcut()

        val style = Notification.MessagingStyle(readerPerson)
        displayed.forEach { (message, line) ->
            style.addMessage(Notification.MessagingStyle.Message(line, message.timestampMillis(), jarvisPerson))
        }

        // The same query behind unreadCountFlow and the jump-FAB badge — never a second,
        // narrower definition of "unread" that the shade and the in-app badge could disagree
        // about (`push.md` §14).
        val totalUnread = messageCache.unreadCount()

        val builder = Notification.Builder(context, MESSAGES_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.notification_accent))
            .setStyle(style)
            .setContentIntent(contentIntent())
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setGroup(MESSAGES_GROUP_KEY)
            .setShortcutId(CONVERSATION_SHORTCUT_ID)
            .addAction(markReadAction(newestUnreadId))
        if (totalUnread > displayed.size) {
            builder.setSubText("$totalUnread unread")
        }

        // Re-checked here, not just at the top — see this method's own doc for why.
        if (!shouldPostNotification(chatForeground())) return

        manager.notify(CONVERSATION_NOTIFICATION_ID, builder.build())
    }

    /**
     * Every notification this app has ever posted, gone — [MESSAGES_CHANNEL_ID]'s own doc is
     * why "every notification this app posted" and "every Jarvis notification" are the same
     * set today. Called once, from the chat's own foreground entry: the live SSE stream is
     * about to (re)deliver everything the shade was showing, so nothing there is worth keeping.
     */
    fun cancelAll() {
        manager.cancelAll()
    }

    /** Mark read's own cancel — [CONVERSATION_NOTIFICATION_ID] only, deliberately narrower than
     * [cancelAll]. A future per-block card (`push.md` §12) must survive a mark-read on the
     * conversation card, since a pending confirmation still needs answering regardless of
     * whether the surrounding thread is "read" — read and handled are different facts. */
    fun cancelConversation() {
        manager.cancel(CONVERSATION_NOTIFICATION_ID)
    }

    /** The card's own Mark-read button — [NotificationActionReceiver] reads [newestUnreadId]
     * straight off the extra, so pressing it never has to look anything up. Built fresh on every
     * rebuild: the id it carries is only ever correct for the card it is attached to. */
    private fun markReadAction(newestUnreadId: Int): Notification.Action {
        val intent = Intent(context, NotificationActionReceiver::class.java)
            .setAction(ACTION_MARK_READ)
            .putExtra(EXTRA_MESSAGE_ID, newestUnreadId)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            CONVERSATION_NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Action.Builder(
            Icon.createWithResource(context, R.drawable.ic_notification),
            context.getString(R.string.notification_action_mark_read),
            pendingIntent,
        ).build()
    }

    private fun contentIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        CONVERSATION_NOTIFICATION_ID,
        Intent(context, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_NOTIFICATION_TAP, true),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** A shortcut's own intent needs a real action, unlike a `PendingIntent`'s — `ACTION_VIEW`
     * is otherwise inert here since [MainActivity] is targeted directly by component. */
    private fun shortcutIntent(): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_NOTIFICATION_TAP, true)

    private fun Message.timestampMillis(): Long = parseInstant(createdAt)?.toEpochMilli() ?: 0L
}
