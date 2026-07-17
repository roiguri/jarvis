package com.jarvis.app.data.outbox

import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.chat.MessagesApi
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.SessionRepository

/** The result of one send attempt, in the outbox's terms. */
enum class SendOutcome {
    /** The hub accepted it; the cache row is now SENT. */
    Sent,

    /** The hub answered and refused (a non-2xx); the row is FAILED and waits for a manual retry. */
    Rejected,

    /** No clean answer — a timeout, an unreachable host, an unreadable body. Try again later. */
    Deferred,
}

/**
 * One send, reconciled into the cache. [SendWorker] is a thin WorkManager shell over this;
 * the logic lives here so it can be tested against a real cache without WorkManager.
 *
 * The outcome mapping is the whole design:
 * - **2xx** → adopt the returned row. Its `client_msg_id` reconciles it onto the queued
 *   row — never a duplicate — and the row goes SENT.
 * - **a 4xx** → the hub understood and refused → FAILED, waiting on the user. Offline never
 *   lands here: WorkManager's network constraint holds the work until there is a connection,
 *   so a queued send that cannot run stays QUEUED, not FAILED. That reversal is architecture
 *   §4 — a message is a command, and a late one is worse than a re-sent one.
 * - **a 5xx, or no clean answer** (timeout, unreachable, unparseable body) → deferred; the
 *   hub broke or never answered, so the row stays QUEUED and WorkManager retries. A replay
 *   is safe — the send is idempotent on the id.
 */
class MessageSender(
    private val cache: MessageCache,
    private val api: MessagesApi,
    private val session: SessionRepository,
) {
    suspend fun send(clientMsgId: String, clientTs: String, text: String): SendOutcome {
        val active = session.currentSession() ?: run {
            cache.markFailed(clientMsgId)
            return SendOutcome.Rejected
        }
        return when (
            val outcome = api.send(active.connection.baseUrl, active.token, clientMsgId, clientTs, text)
        ) {
            is NetworkOutcome.Success -> {
                cache.adopt(outcome.body)
                SendOutcome.Sent
            }
            is NetworkOutcome.HttpFailure ->
                if (outcome.status in 500..599) {
                    // The hub broke, not refused — a transient server error retries.
                    SendOutcome.Deferred
                } else {
                    cache.markFailed(clientMsgId)
                    SendOutcome.Rejected
                }
            else -> SendOutcome.Deferred
        }
    }
}
