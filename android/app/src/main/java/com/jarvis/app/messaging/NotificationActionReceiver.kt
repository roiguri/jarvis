package com.jarvis.app.messaging

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.jarvis.app.JarvisApplication
import com.jarvis.app.data.cache.MessageCache
import kotlinx.coroutines.launch

private const val TAG = "NotificationActionReceiver"

/** No real hub message id is ever negative — [messageIdFromIntent]'s "the extra was never set"
 * answer, distinct from any id a button could legitimately carry. */
private const val NO_MESSAGE_ID = -1

/** [Notifier]'s own action string for the Mark-read button — a component-targeted [Intent] never
 * needs to be unique against anything else on device, but naming it keeps [NotificationActionReceiver.onReceive]
 * from matching a broadcast this receiver was never meant to answer. */
internal const val ACTION_MARK_READ = "com.jarvis.app.MARK_READ"

/** The card's own true-newest-unread id (`push.md` §12/§14) — the same id
 * [Notifier.notifyConversation] bakes into the action's own [android.app.PendingIntent], so there
 * is nothing to look up: the extra IS the row [MessageCache.markRead] advances to. */
internal const val EXTRA_MESSAGE_ID = "com.jarvis.app.EXTRA_MESSAGE_ID"

/**
 * The shade's **Mark read** button. A deliberate press, not a swipe (`push.md` §12) — it writes
 * the same monotonic `read_state` cursor the transcript itself writes, through the one
 * [MessageCache.markRead] every other write path already uses, then clears the one conversation
 * card that write just made stale ([Notifier.cancelConversation]).
 *
 * `onReceive` runs on the main thread and returns almost immediately, but the work behind it —
 * a Room write, then a `NotificationManager` call — is `suspend`, and the hosting process can be
 * killed the moment `onReceive` returns unless something says otherwise. [android.app.Activity]
 * has no such gap; a receiver does, which is what [BroadcastReceiver.goAsync] exists for: it
 * hands back a [BroadcastReceiver.PendingResult] that holds the process open until
 * [BroadcastReceiver.PendingResult.finish] is called, and that call rides on
 * [com.jarvis.app.AppContainer.appScope] — the one scope in this app already built to outlive the
 * caller that launched work on it, never a fresh `GlobalScope`.
 */
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_MARK_READ) return
        val id = messageIdFromIntent(intent) ?: return

        val container = (context.applicationContext as JarvisApplication).container
        val pendingResult = goAsync()
        container.appScope.launch {
            runCatching { markReadAndCancelConversation(container.messageCache, container.notifier, id) }
                .onFailure { Log.w(TAG, "mark read from the shade failed", it) }
            pendingResult.finish()
        }
    }
}

/** The button's own hub id, or `null` for a broadcast that never carried one — a stray [Intent]
 * this receiver was not the intended target of. `internal` so [NotificationActionReceiverTest]
 * can pin the extraction without a live broadcast dispatch. */
internal fun messageIdFromIntent(intent: Intent): Int? =
    intent.getIntExtra(EXTRA_MESSAGE_ID, NO_MESSAGE_ID).takeIf { it != NO_MESSAGE_ID }

/**
 * [MessageCache.markRead] then [Notifier.cancelConversation] — the one step
 * [NotificationActionReceiver] needs, factored out so [NotificationActionReceiverTest] can drive
 * it directly against a real cache and a real [Notifier], without going through
 * [JarvisApplication]'s own container or a live [BroadcastReceiver] dispatch. A stale id (older
 * than what a newer tickle has since advanced the cursor past) never rewinds it —
 * [MessageCache.markRead]'s own monotonic upsert, not a check made here.
 */
internal suspend fun markReadAndCancelConversation(cache: MessageCache, notifier: Notifier, id: Int) {
    cache.markRead(id)
    notifier.cancelConversation()
}
