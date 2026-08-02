package com.jarvis.app.data.events

import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.chat.HistoryApi
import com.jarvis.app.data.model.Message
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
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * catches the cache up with `since_id`, THEN reconciles any block still drawn live, THEN
 * attaches — architecture's refetch-then-attach, never a mid-stream resume. It has to be this
 * way: the hub's event fan-out is ephemeral, so a persistent event published while we were
 * disconnected is simply gone, and only a refetch recovers it. `since_id` recovers a *new*
 * message; [reconcileUnresolvedBlocks] recovers a resolution to one we already hold, which
 * `since_id` alone can never surface (see that function's own doc).
 */
class EventStream(
    private val cache: MessageCache,
    private val history: HistoryApi,
    private val session: SessionRepository,
    private val handler: ChatEventHandler,
) {
    private val _caughtUp = MutableStateFlow(false)
    private val _foreground = MutableStateFlow(false)

    /** True while the chat is this app's own current foreground screen — [ChatViewModel.connect]
     * and [ChatViewModel.disconnect] flip it, the same `LifecycleStartEffect` boundary that
     * starts and stops [run] itself. [com.jarvis.app.messaging.Notifier] reads it to decide
     * whether a synced message should reach the shade at all — SSE already delivered it live to
     * a foregrounded chat, so posting on top would only buzz the screen being read. */
    val foreground: StateFlow<Boolean> = _foreground.asStateFlow()

    /** See [foreground]. */
    fun setForeground(active: Boolean) {
        _foreground.value = active
    }

    /**
     * True once the initial `since_id` catch-up of the current foreground session has completed —
     * the point at which the cache holds every message the hub has, so "is there unread?" can be
     * answered without racing a still-in-flight sync. [beginSession] clears it at the start of each
     * session so a stale `true` from a previous foreground never leaks into the next one; the
     * EventStream itself is a process-wide singleton, so this flag, not the object, carries session
     * scope. It is not tied to the socket staying up — a reconnect re-runs the catch-up but does not
     * lower this, because the gap it closes is already in the cache.
     */
    val caughtUp: StateFlow<Boolean> = _caughtUp.asStateFlow()

    /** Reset the catch-up signal for a new foreground session, before [run]. See [caughtUp]. */
    fun beginSession() {
        _caughtUp.value = false
    }

    private val _reconnected = MutableSharedFlow<Unit>(replay = 0, extraBufferCapacity = 1)

    /**
     * Fires once the live SSE socket has actually attached, and fires again on every later
     * attach — unlike [caughtUp], which latches and never lowers. It cannot fire any earlier
     * than that: both [catchUp] and [reconcileUnresolvedBlocks] are best-effort and return
     * normally even when the hub is unreachable (see [catchUp]'s own doc), so gating on either
     * of them would fire this once per [run] retry through a sustained outage instead of only
     * when the hub is genuinely back. A caller downstream (Paging's `RemoteMediator`) only
     * clears its own stale error on an explicit retry and has no other way to learn the hub is
     * reachable again, so this has to be a repeatable edge rather than a level a collector could
     * simply read once. `extraBufferCapacity = 1` covers a collector that is briefly behind; it
     * is never meant to queue more than the one most recent attach.
     */
    val reconnected: SharedFlow<Unit> = _reconnected.asSharedFlow()

    suspend fun run() {
        while (currentCoroutineContext().isActive) {
            val active = session.currentSession() ?: return
            try {
                catchUp(active.connection.baseUrl, active.token)
                reconcileUnresolvedBlocks(active.connection.baseUrl, active.token)
                _caughtUp.value = true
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
     * without a socket — the attach itself is not. Returns every message merged, oldest first
     * (as [HistoryApi.page] pages arrive) — [syncOnce] hands this straight to its own caller,
     * which is the only consumer that needs to know what is NEW rather than just synced.
     */
    internal suspend fun catchUp(baseUrl: String, token: String): List<Message> {
        val merged = mutableListOf<Message>()
        var since = cache.syncAnchor() ?: return merged
        while (currentCoroutineContext().isActive) {
            val page = when (val outcome = history.page(baseUrl, token, sinceId = since)) {
                is NetworkOutcome.Success -> outcome.body
                // Attach anyway; a still-open gap is filled on the next reconnect's catch-up.
                else -> return merged
            }
            if (page.messages.isEmpty()) return merged
            cache.merge(page.messages)
            merged += page.messages
            if (!page.hasMore) return merged
            since = page.messages.last().id
        }
        return merged
    }

    /**
     * A resolution the app never saw must still be reconciled: it draws live only because the
     * device was not listening when it settled, and the hub already refuses a stale tap against
     * it — so the fix is honesty, not correctness (architecture §5's terminal-state rule).
     * `since_id` cannot find these on its own — a PATCH bumps `updated_at`, never `id` — so this
     * asks the cache which messages it already holds still show a live block, and refetches
     * exactly those by id. `internal` for the same reason [catchUp] is — testable without a
     * socket.
     *
     * Best-effort per id, like [catchUp]'s own gap-fill: one failed refetch is left exactly as it
     * was rather than aborting the rest, and the next reconnect's pass tries again.
     */
    internal suspend fun reconcileUnresolvedBlocks(baseUrl: String, token: String) {
        for (id in cache.unresolvedBlockMessageIds()) {
            // `before_id=<id + 1>&limit=1` returns exactly this one row off the existing history
            // endpoint (architecture §5's own precedent for composing two calls rather than
            // adding a dedicated one) — there is no other way to name a single message by id.
            val page = when (val outcome = history.page(baseUrl, token, beforeId = id + 1, limit = 1)) {
                is NetworkOutcome.Success -> outcome.body
                else -> continue
            }
            page.messages.firstOrNull { it.id == id }?.let { cache.applyUpdate(it) }
        }
    }

    /**
     * The closed-app tickle's own entry point: the same refetch [run] does before attaching,
     * reachable with no live session coroutine, no [ChatEventHandler] socket, and no caller
     * pinned to the main thread — [com.jarvis.app.messaging.JarvisMessagingService] calls this
     * from a background scope, never a ViewModel. Explicitly hopped onto [Dispatchers.IO]
     * rather than trusting the network/DB layers underneath to do it themselves, since a
     * caller with no live session at all — the no-op branch below — never reaches either of
     * them. No session means nothing to sync; an unreachable hub means [catchUp] itself already
     * returns what it has (its own best-effort contract), so neither is surfaced as a failure.
     */
    suspend fun syncOnce(): List<Message> = withContext(Dispatchers.IO) {
        val active = session.currentSession() ?: return@withContext emptyList()
        val merged = catchUp(active.connection.baseUrl, active.token)
        reconcileUnresolvedBlocks(active.connection.baseUrl, active.token)
        merged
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
                // Only past this point has the hub actually answered — see [reconnected]'s own
                // doc on why it cannot fire any earlier than the attach itself.
                _reconnected.tryEmit(Unit)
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
