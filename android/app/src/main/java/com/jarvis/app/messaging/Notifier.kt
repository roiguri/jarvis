package com.jarvis.app.messaging

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.util.Log
import com.jarvis.app.MainActivity
import com.jarvis.app.R
import com.jarvis.app.data.model.Message
import com.jarvis.app.ui.chat.attachments.attachmentUrl
import com.jarvis.app.ui.richtext.markdownToSpanned
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "Notifier"

/** The one channel every push notification posts to: Jarvis is a single sender, so there is
 * exactly one channel and no per-conversation split — a channel's importance, sound and
 * visibility are the user's own to set in system settings, not this app's to expose in-app.
 * `internal` so [NotifierTest] can read the same id back rather than a copy of it. */
internal const val MESSAGES_CHANNEL_ID = "messages"

/** The one group every child notification and [Notifier.updateGroupSummary]'s own summary
 * share, so the shade collapses every Jarvis message under one conversation card instead of
 * stacking one per message — see [MESSAGES_CHANNEL_ID]'s own doc for why there is only one. */
internal const val MESSAGES_GROUP_KEY = "messages"

/** The group summary's own notification id — the hub's `Message.id` is a `since 1` autoincrement
 * (`docs/JARVIS_APP_ARCHITECTURE.md`'s own cursor model), so it is never negative, and this can
 * never collide with a real message's id the way another positive sentinel eventually could. */
internal const val GROUP_SUMMARY_NOTIFICATION_ID = -1

/** How long [Notifier.fetchBigPicture] waits on the image before giving up and falling back to
 * the plain body line — a bound, not a real budget: the fetch already runs off the caller's
 * main thread (it has none — [com.jarvis.app.messaging.JarvisMessagingService] calls this from
 * a background scope), so this exists only to keep one slow/dead hub from stalling the rest of
 * a tickle's own batch of messages. */
private const val BIG_PICTURE_FETCH_TIMEOUT_MS = 5_000L

/**
 * One notification for one synced assistant message — [NotificationBody.forMessage] decides
 * what it says, this decides how it looks and posts it. A message with nothing to show (blank
 * text, no attachment, no block) is skipped, same as ever. The body renders under
 * [Notification.BigTextStyle] by default, [Notification.BigPictureStyle] when the message
 * carries an image ([fetchBigPicture]); tapping opens [MainActivity] at the chat's own bottom —
 * deep-linking straight to the message is deferred (`ARCH` D8).
 */
class Notifier(
    private val context: Context,
    private val imageFetcher: AttachmentImageFetcher,
    private val baseUrlProvider: suspend () -> String?,
    private val chatForeground: () -> Boolean,
) {

    private val manager = context.getSystemService(NotificationManager::class.java)

    /** Creating an already-existing channel is a no-op on every API level this app supports;
     * the existence check only skips re-reading the channel's strings on every call. */
    fun ensureChannel() {
        if (manager.getNotificationChannel(MESSAGES_CHANNEL_ID) != null) return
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

    /**
     * Suspends only for [fetchBigPicture]'s own best-effort image fetch — everything else here
     * is synchronous. [chatForeground] is checked twice, not once: first read after
     * [NotificationBody.forMessage] rather than before it, so a suppressed post still costs
     * nothing beyond that one precedence check — no channel forced into existence, no fetch
     * started, for a message the shade will never show; then re-read immediately before the
     * final [manager]`.notify` call, since the chat can foreground during the fetch's own await
     * and only the second check catches that.
     */
    suspend fun notify(message: Message) {
        val content = NotificationBody.forMessage(message) ?: return
        if (!shouldPostNotification(chatForeground())) return
        ensureChannel()

        // Kept as CharSequence, never re-assigned to a String — [setContentText] (collapsed) and
        // the style below (expanded) both read this same reference, so a StyleSpan markdownToSpanned
        // attached survives into both views rather than one silently losing it to a stringified copy.
        val body: CharSequence = if (content.markdown) markdownToSpanned(content.body) else content.body
        val bitmap = fetchBigPicture(message)

        val contentIntent = PendingIntent.getActivity(
            context,
            message.id,
            Intent(context, MainActivity::class.java)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val style = if (bitmap != null) {
            // The large icon set below is what shows collapsed; clearing it here (rather than
            // repeating it) keeps the expanded view to just the one enlarged picture, not the
            // same thumbnail twice.
            Notification.BigPictureStyle().bigPicture(bitmap).setSummaryText(body).bigLargeIcon(null as Icon?)
        } else {
            Notification.BigTextStyle().bigText(body)
        }

        val builder = Notification.Builder(context, MESSAGES_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.notification_accent))
            .setContentText(body)
            .setStyle(style)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setGroup(MESSAGES_GROUP_KEY)
        // Only when there is a bitmap: the launcher icon already sits in every notification's own
        // header, so a large icon repeating it here would be the same redundant mark 3A dropped —
        // an image is the one case with something besides that mark worth showing collapsed.
        if (bitmap != null) builder.setLargeIcon(bitmap)
        content.title?.let { builder.setContentTitle(it) }

        // Re-checked here, not just at the top: [fetchBigPicture] can await up to
        // [BIG_PICTURE_FETCH_TIMEOUT_MS], and the chat can foreground during that wait. If it
        // does, its own cancelAll() has already fired by the time this line runs — checking only
        // once, before the fetch, would let this post land afterward and outlive the clear it was
        // supposed to lose to.
        if (!shouldPostNotification(chatForeground())) return

        // The message's own hub id, so a repost of the same message updates the same shade
        // entry instead of doubling it — the same identity [MessageCache] itself dedupes on.
        manager.notify(message.id, builder.build())
        updateGroupSummary()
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

    /**
     * `null` on anything short of a decoded bitmap — no image attachment, no session to fetch
     * under, a slow or failed fetch — so [notify] always has a style to fall back to. Bounded by
     * [BIG_PICTURE_FETCH_TIMEOUT_MS] and never lets a thrown exception escape: a bad icon fetch
     * for one message must not cost that message its notification, let alone the rest of a
     * tickle's own batch.
     */
    private suspend fun fetchBigPicture(message: Message): Bitmap? {
        val imageAttachment = message.attachments.firstOrNull { it.kind == "image" } ?: return null
        return runCatching {
            val baseUrl = baseUrlProvider() ?: return null
            withTimeoutOrNull(BIG_PICTURE_FETCH_TIMEOUT_MS) {
                imageFetcher.fetch(attachmentUrl(baseUrl, imageAttachment.id))
            }
        }.onFailure { Log.w(TAG, "BigPictureStyle fetch failed", it) }.getOrNull()
    }

    /**
     * One `InboxStyle` card standing in for every currently-posted Jarvis notification —
     * [NotificationManager.getActiveNotifications] is read fresh rather than kept as a running
     * count, so a notification the user already dismissed drops out of the next summary on its
     * own, with nothing here needing to hear about the dismissal directly. Cancels the summary
     * outright once nothing is left to summarise, rather than leaving a stale "0 new messages"
     * card behind.
     *
     * Ordered by [android.service.notification.StatusBarNotification.getId] descending, not
     * post time — every child's id IS the hub's own `Message.id`, a monotonic cursor
     * (architecture's own ordering invariant), so it is exact where two notifications posted in
     * the same millisecond would make [android.app.Notification.getWhen] a tie.
     */
    private fun updateGroupSummary() {
        val activeBodies = manager.activeNotifications
            .filter { it.id != GROUP_SUMMARY_NOTIFICATION_ID && it.notification.group == MESSAGES_GROUP_KEY }
            .sortedByDescending { it.id }
            .map { it.notification.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty() }

        if (activeBodies.isEmpty()) {
            manager.cancel(GROUP_SUMMARY_NOTIFICATION_ID)
            return
        }

        val summary = groupSummary(activeBodies)
        val inboxStyle = Notification.InboxStyle().setBigContentTitle(summary.title)
        summary.lines.forEach { inboxStyle.addLine(it) }

        val summaryNotification = Notification.Builder(context, MESSAGES_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.notification_accent))
            .setContentTitle(summary.title)
            .setStyle(inboxStyle)
            .setGroup(MESSAGES_GROUP_KEY)
            .setGroupSummary(true)
            .setAutoCancel(true)
            .build()
        manager.notify(GROUP_SUMMARY_NOTIFICATION_ID, summaryNotification)
    }
}
