package com.jarvis.app.messaging

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.jarvis.app.JarvisApplication
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.outbox.MessageSubmitter
import kotlinx.coroutines.launch

private const val TAG = "NotificationActionReceiver"

/** No real hub message id is ever negative — [messageIdFromIntent]'s "the extra was never set"
 * answer, distinct from any id a button could legitimately carry. */
private const val NO_MESSAGE_ID = -1

/** [Notifier]'s own action string for the Mark-read button — a component-targeted [Intent] never
 * needs to be unique against anything else on device, but naming it keeps [NotificationActionReceiver.onReceive]
 * from matching a broadcast this receiver was never meant to answer. */
internal const val ACTION_MARK_READ = "com.jarvis.app.MARK_READ"

/** [Notifier]'s own action string for the Reply button — see [ACTION_MARK_READ]'s doc for why
 * this is named rather than left to component-targeting alone. */
internal const val ACTION_REPLY = "com.jarvis.app.REPLY"

/** The card's own true-newest-unread id (`push.md` §12/§14) — the same id
 * [Notifier.notifyConversation] bakes into the action's own [android.app.PendingIntent], so there
 * is nothing to look up: the extra IS the row [MessageCache.markRead] advances to. */
internal const val EXTRA_MESSAGE_ID = "com.jarvis.app.EXTRA_MESSAGE_ID"

/** The [RemoteInput] result key the Reply button's own `RemoteInput` is built with — what
 * [replyTextFromIntent] reads the typed text back out under. */
internal const val KEY_REPLY_TEXT = "com.jarvis.app.KEY_REPLY_TEXT"

/**
 * The shade's **Mark read** and **Reply** buttons. Both are a deliberate press, not a swipe
 * (`push.md` §12): Mark read writes the same monotonic `read_state` cursor the transcript itself
 * writes, through the one [MessageCache.markRead] every other write path already uses, then
 * clears the one conversation card that write just made stale ([Notifier.cancelConversation]).
 * Reply hands the typed text to [MessageSubmitter.stageAndEnqueue] — the same seam the composer
 * sends through — then marks read the same way and reposts rather than cancels ([Notifier.repostAfterReply]).
 *
 * `onReceive` runs on the main thread and returns almost immediately, but the work behind either
 * button — a Room write, then a `NotificationManager` call — is `suspend`, and the hosting
 * process can be killed the moment `onReceive` returns unless something says otherwise.
 * [android.app.Activity] has no such gap; a receiver does, which is what
 * [BroadcastReceiver.goAsync] exists for: it hands back a [BroadcastReceiver.PendingResult] that
 * holds the process open until [BroadcastReceiver.PendingResult.finish] is called, and that call
 * rides on [com.jarvis.app.AppContainer.appScope] — the one scope in this app already built to
 * outlive the caller that launched work on it, never a fresh `GlobalScope`. `goAsync()` itself is
 * claimed only once the broadcast's own payload (the id extra, or the typed reply text) is
 * confirmed present — a stray broadcast this receiver was never the intended target of never
 * holds the process open for nothing.
 */
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val container = (context.applicationContext as JarvisApplication).container
        val work: suspend () -> Unit = when (intent.action) {
            ACTION_MARK_READ -> {
                val id = messageIdFromIntent(intent) ?: return
                { markReadAndCancelConversation(container.messageCache, container.notifier, id) }
            }
            ACTION_REPLY -> {
                val text = replyTextFromIntent(intent) ?: return
                { replyFromShade(container.messageCache, container.notifier, container.messageSubmitter, text) }
            }
            else -> return
        }

        val pendingResult = goAsync()
        container.appScope.launch {
            runCatching { work() }
                .onFailure { Log.w(TAG, "a shade action failed", it) }
            pendingResult.finish()
        }
    }
}

/** The button's own hub id, or `null` for a broadcast that never carried one — a stray [Intent]
 * this receiver was not the intended target of. `internal` so [NotificationActionReceiverTest]
 * can pin the extraction without a live broadcast dispatch. */
internal fun messageIdFromIntent(intent: Intent): Int? =
    intent.getIntExtra(EXTRA_MESSAGE_ID, NO_MESSAGE_ID).takeIf { it != NO_MESSAGE_ID }

/** The Reply button's own typed text, or `null` for a broadcast carrying no `RemoteInput` result
 * (a stray broadcast, same reasoning as [messageIdFromIntent]) or nothing but whitespace — the
 * composer's own send button is gated the same way ([com.jarvis.app.ui.chat.ChatInputBar]'s
 * `hasContent`), so a blank reply never reaches [MessageSubmitter.stageAndEnqueue] from either
 * entry point. `internal` so [NotificationActionReceiverTest] can pin the extraction without a
 * live broadcast dispatch. */
internal fun replyTextFromIntent(intent: Intent): String? =
    RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY_TEXT)?.toString()?.takeIf { it.isNotBlank() }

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

/**
 * The Reply button's own version of [markReadAndCancelConversation], factored out the same way.
 * [Notifier.captureUnread] runs first and its result is reused for both the mark-read id and the
 * repost — never a second Room read after [MessageSubmitter.stageAndEnqueue] or
 * [MessageCache.markRead] have run, which is what [UnreadSnapshot]'s own doc means by "before any
 * write": a message arriving between two separate reads could be marked read by the second read's
 * cursor while never having been part of what the first read captured for the card. A snapshot
 * with nothing unread (`newestUnreadId == null`) skips the mark-read write — there is nothing to
 * advance the cursor to — and still sends and reposts.
 */
internal suspend fun replyFromShade(
    cache: MessageCache,
    notifier: Notifier,
    submitter: MessageSubmitter,
    replyText: String,
) {
    val captured = notifier.captureUnread()
    submitter.stageAndEnqueue(replyText)
    captured.newestUnreadId?.let { cache.markRead(it) }
    notifier.repostAfterReply(captured, replyText)
}
