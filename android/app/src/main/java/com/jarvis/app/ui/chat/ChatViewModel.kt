package com.jarvis.app.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.paging.ExperimentalPagingApi
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.chat.HistoryApi
import com.jarvis.app.data.chat.MessageRemoteMediator
import com.jarvis.app.data.events.EventStream
import com.jarvis.app.data.outbox.Outbox
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

/**
 * The chat thread as a stream of [PagingData], plus the send path.
 *
 * The list is served from SQLite by Room's `PagingSource`; the [MessageRemoteMediator]
 * tops the cache up from the hub. Sending stages a QUEUED row and hands the durable
 * [Outbox] the work — the row's own delivery state (clock → ✓) is what the list reflects
 * as the send is reconciled, so there is no separate send-state to hold here.
 */
@OptIn(ExperimentalPagingApi::class)
class ChatViewModel(
    private val cache: MessageCache,
    history: HistoryApi,
    session: SessionRepository,
    private val outbox: Outbox,
    private val eventStream: EventStream,
) : ViewModel() {

    val messages: Flow<PagingData<CachedMessage>> = Pager(
        config = PagingConfig(
            pageSize = HistoryApi.PAGE_SIZE,
            // Prefetch the next older page a full extra page ahead of the scroll edge.
            // A backfill writes to Room, which invalidates the PagingSource and forces a
            // reload; at the default distance (one page) a fast fling outruns the load and
            // catches that reload re-rendering on screen. Loading two pages ahead keeps the
            // write — and its reload — off-screen, so the fling stays smooth.
            prefetchDistance = HistoryApi.PAGE_SIZE * 2,
            enablePlaceholders = false,
        ),
        remoteMediator = MessageRemoteMediator(cache, history, session),
        pagingSourceFactory = { cache.pagingSource() },
    ).flow.cachedIn(viewModelScope)

    private var streamJob: Job? = null

    /** Open the live stream while the chat is foreground. Idempotent — a re-start is a no-op. */
    fun connect() {
        if (streamJob?.isActive == true) return
        streamJob = viewModelScope.launch { eventStream.run() }
    }

    /** Drop the stream when the chat leaves the foreground; cancelling closes the connection. */
    fun disconnect() {
        streamJob?.cancel()
        streamJob = null
    }

    /** Stage the message at the clock and hand it to the outbox. Blank drafts do nothing. */
    fun send(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val clientMsgId = UUID.randomUUID().toString()
        viewModelScope.launch {
            val row = cache.stageOutgoing(clientMsgId, trimmed)
            // The staged row's createdAt is the compose time — the client_ts sent to the hub.
            outbox.enqueue(clientMsgId = clientMsgId, clientTs = row.createdAt, text = trimmed)
        }
    }

    /**
     * Advance the read cursor to [serverId] as the reader scrolls it into view (§6c). Monotonic
     * in the cache, so a smaller id — a scroll back up — never rewinds read state.
     */
    fun markRead(serverId: Int) {
        viewModelScope.launch { cache.markRead(serverId) }
    }

    /** Re-queue a failed send. Reuses the id, so the hub finishes the send rather than repeating it. */
    fun retry(row: CachedMessage) {
        val clientMsgId = row.clientMsgId ?: return
        viewModelScope.launch {
            cache.markQueued(clientMsgId)
            outbox.enqueue(clientMsgId = clientMsgId, clientTs = row.createdAt, text = row.text, replace = true)
        }
    }

    companion object {
        fun factory(
            cache: MessageCache,
            history: HistoryApi,
            session: SessionRepository,
            outbox: Outbox,
            eventStream: EventStream,
        ) = viewModelFactory {
            initializer { ChatViewModel(cache, history, session, outbox, eventStream) }
        }
    }
}
