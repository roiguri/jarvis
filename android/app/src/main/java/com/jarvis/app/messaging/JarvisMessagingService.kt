package com.jarvis.app.messaging

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.jarvis.app.JarvisApplication
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.push.NotifiedCursorStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private const val TAG = "JarvisMessagingService"

/** The one data-tickle shape the hub sends (`docs/design/push.md` §7: data-only, no
 * `notification` key) — anything else this service is handed is not ours to act on. */
private const val TICKLE_TYPE = "sync"

/**
 * Hands a rotated FCM token to [com.jarvis.app.data.push.PushTokenRegistrar], and a
 * `{"type":"sync"}` data tickle to a background sync-then-notify. Both overrides run on
 * [scope] rather than the caller's own thread: `onNewToken`'s registration call and
 * `onMessageReceived`'s sync are each a suspend chain (Keystore/DataStore reads, network
 * calls), and neither may block whatever thread the system delivers these callbacks on.
 */
class JarvisMessagingService : FirebaseMessagingService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val registrar = (applicationContext as JarvisApplication).container.pushTokenRegistrar
        scope.launch { registrar.registerToken(token) }
    }

    /**
     * A tickle exists only to make a closed app sync sooner — the transcript is reconstructed
     * by cursor sync regardless (`docs/design/push.md` invariant 1) — so a failure anywhere in
     * this chain is logged and swallowed, never left to crash the process the tickle just woke.
     *
     * [NotifiedCursorStore] narrows to the alert gate: has anything arrived since the last
     * buzz. A non-empty [messagesToNotify] triggers **one** [Notifier.notifyConversation]
     * rebuild for the whole batch — never a per-message loop, since there is only one card to
     * update — and the cursor advances **once**, to the batch's own newest id (`merged` reads
     * oldest-first, and [messagesToNotify] preserves that order, so the last entry is the
     * newest). An empty result reposts nothing: a tickle that merged nothing new must not
     * re-buzz a card that hasn't changed.
     */
    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        if (message.data["type"] != TICKLE_TYPE) return

        val container = (applicationContext as JarvisApplication).container
        scope.launch {
            runCatching {
                val cursor = container.notifiedCursorStore
                val lastNotifiedId = cursor.lastNotifiedId()

                val merged = container.eventStream.syncOnce()
                val newMessages = messagesToNotify(merged, lastNotifiedId)
                if (newMessages.isEmpty()) return@runCatching

                // The rebuild's own failure must not stop the cursor from advancing — the
                // message itself is already durable in Room, so a missed post costs a beat,
                // not the message (push is an accelerator, never the source of truth).
                runCatching { container.notifier.notifyConversation() }
                    .onFailure { Log.w(TAG, "notification post failed", it) }
                cursor.markNotified(newMessages.last().id)
            }.onFailure { Log.w(TAG, "push sync failed", it) }
        }
    }
}

/**
 * Which of [merged] are new enough to notify: an assistant message the user has not already
 * been notified for. `internal` so [MessagesToNotifyTest] can pin this selection without a
 * live FCM callback, a [NotifiedCursorStore], or a [Notifier] underneath it. [merged] is
 * already oldest-first (as [com.jarvis.app.data.events.EventStream.syncOnce] returns it), and
 * filtering preserves that order.
 */
internal fun messagesToNotify(merged: List<Message>, lastNotifiedId: Int): List<Message> =
    merged.filter { it.role == Role.ASSISTANT && it.id > lastNotifiedId }
