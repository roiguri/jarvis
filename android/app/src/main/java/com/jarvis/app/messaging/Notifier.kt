package com.jarvis.app.messaging

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.jarvis.app.MainActivity
import com.jarvis.app.R
import com.jarvis.app.data.model.Message
import com.jarvis.app.ui.richtext.markdownToPlainText

/** The one channel every push notification posts to: Jarvis is a single sender, so there is
 * exactly one channel and no per-conversation split — a channel's importance, sound and
 * visibility are the user's own to set in system settings, not this app's to expose in-app.
 * `internal` so [NotifierTest] can read the same id back rather than a copy of it. */
internal const val MESSAGES_CHANNEL_ID = "messages"

/**
 * One plain-text notification for one synced assistant message. No title (one sender; the
 * header already names it) — the body is the message's own markdown reduced to plain text
 * ([markdownToPlainText]), shown in full via [Notification.BigTextStyle] on expand. Tapping
 * opens [MainActivity] at the chat's own bottom; deep-linking straight to the message is
 * deferred (`ARCH` D8).
 */
class Notifier(private val context: Context) {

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
     * A text-less message (an attachment, an interactive block) has no plain-text body to
     * show, so it is skipped here rather than posting an empty notification.
     */
    fun notify(message: Message) {
        if (message.text.isBlank()) return
        ensureChannel()

        val body = markdownToPlainText(message.text)
        val contentIntent = PendingIntent.getActivity(
            context,
            message.id,
            Intent(context, MainActivity::class.java)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = Notification.Builder(context, MESSAGES_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(context.getColor(R.color.notification_accent))
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()

        // The message's own hub id, so a repost of the same message updates the same shade
        // entry instead of doubling it — the same identity [MessageCache] itself dedupes on.
        manager.notify(message.id, notification)
    }
}
