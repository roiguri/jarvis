package com.jarvis.app.data.live

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.jarvis.app.JarvisApplication

/** The Live call notification's Hang up, Mute and Keep going buttons. */
class LiveCallActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val controller = (context.applicationContext as JarvisApplication).container.liveSessionController
        when (intent.action) {
            ACTION_HANG_UP -> controller.endSession()
            ACTION_TOGGLE_MUTE -> controller.toggleMute()
            ACTION_KEEP_GOING -> controller.keepGoing()
        }
    }

    companion object {
        const val ACTION_HANG_UP = "com.jarvis.app.live.HANG_UP"
        const val ACTION_TOGGLE_MUTE = "com.jarvis.app.live.TOGGLE_MUTE"
        const val ACTION_KEEP_GOING = "com.jarvis.app.live.KEEP_GOING"

        fun pendingIntent(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            action.hashCode(),
            Intent(context, LiveCallActionReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
