package com.jarvis.app.data.events

import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.chat.HistoryApi
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.SessionRepository
import com.launchdarkly.eventsource.ConnectStrategy
import com.launchdarkly.eventsource.ErrorStrategy
import com.launchdarkly.eventsource.EventSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * The standing SSE connection to `GET /v1/events`, foreground-only.
 *
 * [run] loops for as long as its coroutine is active; cancelling that coroutine — the chat
 * leaving the foreground — stops it and closes the connection.
 *
 * **Reconnection is ours, not the library's.** `ErrorStrategy.alwaysThrow` makes a fault
 * surface as a thrown exception instead of an internal resume, and each (re)connect FIRST
 * catches the cache up with `since_id`, THEN attaches — architecture's refetch-then-attach,
 * never a mid-stream resume. It has to be this way: the hub's event fan-out is ephemeral, so
 * a persistent event published while we were disconnected is simply gone, and only the
 * `since_id` refetch recovers it.
 */
class EventStream(
    private val cache: MessageCache,
    private val history: HistoryApi,
    private val session: SessionRepository,
    private val handler: ChatEventHandler,
) {
    suspend fun run() {
        while (currentCoroutineContext().isActive) {
            val active = session.currentSession() ?: return
            try {
                catchUp(active.connection.baseUrl, active.token)
                listen(active.connection.baseUrl, active.token)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A fault (or a failed catch-up); back off, then reconnect — which re-runs the
                // catch-up, so the gap is filled before we attach again.
                delay(RECONNECT_DELAY_MS)
            }
        }
    }

    /**
     * Fill the gap since the newest id we hold, before attaching. Empty cache → the UI's own
     * initial load owns it. `internal` so the refetch-then-attach behaviour is testable
     * without a socket — the attach itself is not.
     */
    internal suspend fun catchUp(baseUrl: String, token: String) {
        var since = cache.syncAnchor() ?: return
        while (currentCoroutineContext().isActive) {
            val page = when (val outcome = history.page(baseUrl, token, sinceId = since)) {
                is NetworkOutcome.Success -> outcome.body
                // Attach anyway; a still-open gap is filled on the next reconnect's catch-up.
                else -> return
            }
            if (page.messages.isEmpty()) return
            cache.merge(page.messages)
            if (!page.hasMore) return
            since = page.messages.last().id
        }
    }

    private suspend fun listen(baseUrl: String, token: String): Unit = coroutineScope {
        val eventSource = EventSource.Builder(
            ConnectStrategy.http(URI.create(baseUrl.trimEnd('/') + "/v1/events"))
                .header("Authorization", "Bearer $token")
                // Longer than the hub's 15s keepalive, so a quiet-but-live stream is not
                // mistaken for a dead one; a genuinely dead one still trips it.
                .readTimeout(READ_TIMEOUT_S, TimeUnit.SECONDS),
        )
            .errorStrategy(ErrorStrategy.alwaysThrow())
            .build()

        // readMessage() is a synchronous socket read, and coroutine cancellation cannot
        // interrupt it — only closing the source can. This sibling closes it the instant the
        // scope is cancelled, which unblocks the read below and lets the loop end. (An
        // invokeOnCompletion handler would fire only *after* the blocked body returned — the
        // deadlock it looks like it avoids but does not: the body cannot return until closed.)
        val closer = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                eventSource.close()
            }
        }
        try {
            withContext(Dispatchers.IO) {
                eventSource.start()
                while (isActive) {
                    val event = eventSource.readMessage() // skips comments/keepalives; throws on fault
                    handler.handle(event.eventName, event.data)
                }
            }
        } finally {
            closer.cancel()
            eventSource.close()
        }
    }

    companion object {
        private const val RECONNECT_DELAY_MS = 3_000L
        private const val READ_TIMEOUT_S = 30L
    }
}
