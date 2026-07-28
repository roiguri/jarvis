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
import com.jarvis.app.data.chat.CommandDto
import com.jarvis.app.data.chat.CommandsCache
import com.jarvis.app.data.chat.HistoryApi
import com.jarvis.app.data.chat.MessageRemoteMediator
import com.jarvis.app.data.events.EventStream
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.outbox.Outbox
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.ui.chat.attachments.MediaPreviewState
import com.jarvis.app.ui.chat.attachments.PickedFile
import com.jarvis.app.ui.chat.attachments.addPickedFiles
import com.jarvis.app.ui.chat.attachments.cancelDiscard
import com.jarvis.app.ui.chat.attachments.mediaPreviewFor
import com.jarvis.app.ui.chat.attachments.removeCurrentPick
import com.jarvis.app.ui.chat.attachments.removePickedFile
import com.jarvis.app.ui.chat.attachments.requestDiscard
import com.jarvis.app.ui.chat.attachments.withCurrentIndex
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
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
    private val session: SessionRepository,
    private val outbox: Outbox,
    private val eventStream: EventStream,
    private val commandsCache: CommandsCache,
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

    /**
     * The read cursor snapshotted when the chat was entered — the boundary the divider is drawn
     * from, held for the whole visit (§6c) even as advance-on-read moves the live cursor past it.
     * Recomputed only next visit (a new ViewModel). Null until the read resolves; 0 on a fresh
     * cache, where the divider suppresses itself. The COUNT is derived live from the rows, so a
     * message synced by the entry refresh — a hair after this is read — is still counted.
     */
    val readSnapshot: StateFlow<Int?> = MutableStateFlow<Int?>(null).also { flow ->
        viewModelScope.launch { flow.value = cache.lastReadId() }
    }.asStateFlow()

    /**
     * The signed-in `base_url`, resolved once for the life of this ViewModel — what an image
     * cell needs to form its attachment URL client-side (architecture §6). Null only for the
     * one frame before the session resolves; the attachment slot degrades a null to its
     * placeholder rather than crashing, so there is nothing for the screen to gate on.
     */
    val baseUrl: StateFlow<String?> = MutableStateFlow<String?>(null).also { flow ->
        viewModelScope.launch { flow.value = session.currentSession()?.connection?.baseUrl }
    }.asStateFlow()

    /**
     * True once THIS visit's initial catch-up has landed every message the hub has, so the open
     * position can be decided without racing a still-in-flight sync. Cleared here at construction —
     * before any UI effect reads it — because the [EventStream] is a process-wide singleton whose
     * flag would otherwise still read `true` from the previous visit. The unread messages that
     * decide the landing often arrive through this catch-up, not Paging's own load.
     */
    val caughtUp: StateFlow<Boolean> = eventStream.also { it.beginSession() }.caughtUp

    /**
     * How many messages are newer than the read cursor, live off Room. The landing reads it to
     * tell "no unread" from "unread not merged yet" the instant a catch-up writes — Room updates
     * on the write, ahead of Paging's reload. The jump-FAB's badge will read the same flow.
     */
    val unreadCount: Flow<Int> = cache.unreadCountFlow()

    /** The read cursor, live — where `readSnapshot` is frozen for the visit, this one moves. */
    val lastReadId: Flow<Int> = cache.lastReadIdFlow()

    /**
     * The agent-declared commands the slash menu lists. Empty until [loadCommandsIfNeeded]
     * resolves them, and fixed for the rest of the process after that — [CommandsCache] holds
     * the one fetch this process ever makes.
     */
    private val commandsFlow = MutableStateFlow<List<CommandDto>>(emptyList())
    val commands: StateFlow<List<CommandDto>> = commandsFlow.asStateFlow()

    private var commandsLoadStarted = false

    /**
     * Fetches the slash menu's commands the first time the draft could plausibly need them —
     * the screen calls this once the draft starts with `/`, not on every chat open. A call
     * after the first is a no-op; [CommandsCache] itself never fetches twice either, so this
     * guard only spares a redundant coroutine launch, not a redundant network round-trip.
     */
    fun loadCommandsIfNeeded() {
        if (commandsLoadStarted) return
        commandsLoadStarted = true
        viewModelScope.launch {
            val active = session.currentSession() ?: return@launch
            commandsFlow.value = commandsCache.commands(active.connection.baseUrl, active.token)
        }
    }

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

    /**
     * The composer's own staged-document chip row (Files, not Photos/Camera — those stage in
     * [mediaPreview] instead, the design's own split between the two composition paths). Held
     * here for the same reason [mediaPreview] is: a rotation recreates `ChatScreen` from scratch,
     * and only a ViewModel-owned list survives that to keep the chips typed-and-caption-pending
     * documents were staged for rather than discarding them.
     */
    private val stagedDocumentsFlow = MutableStateFlow<List<PickedFile>>(emptyList())
    internal val stagedDocuments: StateFlow<List<PickedFile>> = stagedDocumentsFlow.asStateFlow()

    /**
     * Appends freshly picked documents to the composer's chip row, capped at the per-message
     * limit ([addPickedFiles]) — returns how many the cap left out, so the caller can say so out
     * loud (§7b) rather than silently dropping the tail.
     */
    internal fun addStagedDocuments(picks: List<PickedFile>): Int {
        val update = addPickedFiles(stagedDocumentsFlow.value, picks)
        stagedDocumentsFlow.value = update.files
        return update.droppedByCap
    }

    /** The chip's own ✕ — drops exactly the one document tapped, leaving the rest staged. */
    fun removeStagedDocument(localId: String) {
        stagedDocumentsFlow.update { removePickedFile(it, localId) }
    }

    /** Stage one outbound row and hand it to the outbox — the one path every send funnels
     * through, whatever picked it: a bare text message, a media-preview bundle, or the
     * composer's own staged documents ([send]). [MessageSender] only ever needs "one row,
     * however many parts", never a kind-specific fork. */
    private fun stageAndEnqueue(text: String, pendingAttachments: List<PendingAttachment> = emptyList()) {
        val clientMsgId = UUID.randomUUID().toString()
        viewModelScope.launch {
            val row = cache.stageOutgoing(clientMsgId, text, pendingAttachments)
            // The staged row's createdAt is the compose time — the client_ts sent to the hub.
            outbox.enqueue(clientMsgId = clientMsgId, clientTs = row.createdAt, text = text)
        }
    }

    /**
     * The composer's own send button. A plain draft sends as before; a draft with documents
     * staged in the chip row rides the same outbound row as its attachments, with the draft
     * itself as the caption — blank allowed once a document is staged (a bare-attachment
     * message is valid, architecture §5), the same rule [sendMediaPreview] already follows for a
     * media bundle. A no-op only when there is neither text nor a staged document to send.
     * Clears the staged chip row on send, mirroring [sendMediaPreview]'s own clear of the preview.
     */
    fun send(text: String) {
        val trimmed = text.trim()
        val documents = stagedDocumentsFlow.value
        if (trimmed.isEmpty() && documents.isEmpty()) return
        stageAndEnqueue(trimmed, documents.map { it.attachment })
        if (documents.isNotEmpty()) stagedDocumentsFlow.value = emptyList()
    }

    /**
     * The mic's own send path — a release hands the finished take straight here
     * (`ChatScreen`'s own `onRecordRelease`), with no intermediate staging state to hold or
     * clear: the mic only ever shows on an empty composer, so a voice note never carries typed
     * text (architecture §5 permits a bare-attachment message).
     */
    fun sendVoiceNote(pending: PendingAttachment) {
        stageAndEnqueue(text = "", pendingAttachments = listOf(pending))
    }

    /**
     * Advance the read cursor to [serverId] as the reader scrolls it into view (§6c). Monotonic
     * in the cache, so a smaller id — a scroll back up — never rewinds read state.
     *
     * Waits for the entry snapshot first. Both fire the instant the chat opens — the snapshot
     * reads the cursor's pre-advance value, this advances it — and without ordering them the
     * snapshot can read the already-advanced cursor, so the divider is drawn from "everything read"
     * and never appears. The snapshot must observe the cursor before this moves it.
     */
    fun markRead(serverId: Int) {
        viewModelScope.launch {
            readSnapshot.first { it != null }
            cache.markRead(serverId)
        }
    }

    /** Re-queue a failed send. Reuses the id, so the hub finishes the send rather than repeating it. */
    fun retry(row: CachedMessage) {
        val clientMsgId = row.clientMsgId ?: return
        viewModelScope.launch {
            cache.markQueued(clientMsgId)
            outbox.enqueue(clientMsgId = clientMsgId, clientTs = row.createdAt, text = row.text, replace = true)
        }
    }

    /**
     * The failed-message footer's own confirm — which [CachedMessage.localId] it is raised for,
     * or null while nothing is pending. Held here rather than remembered in `ChatScreen` for the
     * same reason [mediaPreview]'s own confirm is: a rotation must reopen on the dialog still up,
     * not silently drop it and let the tap that raised it be forgotten.
     *
     * The confirm itself is load-bearing, not decoration: the failed-message footer is exactly
     * where a retry-tap habit lands, so a tap there must land on a question rather than on the
     * delete directly — see [MessageCache.discard]'s own doc for why nothing recovers a row once
     * this confirms.
     */
    private val discardTargetFlow = MutableStateFlow<Long?>(null)
    val discardTarget: StateFlow<Long?> = discardTargetFlow.asStateFlow()

    /** The footer's "Discard" tap — raises the confirm rather than deleting outright. Only ever
     * called for a FAILED row; [MessageCache.discard]'s own guard is what makes that true
     * regardless of what this call site assumes. */
    fun requestMessageDiscard(localId: Long) {
        discardTargetFlow.value = localId
    }

    /** Keep the message — drops the pending confirm, nothing deleted. */
    fun cancelMessageDiscard() {
        discardTargetFlow.value = null
    }

    /** The confirm's own "Discard" — removes the row and closes the confirm. */
    fun confirmMessageDiscard() {
        val target = discardTargetFlow.value ?: return
        discardTargetFlow.value = null
        viewModelScope.launch { cache.discard(target) }
    }

    /**
     * The fullscreen media preview a Photo Picker bundle opens into — `null` when closed. Held
     * here, not `remember`ed in the composable, so a rotation (which recreates the whole screen)
     * reopens on the exact same picks, page and caption rather than discarding them. Every
     * transition below is a thin wrapper over a pure function in `ui.chat.attachments` — the
     * state class and its transitions are what carry the actual logic and what the unit tests
     * exercise directly, the same split `SlashMenuState`/`AttachSheetState` already follow.
     */
    private val mediaPreviewFlow = MutableStateFlow<MediaPreviewState?>(null)
    internal val mediaPreview: StateFlow<MediaPreviewState?> = mediaPreviewFlow.asStateFlow()

    /** Opens the preview on a fresh batch of picks — a no-op when the picker returned none. */
    fun openMediaPreview(picks: List<PendingAttachment>) {
        mediaPreviewFor(picks)?.let { mediaPreviewFlow.value = it }
    }

    /** Tracks the carousel's own settled page (never a live, in-flight one — the caller only
     * ever reports a pager's `settledPage`), so a rotation reopens on the same slide. */
    fun setMediaPreviewIndex(index: Int) {
        mediaPreviewFlow.update { it?.let { state -> withCurrentIndex(state, index) } }
    }

    fun setMediaPreviewCaption(caption: String) {
        mediaPreviewFlow.update { it?.copy(caption = caption) }
    }

    /** Drops the CURRENT pick, closing the preview outright once the last one is gone — the one
     * exit that does NOT go through [requestCloseMediaPreview]: emptying the bundle is the
     * deliberate act, not an accidental one to guard against. */
    fun removeCurrentMediaPreviewPick() {
        mediaPreviewFlow.update { it?.let(::removeCurrentPick) }
    }

    /** The top-bar arrow and system Back both land here — raises the leave-confirm rather than
     * closing outright, since every pick staged here is real work with nowhere else it survives. */
    fun requestCloseMediaPreview() {
        mediaPreviewFlow.update { it?.let(::requestDiscard) }
    }

    /** Keep editing — drops the pending confirm, leaving the preview exactly as it was. */
    fun cancelCloseMediaPreview() {
        mediaPreviewFlow.update { it?.let(::cancelDiscard) }
    }

    /** The confirm's own "Discard" — drops whatever was staged, with nothing sent. */
    fun closeMediaPreview() {
        mediaPreviewFlow.value = null
    }

    /**
     * The send FAB, once `ChatScreen`'s own size pre-check (`oversizedPick`) has already let
     * every pick through. [stageAndEnqueue]s [state]'s picks as one outbound row, skipping
     * [send]'s blank-text guard: a bare-image message is valid (architecture §5), and
     * [MediaPreviewState.picks] is never empty while the preview is open. Closes the preview
     * immediately — the point of tapping send is that the preview goes away, not that it waits
     * on the network first.
     */
    internal fun sendMediaPreview(state: MediaPreviewState) {
        stageAndEnqueue(state.caption.trim(), state.picks)
        closeMediaPreview()
    }

    companion object {
        fun factory(
            cache: MessageCache,
            history: HistoryApi,
            session: SessionRepository,
            outbox: Outbox,
            eventStream: EventStream,
            commandsCache: CommandsCache,
        ) = viewModelFactory {
            initializer { ChatViewModel(cache, history, session, outbox, eventStream, commandsCache) }
        }
    }
}
