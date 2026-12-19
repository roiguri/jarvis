package com.jarvis.app.data.events

import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.chat.HistoryApi
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.protocolJson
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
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
 * catches the cache up with `since_id`, THEN reconciles every message still open, THEN
 * attaches — architecture's refetch-then-attach, never a mid-stream resume. It has to be this
 * way: the hub's event fan-out is ephemeral, so a persistent event published while we were
 * disconnected is simply gone, and only a refetch recovers it. `since_id` recovers a *new*
 * message; [reconcileOpenMessages] recovers an update to one we already hold, which `since_id`
 * alone can never surface — and runs once more after the attach, for the update that lands
 * between the two (see that function's own doc).
 */
class EventStream(
    private val cache: MessageCache,
    private val history: HistoryApi,
    private val session: SessionRepository,
    private val handler: ChatEventHandler,
) {
    private val _caughtUp = MutableStateFlow(false)
    private val _foreground = MutableStateFlow(false)
    private val runMutex = Mutex()
    private var chatForeground = false
    private var liveForeground = false

    /** True while either Chat or an active Live screen is foregrounded.
     * [com.jarvis.app.messaging.Notifier] reads it to decide whether a synced
     * message should reach the shade at all — SSE already delivered it live, so
     * posting on top would only buzz the screen being used. */
    val foreground: StateFlow<Boolean> = _foreground.asStateFlow()

    /** Chat screen foreground state. */
    fun setForeground(active: Boolean) {
        chatForeground = active
        _foreground.value = chatForeground || liveForeground
    }

    /** Live screen foreground state — keeps notification suppression active
     * across Chat ↔ Live transitions. */
    fun setLiveForeground(active: Boolean) {
        liveForeground = active
        _foreground.value = chatForeground || liveForeground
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
     * than that: both [catchUp] and [reconcileOpenMessages] are best-effort and return
     * normally even when the hub is unreachable (see [catchUp]'s own doc), so gating on either
     * of them would fire this once per [run] retry through a sustained outage instead of only
     * when the hub is genuinely back. A caller downstream (Paging's `RemoteMediator`) only
     * clears its own stale error on an explicit retry and has no other way to learn the hub is
     * reachable again, so this has to be a repeatable edge rather than a level a collector could
     * simply read once. `extraBufferCapacity = 1` covers a collector that is briefly behind; it
     * is never meant to queue more than the one most recent attach.
     */
    val reconnected: SharedFlow<Unit> = _reconnected.asSharedFlow()

    private val _thinking = MutableSharedFlow<Long>(replay = 0, extraBufferCapacity = 1)

    /**
     * Carries `ttl_ms` off each `agent_thinking` frame, straight from [listen] — never through
     * [handler], which decodes every frame as a [com.jarvis.app.data.chat.MessageDto] before
     * dispatching and would silently drop this one on the failed decode. A `SharedFlow`, not a
     * `StateFlow`: like [reconnected], every beat is its own edge, not a level — a repeat of the
     * same `ttl_ms` is still a fresh "still working" signal, and collapsing equal consecutive
     * values (a `StateFlow`'s conflation) would silently drop a heartbeat whose entire job is to
     * keep restating itself. A frame that fails to parse is dropped, not thrown — one malformed
     * beat must not tear down the stream.
     */
    val thinking: SharedFlow<Long> = _thinking.asSharedFlow()

    private val _messageArrived = MutableSharedFlow<Unit>(replay = 0, extraBufferCapacity = 1)

    /**
     * Fires once per persisted `message_created` frame, alongside [handler]'s own ordinary
     * cache write for it. `ChatViewModel.onMessageArrived` retires the thinking indicator's flag
     * on it — both a still-pending grace-delayed show (which is what keeps a sub-second turn from
     * ever drawing anything) and one already set.
     *
     * That this can fire ahead of the reply actually being on screen does not matter: the Room
     * write behind the frame is done by the time it fires, but Paging still has to invalidate,
     * reload and recompose before the reply appears — and the indicator is drawn inside whichever
     * row is newest rather than as a row of its own, so what it *looks* like is settled by the
     * rows, not by this flag. Clearing a few frames early costs nothing visible. See
     * `ChatViewModel.isThinking` and `chat.md` for why that separation is the point.
     *
     * The wire still carries no dedicated "turn ended" event — [thinking]'s own `ttl_ms` is what
     * closes the indicator when no reply ever comes (a killed agent).
     */
    val messageArrived: SharedFlow<Unit> = _messageArrived.asSharedFlow()

    suspend fun run() {
        runMutex.withLock {
            while (currentCoroutineContext().isActive) {
                val active = session.currentSession() ?: return
                try {
                    catchUp(active.connection.baseUrl, active.token)
                    reconcileOpenMessages(active.connection.baseUrl, active.token)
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
     * An update the app never saw must still be reconciled — a ✓✓ stamp, or a block's
     * resolution. Either one reaches us only as a live `message_updated`, so a device that was not
     * listening when it happened keeps drawing the row as it was: a message stuck at ✓ the agent
     * has long had, or a live button the hub already refuses (architecture §5's terminal-state
     * rule — the fix there is honesty, not correctness). `since_id` cannot find these on its own —
     * an update bumps `updated_at`, never `id` — so this asks the cache which rows it holds are
     * still open, and refetches exactly those by id. `internal` for the same reason [catchUp] is —
     * testable without a socket.
     *
     * Safe to run any number of times, in any order against the live stream: every update is
     * monotonic (✓✓ never reverts, a resolved block never reopens), so a refetch and an event for
     * the same row converge. That is what lets [listen] run it again after the attach.
     *
     * Best-effort per id, like [catchUp]'s own gap-fill: one failed refetch is left exactly as it
     * was rather than aborting the rest, and the next reconnect's pass tries again.
     */
    internal suspend fun reconcileOpenMessages(baseUrl: String, token: String) {
        for (id in cache.openMessageIds()) {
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
        reconcileOpenMessages(active.connection.baseUrl, active.token)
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
        //
        // **UNDISPATCHED and IO together, and it needs both.** `close()` tears down a socket, so
        // it is network work and must not run on the main thread — this is launched from
        // `viewModelScope`, which is `Main.immediate`. UNDISPATCHED still runs the body inline
        // here up to `awaitCancellation()`, which is what guarantees the closer is *installed*
        // before the read below starts rather than racing a dispatch to get there; nothing before
        // that suspension touches the socket. The resume after cancellation then lands on IO,
        // which is where the close actually happens.
        val closer = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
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
                // Refetch-then-attach leaves a window between the pre-attach pass and this point,
                // and an update published inside it reached no subscriber. It is not rare: a queued
                // offline send flushes the moment the network returns, the agent acks it within a
                // second, and the stream is still backing off — so its ✓✓ lands exactly here. Now
                // that we are attached, anything later arrives live; this pass catches the rest.
                // Launched beside the read loop rather than ahead of it so live events are not held
                // behind N refetches. It is cancelled with the stream, though a request already in
                // flight is a blocking call and finishes first (bounded by the HTTP call timeout),
                // so a fault or a stop can wait that long before [listen] returns.
                launch { reconcileOpenMessages(baseUrl, token) }
                while (isActive) {
                    val event = eventSource.readMessage() // skips comments/keepalives; throws on fault
                    when (event.eventName) {
                        EVENT_AGENT_THINKING -> parseThinkingBeat(event.data)?.let { _thinking.tryEmit(it) }
                        ChatEventHandler.EVENT_MESSAGE_CREATED -> {
                            handler.handle(event.eventName, event.data)
                            _messageArrived.tryEmit(Unit)
                        }
                        else -> handler.handle(event.eventName, event.data)
                    }
                }
            }
        } finally {
            closer.cancel()
            // Back on the caller's dispatcher by now — `withContext` above has returned — and that
            // caller is `viewModelScope`, so this close was doing socket teardown on the main
            // thread. NonCancellable because the usual way to arrive here IS cancellation, and a
            // `withContext` in a cancelled scope would throw before closing anything, leaking the
            // connection the whole block exists to release.
            withContext(NonCancellable + Dispatchers.IO) { eventSource.close() }
        }
    }

    companion object {
        private const val RECONNECT_DELAY_MS = 3_000L
        private const val READ_TIMEOUT_S = 30L
        private const val EVENT_AGENT_THINKING = "agent_thinking"
    }
}

@Serializable
private data class ThinkingBeatDto(@SerialName("ttl_ms") val ttlMs: Long)

private fun parseThinkingBeat(data: String): Long? =
    runCatching { protocolJson.decodeFromString(ThinkingBeatDto.serializer(), data).ttlMs }.getOrNull()
