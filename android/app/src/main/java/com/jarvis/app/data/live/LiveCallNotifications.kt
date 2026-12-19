package com.jarvis.app.data.live

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import com.jarvis.app.MainActivity
import com.jarvis.app.R

internal const val LIVE_CHANNEL_ID = "live_calls"
internal const val LIVE_CALL_NOTIFICATION_ID = 4_100
private const val LIVE_ENDED_NOTIFICATION_ID = 4_101

/** Read by MainActivity: a tap on a Live notification opens the Live screen. */
internal const val EXTRA_OPEN_LIVE = "com.jarvis.app.OPEN_LIVE"

/**
 * The ongoing-call notification for an active Live session and the one left behind when the
 * idle watchdog hangs up. A [Notification.CallStyle] card is what Telecom requires within 5 s of
 * registering the call, and what keeps Hang up on the shade and lock screen.
 */
internal object LiveCallNotifications {

    /** Only the fields the card shows, so it reposts on a real change and not per mic level. */
    data class Model(
        val text: String,
        val muted: Boolean,
        val idleSecondsLeft: Int?,
        val startedAtMillis: Long,
    ) {
        companion object {
            fun from(ui: LiveUiState) = Model(
                text = statusText(ui),
                muted = ui.muted,
                idleSecondsLeft = ui.idleSecondsLeft,
                startedAtMillis = ui.callStartedAtMillis,
            )
        }
    }

    fun statusText(ui: LiveUiState): String = when {
        ui.idleSecondsLeft != null ->
            "No one's spoken for 5 minutes. Ending in ${ui.idleSecondsLeft} s."
        ui.onHold -> "On hold"
        ui.muted -> "Muted"
        ui.state == LiveState.CONNECTING -> "Connecting…"
        ui.state == LiveState.RECONNECTING -> "Reconnecting…"
        ui.state == LiveState.THINKING -> "Working on it…"
        ui.state == LiveState.SPEAKING -> "Speaking"
        else -> "Listening"
    }

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(LIVE_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            LIVE_CHANNEL_ID,
            context.getString(R.string.notification_channel_live_name),
            // Default, silent: the card is a status, and the call's own audio is the alert.
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.notification_channel_live_description)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    fun ongoing(context: Context, model: Model): Notification {
        val jarvis = Person.Builder()
            .setName("Jarvis")
            .setIcon(Icon.createWithResource(context, R.drawable.jarvis_mark))
            .setImportant(true)
            .build()
        val builder = Notification.Builder(context, LIVE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentText(model.text)
            .setContentIntent(openLiveIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_CALL)
            .setStyle(
                Notification.CallStyle.forOngoingCall(
                    jarvis,
                    LiveCallActionReceiver.pendingIntent(context, LiveCallActionReceiver.ACTION_HANG_UP),
                ),
            )
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_notification),
                    if (model.muted) "Unmute" else "Mute",
                    LiveCallActionReceiver.pendingIntent(context, LiveCallActionReceiver.ACTION_TOGGLE_MUTE),
                ).build(),
            )
        if (model.idleSecondsLeft != null) {
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_notification),
                    "Keep going",
                    LiveCallActionReceiver.pendingIntent(context, LiveCallActionReceiver.ACTION_KEEP_GOING),
                ).build(),
            )
        }
        if (model.startedAtMillis > 0) {
            builder.setWhen(model.startedAtMillis).setShowWhen(true).setUsesChronometer(true)
        }
        return builder.build()
    }

    /** Left after the idle watchdog hangs up; tapping it opens Live, which starts a new call. */
    fun postIdleEnded(context: Context) {
        ensureChannel(context)
        val notification = Notification.Builder(context, LIVE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Live ended")
            .setContentText("No one spoke for 5 minutes. Tap to start Live again.")
            .setContentIntent(openLiveIntent(context))
            .setAutoCancel(true)
            .build()
        // Silently dropped by the system when notifications are not allowed; nothing to recover.
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                .notify(LIVE_ENDED_NOTIFICATION_ID, notification)
        }
    }

    fun clearIdleEnded(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(LIVE_ENDED_NOTIFICATION_ID)
    }

    private fun openLiveIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN_LIVE, true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
