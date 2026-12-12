package com.jarvis.app.ui.chat

import android.os.SystemClock
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.paging.ExperimentalPagingApi
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.cachedIn
import com.jarvis.app.data.actions.ActionsApi
import com.jarvis.app.data.attachments.PhotoEditRenderer
import com.jarvis.app.data.attachments.VideoEditor
import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.Pin
import com.jarvis.app.data.chat.CommandDto
import com.jarvis.app.data.chat.CommandsCache
import com.jarvis.app.data.chat.HistoryApi
import com.jarvis.app.data.chat.HistoryWalk
import com.jarvis.app.data.chat.MessageRemoteMediator
import com.jarvis.app.data.chat.WalkOutcome
import com.jarvis.app.data.composer.ComposerDraft
import com.jarvis.app.data.composer.ComposerLanding
import com.jarvis.app.data.composer.ComposerRequest
import com.jarvis.app.data.composer.appendedDraft
import com.jarvis.app.data.connect.ContractGuard
import com.jarvis.app.data.connect.HealthApi
import com.jarvis.app.data.connect.HistoryEpochStore
import com.jarvis.app.data.connect.RebuildVerdict
import com.jarvis.app.data.events.EventStream
import com.jarvis.app.data.linkpreview.LinkPreviewSource
import com.jarvis.app.data.model.ATTACHMENT_MAX_BYTES
import com.jarvis.app.data.model.ATTACHMENT_MIME_ALLOWLIST
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.attachmentKindForMime
import com.jarvis.app.data.model.isVideoMime
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.outbox.MessageSubmitter
import com.jarvis.app.data.outbox.Outbox
import com.jarvis.app.data.push.NotifiedCursorStore
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.voice.AndroidVoiceRecorderEngine
import com.jarvis.app.data.voice.MediaMetadataDurationProbe
import com.jarvis.app.data.voice.VOICE_NOTE_MAX_DURATION_MS
import com.jarvis.app.data.voice.VOICE_NOTE_TICK_MS
import com.jarvis.app.data.voice.VOICE_WAVEFORM_BAR_COUNT
import com.jarvis.app.data.voice.VOICE_WAVEFORM_POLLS_PER_BAR
import com.jarvis.app.data.voice.VOICE_WAVEFORM_POLL_MS
import com.jarvis.app.data.voice.VoiceRecorder
import com.jarvis.app.data.voice.VoiceRecorderState
import com.jarvis.app.data.voice.peakBarHeight
import com.jarvis.app.data.voice.resolveVoiceNoteDurationMs
import com.jarvis.app.ui.chat.attachments.CropAspect
import com.jarvis.app.ui.chat.attachments.CropRect
import com.jarvis.app.ui.chat.attachments.EditorTool
import com.jarvis.app.ui.chat.attachments.MediaPreviewState
import com.jarvis.app.ui.chat.attachments.PenSize
import com.jarvis.app.ui.chat.attachments.PenStroke
import com.jarvis.app.ui.chat.attachments.PickedFile
import com.jarvis.app.ui.chat.attachments.PreviewExit
import com.jarvis.app.ui.chat.attachments.StagingOutcome
import com.jarvis.app.ui.chat.attachments.TrimRange
import com.jarvis.app.ui.chat.attachments.addEditorStroke
import com.jarvis.app.ui.chat.attachments.addPickedFiles
import com.jarvis.app.ui.chat.attachments.addPicksToPreview
import com.jarvis.app.ui.chat.attachments.applyPhotoEdit
import com.jarvis.app.ui.chat.attachments.applyTrim
import com.jarvis.app.ui.chat.attachments.cancelDiscard
import com.jarvis.app.ui.chat.attachments.captionFocusConsumed
import com.jarvis.app.ui.chat.attachments.closePhotoEditor
import com.jarvis.app.ui.chat.attachments.closeTrimEditor
import com.jarvis.app.ui.chat.attachments.draftAfterPreview
import com.jarvis.app.ui.chat.attachments.editedPicks
import com.jarvis.app.ui.chat.attachments.editorSaveFailed
import com.jarvis.app.ui.chat.attachments.editorSaving
import com.jarvis.app.ui.chat.attachments.isEdited
import com.jarvis.app.ui.chat.attachments.isWholeVideo
import com.jarvis.app.ui.chat.attachments.keepEditing
import com.jarvis.app.ui.chat.attachments.localFileUri
import com.jarvis.app.ui.chat.attachments.mediaPreviewFor
import com.jarvis.app.ui.chat.attachments.markTrimPrompted
import com.jarvis.app.ui.chat.attachments.openPhotoEditor
import com.jarvis.app.ui.chat.attachments.openTrimEditor
import com.jarvis.app.ui.chat.attachments.originalPick
import com.jarvis.app.ui.chat.attachments.partitionSendable
import com.jarvis.app.ui.chat.attachments.redoEditorStroke
import com.jarvis.app.ui.chat.attachments.removeCurrentPick
import com.jarvis.app.ui.chat.attachments.removePickedFile
import com.jarvis.app.ui.chat.attachments.requestDiscard
import com.jarvis.app.ui.chat.attachments.requestEditorCancel
import com.jarvis.app.ui.chat.attachments.resetEditorCrop
import com.jarvis.app.ui.chat.attachments.resetTrimWork
import com.jarvis.app.ui.chat.attachments.revertEditorWork
import com.jarvis.app.ui.chat.attachments.trimCutStopped
import com.jarvis.app.ui.chat.attachments.trimProgress
import com.jarvis.app.ui.chat.attachments.trimSaveFailed
import com.jarvis.app.ui.chat.attachments.trimSaving
import com.jarvis.app.ui.chat.attachments.undoEditorStroke
import com.jarvis.app.ui.chat.attachments.withCropAspect
import com.jarvis.app.ui.chat.attachments.withCurrentIndex
import com.jarvis.app.ui.chat.attachments.withEditorCrop
import com.jarvis.app.ui.chat.attachments.withEditorTool
import com.jarvis.app.ui.chat.attachments.withEditorWork
import com.jarvis.app.ui.chat.attachments.withPen
import com.jarvis.app.ui.chat.attachments.withTrimWork
import com.jarvis.app.ui.chat.blocks.BlockTapState
import java.io.File
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The chat thread as a stream of [PagingData], plus the send path.
 *
 * The list is served from SQLite by Room's `PagingSource`; the [MessageRemoteMediator]
 * tops the cache up from the hub. Sending stages a QUEUED row and hands the durable
 * [Outbox] the work — the row's own delivery state (clock → ✓) is what the list reflects
 * as the send is reconciled, so there is no separate send-state to hold here.
 */
@OptIn(ExperimentalPagingApi::class, ExperimentalCoroutinesApi::class)
class ChatViewModel internal constructor(
    private val cache: MessageCache,
    private val history: HistoryApi,
    private val session: SessionRepository,
    private val outbox: Outbox,
    private val eventStream: EventStream,
    private val commandsCache: CommandsCache,
    private val actionsApi: ActionsApi,
    healthApi: HealthApi,
    historyEpochStore: HistoryEpochStore,
    // Reset alongside the rest of `onHistoryRebuilt`'s world-invalidation, not threaded
    // through a callback: unlike `Notifier`, this is a plain DataStore-backed store with no
    // dependency back on this ViewModel's own collaborators.
    private val notifiedCursorStore: NotifiedCursorStore,
    private val composerDraft: ComposerDraft,
    private val photoEditRenderer: PhotoEditRenderer,
    private val videoEditor: VideoEditor,
    // The two defaults below are exactly production behaviour — real recorder, real IO
    // dispatcher. They exist as parameters, not hardcoded, for the same reason `VoiceRecorder`'s
    // own constructor already takes suppliers instead of resolving them itself: a test needs to
    // swap the encoder for `VoiceRecorderTest`'s own `FakeVoiceRecorderEngine`, drive the clock it
    // controls through that same recorder, and run the recorder's `Dispatchers.IO` hops
    // synchronously — the same reasoning `RoomMessageCache`'s own injectable `ioDispatcher` already
    // gives this file's tests for exactly this class of race (a real dispatcher hop is invisible to
    // `advanceUntilIdle()`). There is no separate clock parameter here: [VoiceRecorder.elapsedMs]
    // is the one place that math happens now, so nothing in this class reads a clock of its own.
    private val voiceRecorderFactory: (cacheDir: () -> File) -> VoiceRecorder = { dir ->
        VoiceRecorder(
            cacheDir = dir,
            engineFactory = { AndroidVoiceRecorderEngine() },
            elapsedRealtimeMs = { SystemClock.elapsedRealtime() },
        )
    },
    private val voiceIoDispatcher: CoroutineDispatcher = Dispatchers.IO,
    // Defaults to a submitter built from this same cache/outbox pair, so a test that constructs
    // this class directly (never through [factory]) still shares them, exactly as
    // [stageAndEnqueue] did before this was pulled out.
    private val submitter: MessageSubmitter = MessageSubmitter(cache, outbox),
    // Epoch milliseconds. Injected so a test can drive pin expiry on its own virtual clock.
    private val nowMs: () -> Long = System::currentTimeMillis,
    // No previews unless one is passed: [factory] hands in the phone's own, and a test that is not
    // about previews never fetches anything.
    private val linkPreviews: LinkPreviewSource = LinkPreviewSource { null },
    // Where the draft is parsed for its links — off Main in production, and the test scheduler in
    // a test, for the same reason [voiceIoDispatcher] is a parameter.
    private val linkPreviewParseDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    /**
     * Pages history back until a searched message is cached. Built here from collaborators
     * this class already holds rather than injected, because it owns no state of its own —
     * it is the cache and the history API, walked.
     */
    private val historyWalk = HistoryWalk(cache, history)

    private val _focus = MutableStateFlow<FocusRequest?>(null)

    /**
     * Where the thread has been asked to land, or why it cannot.
     *
     * **The screen clears this, not this class**, and the distinction is the whole reason it
     * is a request rather than a position: only the screen knows when the scroll has actually
     * happened, and clearing it any earlier would drop a landing that never occurred. Left
     * uncleared it would re-land on every recomposition and fight whatever the reader did
     * next. See `docs/design/chat.md`.
     */
    val focus: StateFlow<FocusRequest?> = _focus.asStateFlow()

    /**
     * Land the thread on [id], paging history back until it is cached.
     *
     * No in-flight state is published while the walk runs. Whether the wait needs one is a
     * question about how it feels on a real thread, and a flag nothing reads is what
     * CLAUDE.md forbids — so it arrives with the thing that would draw it, or not at all.
     */
    private var focusWalk: Job? = null

    fun focusMessage(id: Int) {
        // An explicit ask for a message ends a pending open-landing on the spot: left running, it
        // keeps re-deciding as the list reloads and scrolls toward the unread band while this
        // landing scrolls to the target, and the two drag the list through unloaded rows.
        land()
        // A second tap before a slow walk resolves takes the slot outright. Without the
        // cancel the two race to write the focus, and the SLOWER walk wins by landing last —
        // the same shape SearchViewModel's term cancel exists for.
        focusWalk?.cancel()
        focusWalk = viewModelScope.launch {
            val active = session.currentSession()
            if (active == null) {
                _focus.value = FocusRequest.Unavailable("You are not signed in.")
                return@launch
            }
            _focus.value = when (
                val outcome = historyWalk.ensureCached(
                    baseUrl = active.connection.baseUrl,
                    token = active.token,
                    targetId = id,
                )
            ) {
                // The walk said the row is cached, so a missing position is the one thing left
                // to say out loud.
                WalkOutcome.Reached -> positionOf(id)?.let { FocusRequest.At(id, it) }
                    ?: FocusRequest.Unavailable("Jarvis couldn't open that message.")
                WalkOutcome.OutOfReach ->
                    FocusRequest.Unavailable("Jarvis can't reach that far back.")
                is WalkOutcome.Failed -> FocusRequest.Unavailable(outcome.message)
            }
        }
    }

    /** A tap on a bubble's quote lands the original through the same entry a search hit uses. */
    fun onQuoteTap(quote: ReplyQuote) = focusMessage(quote.id)

    /**
     * The absolute list position of [id] right now, or null if it is not cached. The landing asks
     * again when a live arrival has moved the message since the first answer.
     */
    suspend fun positionOf(id: Int): Int? = cache.indexOf(id)

    /** Claimed by the screen once it has landed — or once it has shown why it could not. */
    fun clearFocus() {
        _focus.value = null
    }

    /** Claims [request] only if it is still the one standing: a tap published while the previous
     * landing was finishing must not be cleared by that landing before it has run. */
    fun clearFocus(request: FocusRequest) {
        _focus.compareAndSet(request, null)
    }

    /**
     * The paged read: Room's own source with placeholders on, so every message holds a stable
     * absolute position and an unloaded one is a null slot rather than a missing row. It is
     * built once and never rebuilt — see `docs/design/chat.md`.
     */
    val messages: Flow<PagingData<CachedMessage>> = Pager(
        config = threadPagingConfig(),
        remoteMediator = MessageRemoteMediator(cache, history, session),
        pagingSourceFactory = { cache.pagingSource() },
    ).flow.cachedIn(viewModelScope)

    private var streamJob: Job? = null

    /**
     * The read cursor snapshotted at the start of the CURRENT visit — the boundary the divider is
     * drawn from, held while advance-on-read moves the live cursor past it (§6c). Re-snapshotted by
     * [onChatForegroundReturn] on every genuine foreground return, not only the first: a boundary
     * captured once and held for the ViewModel's whole life goes stale the moment a background-and-
     * return happens hours or days later, and would draw the divider from a boundary that no longer
     * answers "since you last looked". Null both before the very first visit's read resolves and
     * for the brief gap [onChatForegroundReturn] opens between a return starting and its fresh
     * snapshot landing: the divider-decision effect already treats null as "wait", which is exactly
     * right for that gap too — deciding from the PREVIOUS visit's boundary there would draw the
     * divider against a stale one. 0 on a fresh cache, where the divider suppresses itself.
     */
    private val readSnapshotFlow = MutableStateFlow<Int?>(null)
    val readSnapshot: StateFlow<Int?> = readSnapshotFlow.asStateFlow()

    /**
     * Where the unread band sits for the CURRENT visit — the first received message past
     * [readSnapshot], found in Room rather than in whatever is loaded, with its absolute position.
     * Written exactly where [readSnapshot] is (a genuine return, a history rebuild) and always
     * BEFORE it: a non-null snapshot therefore implies the boundary for that snapshot is already
     * here. Null while the snapshot is null. Mid-visit arrivals and reads never move it; the one
     * later write is [refreshBoundary], which re-reads the same snapshot after the catch-up merge
     * and so can only fill in a boundary the pre-merge cache did not yet hold, or correct its
     * position for newer rows that arrived since. Held here so a rotation keeps it.
     */
    private val unreadBoundaryFlow = MutableStateFlow<UnreadBoundary?>(null)
    val unreadBoundary: StateFlow<UnreadBoundary?> = unreadBoundaryFlow.asStateFlow()

    private suspend fun resolveBoundary(snapshot: Int): UnreadBoundary {
        val anchored = cache.hasReadAnchor(snapshot)
        val id = if (anchored) cache.firstUnreadId(snapshot) else null
        val position = id?.let { cache.indexOf(it) }
        return if (id != null && position != null) {
            UnreadBoundary(id, position, hasReadAnchor = true)
        } else {
            UnreadBoundary(serverId = null, position = -1, hasReadAnchor = anchored)
        }
    }

    /** Takes the visit's snapshot and its boundary together, boundary first — see [unreadBoundary]. */
    private suspend fun snapshotVisit() {
        val snapshot = cache.lastReadId()
        unreadBoundaryFlow.value = resolveBoundary(snapshot)
        readSnapshotFlow.value = snapshot
    }

    /**
     * Re-reads the boundary against this visit's own frozen snapshot, from Room, and returns it —
     * the landing decision's call once [caughtUp] is true. The unread that decide a landing
     * usually arrive through the catch-up, after [snapshotVisit] ran, so the visit-start answer
     * can still be "nothing unread" or hold a position the merge has since pushed down. Like
     * [unreadCountNow] it is post-merge by construction when called after `caughtUp`. Null while no
     * snapshot is held; a visit that restarted while this ran keeps its own boundary.
     */
    suspend fun refreshBoundary(): UnreadBoundary? {
        val snapshot = readSnapshotFlow.value ?: return null
        val fresh = resolveBoundary(snapshot)
        if (readSnapshotFlow.value != snapshot) return unreadBoundaryFlow.value
        unreadBoundaryFlow.value = fresh
        return fresh
    }

    /**
     * The oldest message past the LIVE read cursor and its absolute position, or null when
     * nothing is unread — the jump-FAB's first-tap target. Read from Room, so a run longer than
     * the loaded window still has a target, and it tracks the cursor as advance-on-read moves it.
     */
    suspend fun oldestUnreadTarget(): Pair<Int, Int>? {
        val id = cache.firstUnreadId(cache.lastReadId()) ?: return null
        return cache.indexOf(id)?.let { id to it }
    }

    /**
     * Whether the CURRENT visit has already decided where to land. `ChatScreen` calls [land] once
     * [ReadSession.decideLanding] resolves; [onChatForegroundReturn] clears it on every genuine
     * return. Held here, not `remember`ed in the composable — a rotation recreates `ChatScreen`
     * from scratch, and only a ViewModel-owned flag survives that to hold the landing rather than
     * re-deciding it against a boundary that has since moved.
     */
    private val hasLandedFlow = MutableStateFlow(false)
    val hasLanded: StateFlow<Boolean> = hasLandedFlow.asStateFlow()

    /** `ChatScreen`'s own landing effect calls this once [ReadSession.decideLanding] resolves to
     * anything but [LandingVerdict.Wait] — see [hasLanded]. */
    fun land() {
        hasLandedFlow.value = true
    }

    /**
     * Whether the reader is following the newest message down — [ReadSession.decideLanding]'s own
     * `leftAtBottom` input, one visit removed: the follow-scroll effect in `ChatScreen` reads this
     * live, [onChatBackgrounded] books its value the moment the chat leaves, and the settled-scroll
     * listener, the landing effect, the jump-FAB tap and the send button all write it through
     * [setFollowBottom]. Held here, not `remember`ed in the composable — a rotation recreates
     * `ChatScreen` from scratch, and only a ViewModel-owned flag survives that to answer "where did
     * the reader leave from" truthfully. §6c keys a return's landing on exactly that answer, never
     * on elapsed time; a `remember`ed flag reset to `true` by the rotation itself would make every
     * rotation claim "was at the bottom" and re-land, reintroducing the very glitch a configuration
     * change is supposed to be invisible to.
     */
    private val followBottomFlow = MutableStateFlow(true)
    val followBottom: StateFlow<Boolean> = followBottomFlow.asStateFlow()

    /** `ChatScreen`'s own writer for [followBottom] — see that flow's own doc for who calls it and
     * why it lives here instead of a composable `remember`. */
    fun setFollowBottom(atBottom: Boolean) {
        followBottomFlow.value = atBottom
    }

    /**
     * The position input a pending landing decision reads (§6c) — [ReadSession.decideLanding]'s
     * own `leftAtBottom`, frozen for the CURRENT visit rather than tracking [followBottom] live:
     * the landing must answer "where did the reader leave from", and [followBottom] keeps moving
     * the moment the reader scrolls after landing. Set from [ForegroundReturn.Visit.leftAtBottom]
     * by [onChatForegroundReturn] on every genuine return, and pinned back to `true` by
     * [onHistoryRebuilt] — a rewrite's landing must fall through to the ordinary divider-or-bottom
     * decision regardless of whatever position a visit that predates the rewrite last booked,
     * since the history that position pointed into is gone. Defaults `true`, the same "nothing to
     * honour yet" reading [ReadSession.onForegroundReturn] gives the very first visit.
     */
    private val landingLeftAtBottomFlow = MutableStateFlow(true)
    val landingLeftAtBottom: StateFlow<Boolean> = landingLeftAtBottomFlow.asStateFlow()

    /**
     * Whether THIS visit's landing was forced by a notification tap (§6c) — [ReadSession
     * .decideLanding]'s own `forced` input, one visit removed the same way [landingLeftAtBottom]
     * is. `landingLeftAtBottom` alone cannot carry this: forcing sets it to `true` exactly the
     * way an ordinary "left from the bottom" return already does, but the two need different
     * handling once `LandingVerdict.AtBottom` comes back — an ordinary one means the viewport is
     * already at the bottom by construction and must not be touched, where a forced one means the
     * viewport was left somewhere else and must be moved there. Set alongside
     * `landingLeftAtBottomFlow` by [onChatForegroundReturn] and pinned back to `false` by
     * [onHistoryRebuilt] for the same reason that flow is pinned to `true` — a rewrite is not a
     * tap, whatever a visit that predates it last booked.
     */
    private val landingForcedFlow = MutableStateFlow(false)
    val landingForced: StateFlow<Boolean> = landingForcedFlow.asStateFlow()

    /** The open-position verdict, the advance-on-read guard and the foreground-return visit gate
     * for this ViewModel's whole life — see [ReadSession]'s own doc. `ChatScreen` reports what is
     * loaded and what is visible; this decides what that means. The policy itself holds no
     * reference to [cache] or [followBottomFlow] — [markRead] below is still the one place that
     * writes to the cache, and [onChatForegroundReturn]/[onChatBackgrounded] are the one place
     * that read [followBottom]. */
    val readSession = ReadSession()

    /**
     * `ChatScreen`'s own `ON_PAUSE` — the chat is leaving the interactive foreground, possibly a
     * rotation, possibly the reader actually leaving. Booking which, and where the reader was
     * standing at that moment ([followBottomFlow]'s own value), is [ReadSession.onBackground]'s
     * call; see that function's own doc for why [isConfigChange] and the position both matter.
     */
    fun onChatBackgrounded(isConfigChange: Boolean) {
        readSession.onBackground(isConfigChange, followBottomFlow.value)
    }

    /**
     * `ChatScreen`'s own `LifecycleStartEffect`, called BEFORE [connect] — that order is
     * load-bearing, not incidental. A genuine return (§6c) resets this visit's session: [land] has
     * not been called yet, so [hasLandedFlow] drops, [readSnapshotFlow] is cleared to null rather
     * than merely re-fetched — clearing it is what closes the gap the fetch itself takes a moment
     * to close, since a stale non-null snapshot left standing across that gap would let the
     * divider-decision effect land against yesterday's boundary before the fresh read arrives
     * (`markRead`'s own wait already guards this same race — see its doc — and re-snapshotting
     * means the guard now has to hold on every visit, not only the first) — and
     * [landingLeftAtBottomFlow] takes the return's own [ForegroundReturn.Visit.leftAtBottom], so
     * the pending landing decision reads where THIS return left from, not a stale value.
     *
     * [forceOpenAtNormalPosition] overrides that last part: `true` when THIS return is a
     * notification tap (`ChatScreen`'s own caller claims the seam's tap event synchronously,
     * ahead of this call, and passes the answer straight in — no flag held here for a later call
     * to race against). §6c's override — a tap is an explicit ask to be shown the message that
     * fired, not a passive return, so it must win even over a reader who left scrolled up in
     * history. [ReadSession] itself stays untouched: the override is layered on top of its
     * ordinary booked verdict, not fed back into it, since `ReadSession` never sees the platform
     * events (a notification, an Intent) that could tell the two apart.
     *
     * [EventStream.beginSession] resets [caughtUp] here rather than at construction, for the same
     * reason: it must run before [connect] launches the stream whose own catch-up would otherwise
     * race past it and set [caughtUp] back to `true` with nothing left to reset it for this visit.
     *
     * A no-op when this is not a genuine return — a configuration change, the only case
     * [ReadSession.onForegroundReturn] does not count as one — the divider, the landing and the
     * catch-up flag all hold exactly where they were. Unreachable for a tap in practice: a
     * notification only ever posts while this chat is NOT the interactive foreground, so the
     * return it causes is always genuine — but the override still applies only within a real
     * visit, never smuggled into a rotation the way a booked position must not be either.
     */
    fun onChatForegroundReturn(forceOpenAtNormalPosition: Boolean = false) {
        val result = readSession.onForegroundReturn()
        if (result !is ForegroundReturn.Visit) return
        hasLandedFlow.value = false
        readSnapshotFlow.value = null
        unreadBoundaryFlow.value = null
        landingLeftAtBottomFlow.value = if (forceOpenAtNormalPosition) true else result.leftAtBottom
        landingForcedFlow.value = forceOpenAtNormalPosition
        eventStream.beginSession()
        viewModelScope.launch { snapshotVisit() }
    }

    /**
     * Handles a notification tap delivered to Chat via `onNewIntent` — which Android runs AFTER
     * `onStart` (between `onStart` and `onResume`) on a background resume, and without `onStart`
     * firing at all when a notification is tapped from the shade while Chat is already visible.
     *
     * Forces the current visit to re-evaluate its landing at the normal open position
     * (`AtDivider` when unread messages exist, or `AtBottom(forced = true)` otherwise),
     * overriding any saved scrolled-up position. Deliberately does NOT call
     * [EventStream.beginSession]: on a background resume [onChatForegroundReturn] already reset
     * it ahead of [connect], and on an in-place shade tap the stream is already connected and
     * caught up — clearing [caughtUp] with no new [connect] would stall the landing forever.
     */
    fun onNotificationTap() {
        hasLandedFlow.value = false
        readSnapshotFlow.value = null
        unreadBoundaryFlow.value = null
        landingLeftAtBottomFlow.value = true
        landingForcedFlow.value = true
        viewModelScope.launch { snapshotVisit() }
    }

    /**
     * [onReconnectHealthCheck]'s own `Rebuilt` branch, called AFTER [cache]'s history is already
     * gone — a rewrite invalidates the divider, the landing and the advance guard exactly as
     * thoroughly as `resetHistory` invalidates the cache they were reading, and it can land
     * mid-visit, with the chat continuously foreground the whole time — no foreground edge is
     * coming to reset them on its own. Shares [onChatForegroundReturn]'s null-first re-snapshot for
     * the same race-closing reason, and [ReadSession.onHistoryRebuilt] for the advance guard's own
     * now-meaningless ceiling — but deliberately does NOT call [EventStream.beginSession]: this
     * runs off [EventStream.reconnected], which fires only after THIS connection's own attach, by
     * which point `run()` has already carried [caughtUp] past its catch-up and set it `true` for
     * the connection's whole remaining life — clearing it here would leave nothing left to raise it
     * again. Nothing needs it raised again anyway: the rebuilt hub's history is recovered by
     * Paging's own REFRESH, which `resetHistory`'s cache invalidation already triggers, not by a
     * second catch-up over an anchor that no longer means anything.
     *
     * [landingLeftAtBottomFlow] is pinned to `true` here too — see that flow's own doc for why a
     * rewrite must never let a stale booked position steer its landing. [landingForcedFlow] is
     * pinned to `false` for the same reason: a rewrite is not a tap.
     *
     * [notifiedCursorStore] is reset here too, beside [ReadSession.onHistoryRebuilt] — a rewrite
     * restarts ids from 1 the same way it invalidates the advance guard's ceiling, and a cursor
     * left standing at the old hub's highest id would silently swallow every notification for
     * the new hub's early messages as "already notified".
     */
    private suspend fun onHistoryRebuilt() {
        hasLandedFlow.value = false
        readSnapshotFlow.value = null
        unreadBoundaryFlow.value = null
        landingLeftAtBottomFlow.value = true
        landingForcedFlow.value = false
        readSession.onHistoryRebuilt()
        notifiedCursorStore.reset()
        snapshotVisit()
    }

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
     * position can be decided without racing a still-in-flight sync. [onChatForegroundReturn]
     * resets it on every genuine foreground return — not only once at construction — because the
     * [EventStream] is a process-wide singleton whose flag would otherwise still read `true` from
     * the previous visit. The unread messages that decide the landing often arrive through this
     * catch-up, not Paging's own load.
     */
    val caughtUp: StateFlow<Boolean> = eventStream.caughtUp

    /** See [EventStream.reconnected] — re-exposed untransformed, the same shape as the other
     * one-shot event flows below (e.g. [voiceHapticEvents]), for the chat screen to collect. */
    val reconnected: SharedFlow<Unit> = eventStream.reconnected

    private val thinkingFlow = MutableStateFlow(false)

    /**
     * True while the "Jarvis is thinking" row should show. Driven by [EventStream.thinking]'s
     * heartbeat through [onThinkingBeat] and retired by [onMessageArrived] — see `chat.md`'s own
     * invariants for the full reasoning. This is a permission to draw, not a position: the row
     * rides whichever row is newest, so nothing here has to agree with Paging about *when* the
     * reply reached the screen.
     *
     * [onThinkingBeat]'s own `ttl_ms` countdown is the backstop that closes this when the agent
     * dies mid-turn with no reply ever coming — [onMessageArrived] is never reachable in that
     * case, because the message that would trigger it never arrives.
     */
    val isThinking: StateFlow<Boolean> = thinkingFlow.asStateFlow()

    private var thinkingShowJob: Job? = null
    private var thinkingExpiryJob: Job? = null

    private val tierFlow = MutableStateFlow(ThinkingTier.PLAIN)

    /**
     * Where the current turn sits on the escalation ladder. Lives here, not in the composable, for
     * the same reason [isThinking] does: a rotation recreates `ChatScreen` from scratch, and only a
     * ViewModel-held value survives that to keep showing the right tier rather than resetting to
     * [ThinkingTier.PLAIN] on every config change.
     *
     * The clock behind this is [tierJob], armed at the same instant as [thinkingShowJob] — the
     * first beat of a fresh burst, not the grace-delayed show — because that beat is the earliest
     * instant this device knows the turn is running; waiting for the row to actually draw would
     * throw away up to [THINKING_SHOW_GRACE_MS] of real elapsed time before ever starting the
     * count.
     *
     * **This value outlives the burst that produced it, deliberately.** Clearing [isThinking] only
     * *starts* the row's exit animation; the glyph keeps drawing for the length of that fade, and
     * a tier reset landing in the same breath repaints it back down the ladder while the user is
     * still looking at it — an escalated turn visibly snapping back to the resting hue just before
     * its reply appears. Worse on a turn that died: the one moment the top rung is the whole point
     * is the moment it would be thrown away. Nothing reads this while no turn is running, and
     * [onThinkingBeat] sets it back to [ThinkingTier.PLAIN] when it arms the next burst, so the
     * stale rung is never seen.
     */
    val tier: StateFlow<ThinkingTier> = tierFlow.asStateFlow()

    private var tierJob: Job? = null

    /** [onMessageArrived], the TTL branch of [onThinkingBeat], and [disconnect] all call this —
     * every one of them ends this device's knowledge of the current burst, so the ladder must stop
     * climbing. It stops the clock and leaves the rung standing: see [tier] for why the value has
     * to survive the row's exit animation rather than resetting with it. */
    private fun stopTierClock() {
        tierJob?.cancel()
    }

    /**
     * A beat just arrived, carrying [ttlMs]. Restarts the countdown that hides the row if no
     * further beat follows — a dead turn is discovered by the beat simply stopping, not by any
     * message on the wire announcing it. The first beat of a fresh burst also arms
     * [thinkingShowJob], which delays the actual show by [THINKING_SHOW_GRACE_MS] — the same
     * fast-resolve guard [BLOCK_AWAITING_GRACE_MS] gives a block tap's dots, so an
     * effectively-instant turn's own single beat never flashes the row before [onMessageArrived]
     * cancels it. `internal` so a test can drive this directly, without a real stream — the same
     * reason [onReconnectHealthCheck] is.
     */
    internal fun onThinkingBeat(ttlMs: Long) {
        thinkingExpiryJob?.cancel()
        thinkingExpiryJob = viewModelScope.launch {
            delay(ttlMs)
            thinkingShowJob?.cancel()
            thinkingFlow.value = false
            stopTierClock()
        }
        if (!thinkingFlow.value && thinkingShowJob?.isActive != true) {
            thinkingShowJob = viewModelScope.launch {
                delay(THINKING_SHOW_GRACE_MS)
                thinkingFlow.value = true
            }
            // Armed alongside the show job, not inside it: the ladder counts from this beat,
            // the earliest instant a turn is known to be running, regardless of when — or
            // whether — the row itself ever draws.
            tierJob?.cancel()
            tierFlow.value = ThinkingTier.PLAIN
            tierJob = viewModelScope.launch {
                delay(THINKING_TIER_WORKING_AT_MS)
                tierFlow.value = tierFor(THINKING_TIER_WORKING_AT_MS)
                delay(THINKING_TIER_STUCK_AT_MS - THINKING_TIER_WORKING_AT_MS)
                tierFlow.value = tierFor(THINKING_TIER_STUCK_AT_MS)
            }
        }
    }

    /**
     * A `message_created` frame just arrived over SSE — cancels a pending grace-delayed show, and
     * retires a showing one. This can hide off the SSE event rather than waiting for the reply to
     * be rendered because nothing here decides *where* the indicator is drawn: it rides the newest
     * row, and stops being drawn the moment a reply becomes the newest row. Retiring the state a
     * few frames before that costs nothing visible, and leaving it set would let the next send
     * skip its own grace window.
     *
     * Safe against the turn's own opening echo: a turn is single-flight, and the update that starts
     * it — so this device's own `message_created` echo of it — is always relayed to the agent, and
     * hence always precedes the agent's first beat.
     */
    internal fun onMessageArrived() {
        thinkingShowJob?.cancel()
        thinkingExpiryJob?.cancel()
        thinkingFlow.value = false
        stopTierClock()
    }

    private val contractGuard = ContractGuard(healthApi, session, historyEpochStore)

    /**
     * True once the hub has been seen serving a different wire contract than this build — the app
     * can no longer be sure it parses the hub's responses, so the screen blocks sending and tapping
     * (a hash has no order, so this is a mismatch, never a version to reconcile). [ContractGuard]
     * owns the check; it re-runs on every reattach below.
     */
    val updateRequired: StateFlow<Boolean> = contractGuard.updateRequired

    init {
        // The skew appears after pairing — a hub deploy lands and nobody is thinking about the
        // installed APK — so re-check on every (re)attach. Collected here rather than inside
        // [EventStream.listen] so a slow health call never delays the stream attach itself.
        viewModelScope.launch { reconnected.collect { onReconnectHealthCheck() } }
        viewModelScope.launch { eventStream.thinking.collect(::onThinkingBeat) }
        viewModelScope.launch { eventStream.messageArrived.collect { onMessageArrived() } }
    }

    /**
     * The [contractGuard] side of a (re)connect: updates [updateRequired], and — should the hub
     * turn out to be a rebuild of the one this cache was synced against — resets [cache] before
     * telling [contractGuard] the new epoch is now current. [cache] and [contractGuard] are both
     * only reachable through this ViewModel, which is why this orchestration lives here rather
     * than inside either of them: neither can sequence a reset against the other's store on its
     * own. The reset alone (dropping synced rows) already invalidates Room's `PagingSource` and
     * pulls in a fresh newest page the same way any other backfill write does — nothing here
     * has to ask Paging for that separately. [onHistoryRebuilt] runs straight after: the divider,
     * the landing and the advance guard all read the same history the reset just invalidated, and
     * this can fire with the chat continuously foreground, so no later foreground edge is coming to
     * catch them up on its own.
     */
    internal suspend fun onReconnectHealthCheck() {
        when (val verdict = contractGuard.check()) {
            is RebuildVerdict.Rebuilt -> {
                cache.resetHistory()
                onHistoryRebuilt()
                contractGuard.confirmRebuild(verdict.newEpoch)
            }
            RebuildVerdict.NoRebuild -> Unit
        }
    }

    /**
     * How many messages are newer than the read cursor, live off Room — the jump-FAB's badge.
     * Display only: the landing decision reads [unreadCountNow] instead, never a collected copy
     * of this flow — see that function's own doc for the race that rule closes.
     */
    val unreadCount: Flow<Int> = cache.unreadCountFlow()

    /**
     * The unread count read from Room at the moment of asking — the landing decision's own
     * source, deliberately not a collected copy of [unreadCount]. The two lag differently:
     * [EventStream.caughtUp] is a plain `StateFlow` and reaches the composition immediately,
     * while [unreadCount] re-emits only after Room's requery hops through its query executor. On
     * a foreground return the landing effect fires on the `caughtUp` flip, and a collected count
     * still reads the pre-background value — zero — in exactly that frame, landing the reader at
     * the bottom over unread the catch-up had already merged. `caughtUp` is set only after the
     * merge completes, so a read made after seeing it true is post-merge by construction.
     */
    suspend fun unreadCountNow(): Int = cache.unreadCount()

    /** Bumped by [rejudgePins]; each bump makes [activePins] judge expiry against the clock again. */
    private val pinRejudge = MutableStateFlow(0)

    /**
     * Judge pin expiry again against the wall clock now. The in-process expiry timer runs on the
     * uptime clock, which stops in deep sleep, and a changed system clock never reaches it, so
     * every foreground return calls this to catch what the timer could not.
     */
    fun rejudgePins() {
        pinRejudge.value++
    }

    /**
     * The pins live right now, newest message first (thread order), each with its cached message.
     * A pin whose message is not cached has nothing to show and is absent. Re-emits at the instant
     * the next pin lapses ([activePinsAt]), so a pin vanishes while the screen watches — the row's
     * mark, the Pin action's enablement and the bar all read this one list.
     */
    val activePins: StateFlow<List<PinnedMessage>> = cache.pinsFlow()
        .flatMapLatest { pins ->
            if (pins.isEmpty()) {
                flowOf(emptyList())
            } else {
                cache.messagesByServerIdsFlow(pins.map { it.serverId })
                    .map { messages -> joinPins(pins, messages) }
            }
        }
        .let { activePinsAt(it, pinRejudge, nowMs) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * The messages [selectedIds] names, read from the cache by id so a selection holds whatever the
     * pager has in memory: after a far jump the selected rows are gone from the window and still
     * resolve. Thread order, newest first; an id whose row no longer exists is absent.
     */
    fun messagesByLocalIds(selectedIds: Set<Long>): Flow<List<CachedMessage>> =
        if (selectedIds.isEmpty()) flowOf(emptyList()) else cache.messagesByLocalIdsFlow(selectedIds.toList())

    /**
     * The hub id of the pin the bar was stepped to; null means the newest. Held here and nowhere
     * saved, so a fresh ViewModel opens on the newest.
     */
    private val pinCursor = MutableStateFlow<Int?>(null)

    /** The pin the bar shows: [pinCursor] resolved against the live pins ([shownPinOf]). */
    val shownPin: StateFlow<ShownPin?> =
        combine(activePins, pinCursor) { pins, cursor -> shownPinOf(cursor, pins) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * A tap on the bar: land the shown pin exactly as a search hit is landed ([focusMessage]),
     * then step the bar to the next-older pin. The step happens whether or not the landing
     * succeeds; a failure is reported through [focus] the same way a search's is.
     */
    fun onPinnedBarTap() {
        val shown = shownPin.value ?: return
        focusMessage(shown.pinned.pin.serverId)
        pinCursor.value = shown.next
    }

    /** Pin the synced message [serverId] for [duration], starting now. */
    fun pinMessage(serverId: Int, duration: PinDuration) {
        pinCursor.value = null
        val now = nowMs()
        viewModelScope.launch { cache.pin(serverId, expiresAt = duration.expiresAt(now)) }
    }

    /** Remove the pin on [serverId]. */
    fun unpinMessage(serverId: Int) {
        viewModelScope.launch { cache.unpin(serverId) }
    }

    /**
     * Put [pin] back exactly as it was taken off, its [Pin.expiresAt] included. A pin whose expiry
     * has passed in the meantime comes back lapsed, and stays out of the bar like any other.
     */
    fun restorePin(pin: Pin) {
        // Restoring a pin that has already lapsed leaves the cursor on an id that never appears,
        // so the bar shows the pin older than it; that is accepted, a lapsed pin has nothing to show.
        pinCursor.value = pin.serverId
        viewModelScope.launch { cache.pin(pin.serverId, pin.expiresAt) }
    }

    /**
     * The agent-declared commands the slash menu lists. Empty until [loadCommandsIfNeeded]
     * resolves them, and fixed for the rest of the process after that — [CommandsCache] holds
     * the one fetch this process ever makes.
     */
    private val commandsFlow = MutableStateFlow<List<CommandDto>>(emptyList())
    val commands: StateFlow<List<CommandDto>> = commandsFlow.asStateFlow()

    private var commandsLoadStarted = false

    /**
     * Fetches the declared commands once per ViewModel — the screen calls this when the chat
     * opens, since a sent bubble draws its opening command from this list, and again when the
     * draft starts with `/`. A call after the first is a no-op; [CommandsCache] itself never fetches twice either, so this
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

    // ---- Block taps ----
    //
    // A resolution is terminal and lives in the message row (architecture §5), so the block's own
    // `state` — carried on `CachedMessage.blocks` — is always the truthful render the moment it is
    // non-null. What lives here is only the wait that precedes it, and that wait has two halves the
    // reader cannot tell apart: the request still in flight, and the agent not yet having decided.
    // Neither is worth distinguishing on screen — whichever one fails, the failure names itself —
    // so one state covers both, entered at the tap rather than when the hub answers.
    // [blockTapsFlow] is that wait's own state, keyed by the message's serverId — an unambiguous
    // block address on its own (at most one interactive block per message) — and never persisted:
    // on restart the only honest render is the hub's `state`, and a resolution missed while this
    // device was not listening is corrected by a later reconciliation on reconnect, not by anything
    // held here.

    private val blockTapsFlow = MutableStateFlow<Map<Int, BlockTapState>>(emptyMap())
    val blockTaps: StateFlow<Map<Int, BlockTapState>> = blockTapsFlow.asStateFlow()

    /** [startAwaitingGrace]'s own per-message job. Cancelled by [settleBlockTap] on every path that
     * ends the wait — which matters now that the grace starts at the tap rather than after the hub
     * has accepted it: a grace left running past a failed tap would promote that failure to
     * [BlockTapState.Awaiting] a quarter-second later, drawing a wait for an answer that can never
     * come. */
    private val blockGraceJobs = mutableMapOf<Int, Job>()

    /** [startAwaitingTimeout]'s own per-message job, so a second tap (a retry after
     * [BlockTapState.Failed]/[BlockTapState.OfflineRefused]) cancels a still-pending
     * timeout from an earlier attempt on the same block rather than leaving two races over the
     * same map entry. */
    private val blockTimeoutJobs = mutableMapOf<Int, Job>()

    /** How long a commit must stay on screen before a *failure* may take it back. Runs from the
     * tap for exactly the grace window, so it needs no constant of its own: a commit is shown for
     * at least as long as it takes to decide whether to draw the dots.
     *
     * **This exists because a retraction faster than the eye can parse reads as a fault in the
     * app.** The only thing that changes between live and committed is the untapped control's
     * opacity, so a failure landing a few frames after the tap dims one button and undims it — a
     * blink, seen on glass. A resolution is not affected and must not be: that moves the card
     * *forward*, and a fast answer still goes straight to resolved with no dots and no delay. */
    private val blockCommitFloorJobs = mutableMapOf<Int, Job>()

    /**
     * A tap on any interactive block's own control. [messageId] is the block's own address —
     * `{message_id, action_id}` is unambiguous because at most one interactive block may ride one
     * message (architecture §5) — [actionId] is the reserved `"confirm"`/`"cancel"`.
     *
     * **The wait begins here, synchronously, before the request is dispatched.** The alternative —
     * committing only once the hub answers — left the controls drawn live and still taking touches
     * for however long the POST ran, dropping every one of them on the floor; a control that
     * responds to a finger and does nothing is the honesty problem §7b exists to refuse. Writing
     * [BlockTapState.Committed] first is also what makes the guard below sufficient on its own: the
     * state it reads is already set by the time any second tap can arrive, so no separate
     * in-flight set is needed to close that gap.
     *
     * The cost, accepted deliberately: a tap that then fails has to *retract* a commit the reader
     * already saw. It is never silent — the buttons return in the same frame the error strip
     * explains why — and leaving them gone is not an option, since a failed tap must stay
     * retryable (architecture §4).
     *
     * **Wrapped end to end, because a tap is the one action in this file with no safety net.**
     * A message send is queued (`Outbox`, WorkManager) — an interrupted coroutine still has a job
     * to resume. A tap has nothing: architecture §4 makes it deliberately not-queued, so a
     * coroutine that dies mid-flight — `session.currentSession()` reading a corrupt store,
     * `actionsApi.post` throwing out of `Request.Builder` or OkHttp's own internals on something
     * `JsonHttp`'s catch does not list — would otherwise strand the card mid-wait over a tap that
     * never left, with nothing to show for it (§7b). **Every exit from the coroutine below must
     * therefore reach [settleBlockTap], including the no-session path**, which under the older
     * timing could return quietly because the card was still drawing `live` anyway.
     * [BlockTapState.Failed] already means *"nothing was accepted, retrying is correct"*, which is
     * exactly true of an unexpected throw here too. A [CancellationException] is rethrown, never
     * reported as a failed tap — the coroutine dying because the ViewModel cleared or the user left
     * is not this block's business, and the wait it leaves behind dies with the composition.
     *
     * [values] is whatever the tapped block collected, and `null` for a kind that collects nothing.
     * It is passed straight through rather than held: a failed tap retracts to live controls the
     * user may then edit, so replaying a stored copy would send a payload the card is no longer
     * showing — the retry is a fresh tap carrying fresh values, which is why nothing here keeps
     * them (see [BlockTapState.Failed]).
     */
    fun tapBlockAction(messageId: Int, actionId: String, values: JsonObject? = null) {
        val current = blockTapsFlow.value[messageId]
        if (current is BlockTapState.Committed || current is BlockTapState.Awaiting) return
        blockTapsFlow.update { it + (messageId to BlockTapState.Committed(actionId)) }
        blockCommitFloorJobs[messageId]?.cancel()
        blockCommitFloorJobs[messageId] = viewModelScope.launch { delay(BLOCK_AWAITING_GRACE_MS) }
        startAwaitingGrace(messageId, actionId)
        viewModelScope.launch {
            try {
                // No session is a dead end for this tap, and it has to say so: the commit above is
                // already on screen, so returning quietly here would leave the card waiting for an
                // answer to a request that was never sent.
                val active = session.currentSession() ?: run {
                    settleBlockTap(messageId, BlockTapState.Failed)
                    return@launch
                }
                when (val outcome = actionsApi.post(active.connection.baseUrl, active.token, messageId, actionId, values)) {
                    // Already committed at the tap, and the grace is already counting from there —
                    // an accepted POST is the one outcome with nothing left to change.
                    is NetworkOutcome.Success -> Unit
                    is NetworkOutcome.HttpFailure -> {
                        // `already_resolved`'s own `detail` carries the state this block actually
                        // settled on (architecture §5, Conventions) — read it and lock to it rather
                        // than leaving the block stuck in `awaiting` or refetching to find out.
                        // A safe cast, not `.jsonPrimitive`: `detail` is read leniently by design (a
                        // future code's own shape is never assumed), and `.jsonPrimitive` throws on
                        // anything else — a malformed value must fall through to `Failed` below, not
                        // crash this coroutine silently.
                        val resolvedState = outcome.error
                            ?.takeIf { it.code == "already_resolved" }
                            ?.detail?.get("state")
                            ?.let { it as? JsonPrimitive }
                            ?.contentOrNull
                        // `already_pending` is not a failure — it is the one thing this device
                        // could not know for itself. A request timeout looks identical here to a
                        // hub that never received the tap, so an earlier tap of ours may well be
                        // outstanding; only the hub holds the queue that can say so. Reporting a
                        // second failure would invite a third tap for one decision.
                        val next = when {
                            resolvedState != null -> BlockTapState.ResolvedElsewhere(resolvedState)
                            outcome.error?.code == "already_pending" -> BlockTapState.Awaiting(actionId)
                            else -> BlockTapState.Failed
                        }
                        settleBlockTap(messageId, next)
                        // The one settle that must re-arm what it just cancelled. Every other route
                        // into [BlockTapState.Awaiting] runs through the grace promotion, which
                        // starts the timeout as it goes; this one arrives straight from a refusal,
                        // so without this the card would wait on the agent with no budget and never
                        // reach [BlockTapState.TimedOut].
                        if (next is BlockTapState.Awaiting) startAwaitingTimeout(messageId)
                    }
                    // The POST itself left the device and came back wrong — nothing is queued
                    // anywhere, unlike a timed-out `awaiting`, so a retry here is exactly correct
                    // (architecture §4).
                    NetworkOutcome.Timeout, NetworkOutcome.Unreachable, NetworkOutcome.UnexpectedBody ->
                        settleBlockTap(messageId, BlockTapState.Failed)
                    // The pre-flight refused before the POST ever left the device — the design gives
                    // this its own render (H6), distinct from a request that was attempted and failed.
                    NetworkOutcome.Offline ->
                        settleBlockTap(messageId, BlockTapState.OfflineRefused)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (unexpected: Exception) {
                settleBlockTap(messageId, BlockTapState.Failed)
            }
        }
    }

    /**
     * Ends the wait [tapBlockAction] began, whatever ended it.
     *
     * **What the cancellation is and is not for.** It is *not* what keeps a settled tap from being
     * promoted — [startAwaitingGrace] and [startAwaitingTimeout] each re-read the state before
     * writing, so a job that fires after a failure finds `Failed` and does nothing regardless. What
     * it buys is that a dead job stops outliving the wait it belonged to: before this the grace
     * could not be armed until the hub had already accepted, so a failure had no pending job behind
     * it at all; now every failure leaves one, and a timeout left running holds a coroutine for its
     * full 45 seconds to reach a guard that was always going to refuse it. Removing the entries as
     * well as cancelling keeps the maps from retaining one per block tapped in this ViewModel's
     * life.
     *
     * **Suspends rather than returning, and only ever for a failure**, waiting out
     * [blockCommitFloorJobs] so a commit is never taken back faster than it can be read. Every
     * caller is already inside the tap's own coroutine, so the wait costs nothing but the delay it
     * exists to impose — and it is skipped entirely once the commit has been up for its window.
     */
    private suspend fun settleBlockTap(messageId: Int, state: BlockTapState) {
        // Cancel the promotion first, then wait: the dots must never appear on their way to an
        // error, and a failure inside the window would otherwise race the grace to the same state.
        blockGraceJobs.remove(messageId)?.cancel()
        // Returns at once when the commit has already been up long enough — which is every failure
        // slow enough to have drawn the dots, so nothing here delays a wait that was real.
        blockCommitFloorJobs.remove(messageId)?.join()
        blockTimeoutJobs.remove(messageId)?.cancel()
        blockTapsFlow.update { it + (messageId to state) }
    }

    /**
     * [BlockTapState.Committed]'s own patience before drawing [BlockTapState.Awaiting]'s
     * dots, counted from the tap — a below-LLM resolve (B2 answers under the LLM, no agent turn)
     * routinely beats [BLOCK_AWAITING_GRACE_MS] round trip and all, and the dots have nothing to
     * say about an answer that has already arrived. A no-op if this block has moved off
     * [BlockTapState.Committed] by the time it fires, which is now a real path rather than a
     * defensive one: every failure settles through [settleBlockTap], which cancels this job — the
     * check remains because cancellation and this coroutine's own resumption can race, and a second
     * [tapBlockAction] reaching here first would trip it too. A resolution arriving during the
     * grace needs no check of its own: [blockRenderState] already prefers the block's own `state`
     * unconditionally, so promoting to `Awaiting` on top of one is moot for the render even though
     * nothing here observes it happening.
     */
    private fun startAwaitingGrace(messageId: Int, actionId: String) {
        blockGraceJobs[messageId]?.cancel()
        blockGraceJobs[messageId] = viewModelScope.launch {
            delay(BLOCK_AWAITING_GRACE_MS)
            if (blockTapsFlow.value[messageId] is BlockTapState.Committed) {
                blockTapsFlow.update { it + (messageId to BlockTapState.Awaiting(actionId)) }
                startAwaitingTimeout(messageId)
            }
        }
    }

    /**
     * [BlockTapState.Awaiting]'s own patience for `message_updated` to answer a tap this
     * device made, counted from when [startAwaitingGrace] actually draws the dots, not from the tap
     * itself — so the budget is the agent's alone and does not silently shrink by however long the
     * request itself took. Comfortably past the hub's own long-poll to the agent (`GET
     * /bot/v1/updates?timeout=25`, architecture §5) so an ordinary reply — one long-poll cycle
     * plus the agent's own turn — is never cut off mid-answer; past it,
     * [BlockTapState.TimedOut] says Jarvis has not answered rather than spinning forever.
     * A no-op if this block has already moved off [BlockTapState.Awaiting] by the time it
     * fires — a real answer arriving first, or a stale entry for a block whose `state` a fresh
     * history page already resolved.
     */
    private fun startAwaitingTimeout(messageId: Int) {
        blockTimeoutJobs[messageId]?.cancel()
        blockTimeoutJobs[messageId] = viewModelScope.launch {
            delay(BLOCK_AWAITING_TIMEOUT_MS)
            blockTapsFlow.update { taps ->
                if (taps[messageId] is BlockTapState.Awaiting) {
                    taps + (messageId to BlockTapState.TimedOut)
                } else {
                    taps
                }
            }
        }
    }

    /** Open the live stream while the chat is foreground. Idempotent — a re-start is a no-op,
     * though [EventStream.setForeground] still runs on every call: it is cheap and correct to
     * repeat, and skipping it on the idempotent path would leave a second [connect] from an
     * already-foreground chat looking like a no-op that also failed to mark it foreground. */
    fun connect() {
        eventStream.setForeground(true)
        if (streamJob?.isActive == true) return
        streamJob = viewModelScope.launch { eventStream.run() }
    }

    /** Drop the stream when the chat leaves the foreground; cancelling closes the connection. */
    fun disconnect() {
        eventStream.setForeground(false)
        streamJob?.cancel()
        streamJob = null
        // No beats can arrive while disconnected, so a stale `true` here would only be corrected
        // by the countdown [onThinkingBeat] already has running — dropping it now instead means a
        // turn still going when the chat returns to the foreground shows again off its next beat,
        // within one cadence, rather than however long was left on the old countdown.
        thinkingShowJob?.cancel()
        thinkingExpiryJob?.cancel()
        thinkingFlow.value = false
        stopTierClock()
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

    /**
     * The one way attachments reach a composing surface, whatever produced them — a picker, the
     * camera, or content another app shared. Returns what was refused, so the caller says it out
     * loud (§7b) from one wording rather than a copy per producer.
     *
     * **The landing is the request's and is never inferred from the picks.** The same mime type
     * stages as a chip when Files produced it and opens the preview when a share did, which is
     * the two-composition-paths split (`docs/design/chat.md`) — nothing about the bytes can say
     * which one was meant.
     *
     * Only the chip row refuses here. That asymmetry is inherited, not chosen: a media pick is
     * refused later, at the preview's own send FAB. See [partitionSendable].
     *
     * A preview that this call *opens* is lent [draft] as its caption
     * ([MediaPreviewState.draftLent]); one that is only added to keeps the caption it has. Every
     * other landing ignores the draft. It waits for the saved draft to be put back first, so the
     * lend sees the restored text even on a ViewModel whose read is still in flight.
     */
    internal suspend fun stage(request: ComposerRequest): StagingOutcome {
        draftRestored.await()
        return stageNow(request)
    }

    private fun stageNow(request: ComposerRequest): StagingOutcome = when (request.landing) {
        // Nothing to stage: the words are the draft's, which the caller folds text into.
        ComposerLanding.Draft -> StagingOutcome(accepted = emptyList())

        ComposerLanding.Preview -> {
            // Only the picks are staged here. The request's words are written into the caption
            // field by [applyComposerRequest], the one path that also feeds an already-open preview
            // — staging them here as well would be the second writer this split exists to remove.
            // Whether they arrived at all is still this call's business: it is what decides
            // [MediaPreviewState.captionFocusPending], and only an opening preview can know it.
            val opening = mediaPreviewFlow.value == null
            val droppedByCap = openMediaPreview(request.attachments, request.text.isNotBlank())
            promptTrimIfOverCap(request.attachments.dropLast(droppedByCap))
            // Written through the caption's one writer, before the caller offers the request's own
            // words — so a share over a draft reads as the draft, then the share. It never touches
            // `captionFocusPending`: the user is not owed a keyboard for words they already typed.
            val lent = draft.text.toString()
            if (opening && mediaPreviewFlow.value != null && lent.isNotBlank()) {
                mediaPreviewFlow.update { it?.copy(draftLent = true) }
                captionFieldFlow.value?.appendWords(lent)
            }
            StagingOutcome(
                accepted = request.attachments.dropLast(droppedByCap),
                droppedByCap = droppedByCap,
            )
        }

        ComposerLanding.Chips -> {
            val refused = partitionSendable(request.attachments, ATTACHMENT_MIME_ALLOWLIST, ATTACHMENT_MAX_BYTES)
            refused.copy(droppedByCap = addStagedDocuments(refused.accepted.map(::PickedFile)))
        }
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
        // A started reply rides the next send, whatever produced it, and is spent by it: gone from
        // the screen and from disk at once, so a process lost straight after cannot resend it.
        val replyTo = replyFlow.value
        if (replyTo != null) {
            replyTouchedBeforeRestore = true
            replyFlow.value = null
            composerDraft.replyDiscarded()
        }
        viewModelScope.launch { submitter.stageAndEnqueue(text, pendingAttachments, replyTo) }
    }

    /**
     * The composer's own send button. A plain draft sends as before; a draft with documents
     * staged in the chip row rides the same outbound row as its attachments, with the draft
     * itself as the caption — blank allowed once a document is staged (a bare-attachment
     * message is valid, architecture §5), the same rule [sendMediaPreview] already follows for a
     * media bundle. A no-op only when there is neither text nor a staged document to send.
     * Clears the staged chip row on send, mirroring [sendMediaPreview]'s own clear of the preview.
     *
     * The draft is read from [draft] itself and cleared whatever it held, whitespace included. The
     * saved copy is cleared at once rather than left to the batched save, so a process lost straight
     * after a send cannot bring the sent words back.
     */
    fun send() {
        val text = draft.text.toString()
        val trimmed = text.trim()
        if (text.isNotEmpty()) {
            draft.clearText()
            composerDraft.discard()
        }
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

    // ---- Voice notes: the take's own lifetime ----
    //
    // `VoiceRecorder`, the lock flag and the elapsed clock all live here, on [viewModelScope], for
    // exactly the reason `stagedDocuments` and `mediaPreview` above already do: a rotation
    // recreates `ChatScreen` from scratch, and this is what a locked take needs to survive that
    // the way a staged pick or an open preview already does. `ChatScreen`'s own
    // `voiceGestureActive` stays where it is, deliberately not hoisted alongside these — a finger
    // cannot survive a rotation any more than the gesture itself can (Android delivers a
    // touch-cancel to the still-composed tree before tearing it down for a config change, which
    // reaches `MicButton`'s own pointer loop the same way any other system-cancelled gesture
    // already does, per that composable's own KDoc), so carrying it here would only be state
    // nothing could ever read back.
    //
    // Haptics can't be called from here — `HapticFeedback` is a composition-scoped handle — so
    // the two moments this used to buzz on directly from inside its own tick loop (a confirmed
    // start, the five-minute cap) are one-shot events instead of state: [voiceHapticEvents] is a
    // plain "buzz now", collected once in `ChatScreen`. [voiceStartFailedEvents] is the other
    // correction the same tick loop used to make synchronously (the encoder's own refusal walking
    // back an optimistic `voiceGestureActive = true`). Both are `SharedFlow`s, never `StateFlow`s
    // — a `StateFlow`'s replay would re-fire the instant a rotation resumes collection, buzzing
    // (or resetting a press that already resolved) for an event that already happened last time
    // this screen was alive.

    private val voiceLockedFlow = MutableStateFlow(false)
    val voiceLocked: StateFlow<Boolean> = voiceLockedFlow.asStateFlow()

    private val voiceElapsedMsFlow = MutableStateFlow(0L)
    val voiceElapsedMs: StateFlow<Long> = voiceElapsedMsFlow.asStateFlow()

    /** Whether the live take is currently paused — read from what [VoiceRecorder.pause]/
     * [VoiceRecorder.resume] actually reached, never assumed, so a hard failure that tears the
     * take down instead of pausing it is never shown as paused. */
    private val voicePausedFlow = MutableStateFlow(false)
    val voicePaused: StateFlow<Boolean> = voicePausedFlow.asStateFlow()

    /** A scrolling window onto [VoiceRecorder.maxAmplitude], oldest first — the locked bar's
     * waveform draws this list directly, one bar per entry. Bounded to [VOICE_WAVEFORM_BAR_COUNT]
     * by the poller below, which is the one writer; nothing here re-derives the window from a
     * longer history. */
    private val voiceWaveformSamplesFlow = MutableStateFlow<List<Float>>(emptyList())
    val voiceWaveformSamples: StateFlow<List<Float>> = voiceWaveformSamplesFlow.asStateFlow()

    private val voiceHapticFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val voiceHapticEvents: SharedFlow<Unit> = voiceHapticFlow.asSharedFlow()

    private val voiceStartFailedFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val voiceStartFailedEvents: SharedFlow<Unit> = voiceStartFailedFlow.asSharedFlow()

    /** Null until the first take ever starts, then fixed for the rest of this ViewModel's life —
     * see [voiceRecorder]'s own doc. A [MutableStateFlow] rather than a plain `var` so
     * [voiceCaptureLive] below has something to observe from before that first take exists,
     * instead of needing the recorder itself to be built eagerly. */
    private val voiceRecorderInstanceFlow = MutableStateFlow<VoiceRecorder?>(null)
    private val voiceDurationProbe = MediaMetadataDurationProbe()
    private var voiceTakeJob: Job? = null

    /** The file behind the take [stopAndSendVoiceTake] has already sent — keyed on the file, not
     * a plain in-progress flag, because a flag set and cleared around a suspending call has
     * exactly the same race a stale Compose read does; the file is already unique per take
     * ([com.jarvis.app.data.voice.newVoiceNoteFile]), so comparing against it asks the one honest
     * question: has *this* take already gone out. */
    private var voiceSentFile: File? = null

    /** Whether there is still a live take under the locked bar for [pauseVoiceTake]/
     * [resumeVoiceTake] to act on — derived straight from [VoiceRecorder.current] rather than a
     * second, hand-toggled flag any of this file's own transitions would otherwise have to
     * remember to keep in step with: true exactly while the recorder is
     * [VoiceRecorderState.Recording] or [VoiceRecorderState.Paused], false everywhere else,
     * [VoiceRecorderState.Idle] included — before any take has ever started,
     * [voiceRecorderInstanceFlow] is still null and this reads as not-live rather than waiting on
     * a recorder that does not exist yet. What the locked bar's own pause/resume control is gated
     * on: past either trigger it would otherwise sit there doing nothing, since
     * [VoiceRecorder.pause] is already a no-op on anything but [VoiceRecorderState.Recording]. A
     * different question from [voicePaused] — a paused take is still live. */
    val voiceCaptureLive: StateFlow<Boolean> = voiceRecorderInstanceFlow
        .flatMapLatest { recorder -> recorder?.current ?: flowOf(VoiceRecorderState.Idle) }
        .map { it is VoiceRecorderState.Recording || it is VoiceRecorderState.Paused }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** [cacheDir] is a supplier, not a stored value — the same reason [VoiceRecorder]'s own
     * constructor takes one, since neither the cache directory's `mkdirs()` nor the encoder's
     * spin-up may happen before a take actually starts. Built once and reused for the rest of
     * this ViewModel's life, the same "new file per attempt" posture the recorder itself already
     * gives every start. */
    private fun voiceRecorder(cacheDir: () -> File): VoiceRecorder =
        voiceRecorderInstanceFlow.value ?: voiceRecorderFactory(cacheDir).also { voiceRecorderInstanceFlow.value = it }

    /**
     * Begins a fresh take — entirely on [viewModelScope] from its very first line, not just the
     * tick loop after it. A launch that only handed the loop off to [viewModelScope] once the
     * encoder confirmed would still leave one gap open: a rotation landing between the encoder's
     * own successful `start()` and the loop's own launch would cancel the caller before that
     * hand-off line ever ran, leaving a live `MediaRecorder` nothing is left to stop or cap.
     * Starting the whole thing here closes that gap by construction rather than narrowing it.
     */
    fun startVoiceTake(cacheDir: () -> File) {
        voiceTakeJob?.cancel()
        voiceElapsedMsFlow.value = 0L
        voicePausedFlow.value = false
        voiceWaveformSamplesFlow.value = emptyList()
        voiceTakeJob = viewModelScope.launch {
            val recorder = voiceRecorder(cacheDir)
            // Both the cache directory's `mkdirs()` and the encoder's own spin-up touch disk, so
            // neither may run on Main (StrictMode) — only the state `ChatScreen` reads comes back
            // through the flows above.
            withContext(voiceIoDispatcher) { recorder.start() }
            if (recorder.current.value !is VoiceRecorderState.Recording) {
                // The encoder refused (mic held by another app, hardware failure). The recorder
                // has already cleaned up after itself; this is what corrects `ChatScreen`'s own
                // optimistic `voiceGestureActive = true`.
                voiceStartFailedFlow.tryEmit(Unit)
                return@launch
            }
            // No `voiceCaptureLive` set here — it already reads true, derived straight from
            // `recorder.current` having just settled on `Recording` above.
            // Only here, past the encoder's own verdict — buzzing on the press itself would
            // promise a recording that a busy mic or dead hardware is about to refuse, and the
            // refusal itself is silent otherwise.
            voiceHapticFlow.tryEmit(Unit)
            // A child of this same coroutine, launched the same way `AudioPlaybackController`'s
            // own position ticker is — off [voiceIoDispatcher], not Main, since
            // `MediaRecorder.getMaxAmplitude()` is a call into the encoder, not free arithmetic
            // the way `elapsedMs()` below is. Cancelling `voiceTakeJob` (every terminal action
            // below already does) cancels this along with it; [pollVoiceWaveform] additionally
            // stops itself once the recorder leaves `Recording`/`Paused`, which is the only exit
            // the cap has — its own branch below returns from this coroutine without cancelling
            // it, since the cap is not one of those terminal actions.
            launch(voiceIoDispatcher) { pollVoiceWaveform(recorder) }
            // [VoiceRecorder.elapsedMs] is the one place pause-aware clock math happens — reading
            // it here rather than computing a wall-clock diff of our own is what makes a pause
            // freeze this timer and the cap below without either needing its own branch for it.
            while (true) {
                val elapsed = recorder.elapsedMs()
                if (elapsed >= VOICE_NOTE_MAX_DURATION_MS) {
                    voiceElapsedMsFlow.value = VOICE_NOTE_MAX_DURATION_MS
                    // The cap is otherwise invisible: the count simply stops climbing, and
                    // neither a still-held thumb nor a locked take with nobody watching has any
                    // other way to tell capture ended.
                    voiceHapticFlow.tryEmit(Unit)
                    // The cap calls the same stop() a release or a locked send does — never a
                    // second path — and never touches `voiceLocked`, which is what leaves a
                    // locked bar's send/discard live once it fires. `voiceCaptureLive` needs no
                    // update of its own: `recorder.current` is already `Stopped` by the time this
                    // line runs, which is what it reads.
                    withContext(voiceIoDispatcher) { recorder.stop() }
                    return@launch
                }
                voiceElapsedMsFlow.value = elapsed
                delay(VOICE_NOTE_TICK_MS)
            }
        }
    }

    /** [startVoiceTake]'s own waveform half — reads [VoiceRecorder.maxAmplitude] on a
     * [VOICE_WAVEFORM_POLL_MS] loop, folding [VOICE_WAVEFORM_POLLS_PER_BAR] readings at a time
     * into one bar of a bounded, oldest-first window the locked bar's waveform draws one bar per
     * entry from. A `null` reading (paused, or the one frame between the loop's own last check and
     * the take actually ending) is skipped rather than folded in — the pending span holds whatever
     * real readings it already has instead of a fabricated silent one, which is what leaves the
     * strip frozen rather than flattening on its own. `try`/`finally` rather than code after the
     * loop: [stopVoiceTakeOnBackground] ends this by cancelling the job outright, which would
     * otherwise drop a span already holding real readings on the floor instead of folding it in as
     * one final, shorter-than-usual bar — the loop's own natural exit (the cap) reaches the same
     * `finally` either way, so there is only one flush to keep correct. Nothing here needs to
     * distrust a reading on its own: [stopVoiceTakeOnBackground] now fires from `ChatScreen`'s
     * `ON_PAUSE`, which cancels this job before a real backgrounding's mic loss has anywhere near
     * a window's worth of time to reach it — see that function's own doc for why `ON_PAUSE`
     * rather than `ON_STOP`. */
    private suspend fun pollVoiceWaveform(recorder: VoiceRecorder) {
        val pendingSpan = mutableListOf<Int>()
        var spanIndex = 0
        try {
            while (recorder.current.value is VoiceRecorderState.Recording || recorder.current.value is VoiceRecorderState.Paused) {
                recorder.maxAmplitude()?.let { raw -> pendingSpan += raw }
                val spanTarget = VOICE_WAVEFORM_POLLS_PER_BAR[spanIndex % VOICE_WAVEFORM_POLLS_PER_BAR.size]
                if (pendingSpan.size >= spanTarget) {
                    appendWaveformBar(pendingSpan)
                    spanIndex++
                }
                delay(VOICE_WAVEFORM_POLL_MS)
            }
        } finally {
            appendWaveformBar(pendingSpan)
        }
    }

    /** Folds [pendingSpan] into one bar and clears it — shared by [pollVoiceWaveform]'s ordinary
     * span-complete path and its own trailing, possibly-partial flush. A no-op on an empty span
     * (paused for the span's entire length), so nothing here ever fabricates a bar [peakBarHeight]
     * was never given a real reading to fold. */
    private fun appendWaveformBar(pendingSpan: MutableList<Int>) {
        if (pendingSpan.isEmpty()) return
        val bar = peakBarHeight(pendingSpan)
        pendingSpan.clear()
        voiceWaveformSamplesFlow.update { (it + bar).takeLast(VOICE_WAVEFORM_BAR_COUNT) }
    }

    /** An ordinary release-to-send. `ChatScreen`'s own guard (`voiceGestureActive && !voiceLocked`)
     * is the ordinary path that keeps this unreachable once a lock has already taken the take
     * over, but a `collectAsState()` read of that flag can lag a ViewModel-side write by a frame
     * — a stale release dispatched just before the read caught up must not stop or send a take
     * the user has since locked. Checking [voiceLocked] here too, rather than trusting the
     * caller already did, is what makes that true regardless of what `ChatScreen` observed: a
     * locked take is left exactly as it was, still running, for the locked bar's own
     * discard/send to resolve later. */
    fun releaseVoiceTake(cacheDir: () -> File) {
        if (voiceLockedFlow.value) return
        voiceTakeJob?.cancel()
        voiceTakeJob = null
        viewModelScope.launch { stopAndSendVoiceTake(cacheDir) }
    }

    /** The still-holding cancel — thrown away outright, no release left to reconsider on. */
    fun cancelVoiceTake(cacheDir: () -> File) {
        voiceTakeJob?.cancel()
        voiceTakeJob = null
        viewModelScope.launch { cancelUnclaimedVoiceTake(cacheDir) }
    }

    /** A slide-up latching — the take keeps running; only [voiceLocked] flips. */
    fun lockVoiceTake() {
        voiceLockedFlow.value = true
    }

    /** The locked bar's own pause. [voicePaused] reflects what [VoiceRecorder.pause] actually
     * reached, not the tap itself — a state it cannot act on (nothing recording, already paused)
     * is a safe no-op there, and a hard engine failure tears the take down instead of pausing it;
     * either way this must not claim paused when it is not. A hard failure also reaches
     * [clearVoiceLockOnTeardown]: [VoiceRecorder.pause] deletes the file and lands on
     * [VoiceRecorderState.Idle] on a throw — [voiceCaptureLive] already reads that as not-live on
     * its own, but [voiceLocked] does not derive from the recorder and would otherwise leave the
     * bar up over a take that no longer exists, with a later send silently producing no message,
     * exactly the §7b gap the locked bar's other flags already guard against. */
    fun pauseVoiceTake(cacheDir: () -> File) {
        viewModelScope.launch {
            val result = withContext(voiceIoDispatcher) { voiceRecorder(cacheDir).pause() }
            voicePausedFlow.value = result is VoiceRecorderState.Paused
            if (result is VoiceRecorderState.Idle) clearVoiceLockOnTeardown()
        }
    }

    /** The locked bar's own resume — the same "reflect what actually happened" reasoning
     * [pauseVoiceTake] gives its own result, [clearVoiceLockOnTeardown] included. */
    fun resumeVoiceTake(cacheDir: () -> File) {
        viewModelScope.launch {
            val result = withContext(voiceIoDispatcher) { voiceRecorder(cacheDir).resume() }
            voicePausedFlow.value = result is VoiceRecorderState.Paused
            if (result is VoiceRecorderState.Idle) clearVoiceLockOnTeardown()
        }
    }

    /** Drops [voiceLocked] the moment the recorder itself has already landed on
     * [VoiceRecorderState.Idle] with nobody having sent or discarded — [pauseVoiceTake]/
     * [resumeVoiceTake] on a hard engine failure, or [stopVoiceTakeOnBackground] finding the take
     * fell under the keep floor. [voiceCaptureLive] needs no help here: it already reads
     * [VoiceRecorderState.Idle] as not-live on its own, being derived straight from
     * [VoiceRecorder.current]. [voiceLocked] does not derive from the recorder — it is what says
     * the bar itself should still be up — so it is the one flag left that has to be told
     * explicitly: a live send/discard still sitting there would be the bar disagreeing with what
     * the recorder actually has. */
    private fun clearVoiceLockOnTeardown() {
        voiceLockedFlow.value = false
    }

    /** The locked bar's own discard — the same shape [cancelVoiceTake] gives a still-holding
     * cancel, minus the gesture it no longer has; only [voiceLocked] gates this one. */
    fun discardLockedVoiceTake(cacheDir: () -> File) {
        voiceLockedFlow.value = false
        voiceTakeJob?.cancel()
        voiceTakeJob = null
        viewModelScope.launch { cancelUnclaimedVoiceTake(cacheDir) }
    }

    /** [cancelVoiceTake] and [discardLockedVoiceTake] share this — [VoiceRecorder.cancel] deletes
     * a [VoiceRecorderState.Stopped] file unconditionally, which is exactly right when nothing
     * has claimed it yet (the cap stopping capture early, then a real cancel latching, is the
     * ordinary shape of that). It stops being right the moment [stopAndSendVoiceTake] has already
     * claimed that same file: a stale cancel or discard dispatched from a caller that has not yet
     * observed the send — the same `collectAsState()` lag [releaseVoiceTake] already guards
     * against — must not delete a file a staged, not-yet-uploaded message still points at.
     * [voiceSentFile] is the one record of "already claimed" both send and this share, so
     * checking it here, in the one place both callers funnel through, is what a third caller
     * cannot get wrong by forgetting to. */
    private suspend fun cancelUnclaimedVoiceTake(cacheDir: () -> File) {
        val recorder = voiceRecorder(cacheDir)
        val current = recorder.current.value
        if (current is VoiceRecorderState.Stopped && current.file == voiceSentFile) return
        withContext(voiceIoDispatcher) { recorder.cancel() }
    }

    /** The locked bar's own send — the same stop-then-send [releaseVoiceTake] runs, reachable
     * from a tap instead of a release. */
    fun sendLockedVoiceTake(cacheDir: () -> File) {
        voiceLockedFlow.value = false
        voiceTakeJob?.cancel()
        voiceTakeJob = null
        viewModelScope.launch { stopAndSendVoiceTake(cacheDir) }
    }

    /**
     * `ChatScreen`'s own `ON_PAUSE` reaches this when the app leaves the foreground with a locked
     * take still capturing — no foreground service and no notification are coming (ARCH §10 keeps
     * that bundle deferred, the same posture the SSE connection and voice-note playback already
     * take on the same effect), so there is nothing to do but stop the encoder: the same
     * [VoiceRecorder.stop] the cap already calls, reached from a different trigger.
     *
     * **Reached from `ON_PAUSE`, not `ON_STOP`.** `ON_STOP` looked right and was wrong on
     * hardware: switching to another real app can leave `ON_STOP` over a second behind `ON_PAUSE`
     * (measured on device), and by the time it fires the OS has already torn the recording
     * session down from under the still-`Recording` encoder — `MediaRecorder.stop()` then blocks
     * forever rather than throwing, wedging this coroutine and, with it, every later transition on
     * the same recorder (see [VoiceRecorder]'s own mutex for why a wedge does not stay contained
     * to just this call). `ON_PAUSE` fires while the session is still alive, so `stop()` is still
     * talking to something real. `ChatScreen`'s own effect is what keeps this off a rotation, the
     * one case `ON_PAUSE` also fires for that is not the user leaving.
     *
     * [voiceLocked] is left untouched on an ordinary stop, so the bar stays up holding the
     * finished take for its own discard or send to resolve once the app is foreground again — this
     * must never reach [stopAndSendVoiceTake]: leaving the app is not a send gesture. A no-op
     * unless a take is locked; [VoiceRecorder.stop]'s own idempotence is what makes a second call —
     * one the cap already stopped, or an earlier background pass already did — safe without
     * checking [VoiceRecorder.current] here first. A take that fell under
     * [com.jarvis.app.data.voice.VOICE_NOTE_MIN_KEEP_MS] lands on [VoiceRecorderState.Idle]
     * instead, with its file already gone — [clearVoiceLockOnTeardown] is what keeps [voiceLocked]
     * from leaving the bar up over a take that no longer exists in that case, rather than only the
     * ordinary path where it stays up holding a real, finished file. Stored back into
     * [voiceTakeJob] — a background pass that never resolves (the very wedge this trigger exists
     * to avoid, should the mutex below ever queue behind a genuinely stuck call) must still be
     * something a later terminal action can cancel, the same as every other path already is.
     */
    fun stopVoiceTakeOnBackground(cacheDir: () -> File) {
        if (!voiceLockedFlow.value) return
        voiceTakeJob?.cancel()
        voiceTakeJob = viewModelScope.launch {
            val stopped = withContext(voiceIoDispatcher) { voiceRecorder(cacheDir).stop() }
            // `voiceCaptureLive` needs no update either way — it reads `recorder.current` on its
            // own, and `stop()` has already settled that above.
            if (stopped is VoiceRecorderState.Stopped) {
                voiceElapsedMsFlow.value = stopped.durationMs
            } else {
                clearVoiceLockOnTeardown()
            }
        }
    }

    /** [releaseVoiceTake] and [sendLockedVoiceTake] share this — stop the encoder, resolve the
     * real duration, hand the result to [sendVoiceNote]. Idempotent by design: the cap may
     * already have stopped the encoder, in which case [VoiceRecorder.stop] returns the state it
     * already reached rather than doing anything twice — which is exactly why a second call into
     * *this* function, for the same file, must not send a second time: a duplicate dispatch of
     * the same gesture, or a caller acting on a lock flag it has not yet observed flip, would
     * otherwise see the same already-`Stopped` state and build a second, independent
     * [PendingAttachment] pointing at the one file. [voiceSentFile] is checked and claimed
     * immediately after `stop()` returns, before either of the suspending calls below, so nothing
     * intervenes between the two. A take discarded under the minimum-keep floor (or a hard
     * failure) lands back at [VoiceRecorderState.Idle] — there is nothing to send. Building the
     * [PendingAttachment] on IO too: `file.length()` and the duration probe both touch disk, the
     * same reason `stop()` runs there. */
    private suspend fun stopAndSendVoiceTake(cacheDir: () -> File) {
        val recorder = voiceRecorder(cacheDir)
        val stopped = withContext(voiceIoDispatcher) { recorder.stop() }
        if (stopped !is VoiceRecorderState.Stopped || stopped.file == voiceSentFile) return
        voiceSentFile = stopped.file
        val pending = withContext(voiceIoDispatcher) {
            val durationMs = resolveVoiceNoteDurationMs(voiceDurationProbe, stopped.file, stopped.durationMs)
            voiceNotePendingAttachment(stopped.file, durationMs)
        }
        sendVoiceNote(pending)
    }

    /**
     * Best-effort: if this ViewModel is torn down entirely — not merely rotated past — while a
     * take is still live, this is the one place left to stop leaking the encoder. Nothing here is
     * a user-facing "stop on leaving" decision (that stays deferred): by the time [onCleared]
     * runs there is no screen left to show one on, so this only ever prevents an orphaned
     * `MediaRecorder`, never ends a take a user could still discover and finish.
     *
     * [VoiceRecorder.cancel] is `suspend` now — [VoiceRecorder]'s own mutex needs a coroutine to
     * take it in — but [onCleared] itself cannot be one, and `viewModelScope` is cancelled at
     * essentially the same moment this runs, so a call launched on it here is not reliable. A
     * short-lived scope of its own is what a best-effort cleanup that must outlive `viewModelScope`
     * needs; there is nothing to join on afterward, the same "fire and forget, never a user-facing
     * decision" posture this function already had before the mutex existed.
     */
    override fun onCleared() {
        voiceTakeJob?.cancel()
        voiceRecorderInstanceFlow.value?.let { recorder ->
            CoroutineScope(voiceIoDispatcher).launch { recorder.cancel() }
        }
        super.onCleared()
    }

    /**
     * Advance the read cursor to [serverId] as the reader scrolls it into view (§6c). Monotonic
     * in the cache, so a smaller id — a scroll back up — never rewinds read state. Callers decide
     * WHETHER to call this — see [readSession]'s own `advance` — this only ever writes.
     *
     * Waits for the CURRENT visit's snapshot first. Both race on every visit, not only the first:
     * [onChatForegroundReturn] nulls [readSnapshot] the instant a genuine return begins and this
     * advance can in principle fire moments later — without ordering them, this could write ahead
     * of the fresh snapshot, which would then read the already-advanced cursor and draw the divider
     * from "everything read", never appearing. The snapshot must observe the cursor before this
     * moves it.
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
     * The composer's text — **the only copy of it** (design/chat.md). The screen renders this
     * object and every writer goes through the ViewModel, so the draft survives a rotation as the
     * same field rather than being re-seeded. It also carries the field's scroll position.
     *
     * It starts empty and is filled from disk by the first coroutine below; [draftRestored] says
     * when. Disk is the only source: after a system kill the caret lands at the end of the text.
     */
    val draft = TextFieldState()

    // Declared ahead of the restore below, which can run to its end inside the constructor.
    private val replyFlow = MutableStateFlow<ReplyQuote?>(null)

    /** Set by anything that changes the reply before the disk read lands, so the restore never
     * overrides what the user just did. Main-thread only, like the field. */
    private var replyTouchedBeforeRestore = false

    /** Completes once the saved draft has been put back — what every path that reads or writes the
     * draft from outside the composer waits on, so an arrival lands after the restored text. */
    private val draftRestored = CompletableDeferred<Unit>()

    /** The text just restored, until an edit changes it. A restored `/` must arrive the way a
     * dismissed slash menu does — closed until the next edit — rather than opening over the thread
     * on its own. Main-thread only, like the field. */
    private var untouchedRestore: String? = null

    init {
        viewModelScope.launch {
            // A send inside this read leaves the older, never-sent saved draft to be restored into
            // the emptied field: nothing is lost or duplicated, only an unsent draft that comes back.
            val saved = composerDraft.saved()
            if (saved.isNotEmpty()) {
                untouchedRestore = saved
                // Appended, not assigned: a key typed while the read was in flight stays after the
                // restored text instead of being overwritten by it.
                draft.setTextAndPlaceCursorAtEnd(appendedDraft(saved, draft.text.toString()))
            }
            // Silent, like the text: no focus, no keyboard. Any reply touched while the read was in
            // flight — started, dismissed or spent by a send — wins over the one on disk; testing
            // only for an empty slot would put back a reply a send had just spent.
            val savedReply = composerDraft.savedReply()
            if (!replyTouchedBeforeRestore && savedReply != null) replyFlow.value = savedReply
            draftRestored.complete(Unit)
            // Collected only now. Saving the empty field first would erase the very draft just
            // read back; and `written` starts as the disk's own copy, so an unchanged field —
            // including one a sign-out has just cleared — never writes anything.
            var written = saved
            snapshotFlow { draft.text.toString() }.collect { text ->
                if (text != untouchedRestore) untouchedRestore = null
                if (text == written) return@collect
                written = text
                composerDraft.edited(text)
            }
        }
    }

    /**
     * The reply being composed — the quote the next send carries, shown in the composer above any
     * link preview. Held here so a rotation keeps it, and saved beside the draft text so a system
     * kill does too.
     */
    val reply: StateFlow<ReplyQuote?> get() = replyFlow

    /** Reply on the selection bar: quote [message], replacing a reply already started. Does
     * nothing for a message the hub has not accepted. */
    fun startReply(message: CachedMessage) {
        val quote = replyQuoteOf(message) ?: return
        replyTouchedBeforeRestore = true
        replyFlow.value = quote
        composerDraft.replyStarted(quote)
    }

    /** The ✕ on the quote: the reply is dropped from the screen and from disk. */
    fun cancelReply() {
        if (replyFlow.value == null) return
        replyTouchedBeforeRestore = true
        replyFlow.value = null
        composerDraft.replyDiscarded()
    }

    /** The composer's link preview. A restored draft previews its link like a typed one. */
    private val composerLinkPreview = ComposerLinkPreview(
        scope = viewModelScope,
        draftText = snapshotFlow { draft.text.toString() },
        source = linkPreviews,
        parseDispatcher = linkPreviewParseDispatcher,
    )

    val linkPreview: StateFlow<ComposerPreview> get() = composerLinkPreview.state

    /** ✕ on the inset: no preview for this link while it stays in the draft. */
    fun dismissLinkPreview(url: String) = composerLinkPreview.dismiss(url)

    /** Suspends until the saved draft has been put back. */
    suspend fun awaitDraftRestored() = draftRestored.await()

    /** Whether [text] is the restored draft, still unedited. */
    fun isUntouchedRestore(text: String): Boolean = text == untouchedRestore

    /** The slash menu's accept. The trailing space is what closes the menu: its state machine
     * treats any space as "the name is finished, an argument has started". */
    fun acceptSlashCommand(name: String) {
        draft.setTextAndPlaceCursorAtEnd("/$name ")
    }

    /**
     * The fullscreen media preview a Photo Picker bundle opens into — `null` when closed. Held
     * here, not `remember`ed in the composable, so a rotation (which recreates the whole screen)
     * reopens on the exact same picks and page rather than discarding them; the caption rides
     * alongside in [captionField]. Every transition below is a thin wrapper over a pure function
     * in `ui.chat.attachments` — the
     * state class and its transitions are what carry the actual logic and what the unit tests
     * exercise directly, the same split `SlashMenuState`/`AttachSheetState` already follow.
     */
    private val mediaPreviewFlow = MutableStateFlow<MediaPreviewState?>(null)
    internal val mediaPreview: StateFlow<MediaPreviewState?> = mediaPreviewFlow.asStateFlow()

    /**
     * The caption's text — **the only copy of it** (design/chat.md). Non-null exactly while the
     * preview is open: created empty with it and dropped with it, so a new preview never opens
     * holding the last one's words. The screen renders this object, [applyComposerRequest] writes
     * into it and [sendMediaPreview] reads it, which is what makes "what was sent is what the user
     * saw" structural rather than something three call sites have to agree about.
     *
     * Owned here rather than `remember`ed in the composable for the reason [mediaPreview] is — a
     * rotation recreates the screen — and holding the `TextFieldState` itself is what survives it:
     * the field is the same object across the rebuild, so nothing reseeds it.
     */
    private val captionFieldFlow = MutableStateFlow<TextFieldState?>(null)
    internal val captionField: StateFlow<TextFieldState?> = captionFieldFlow.asStateFlow()

    /**
     * Applies a whole [request]: its attachments through [stage], then its words, to whichever
     * field is in front of the user — the caption when a preview is up (this request's own or one
     * already open), the draft otherwise. Returns only what [stage] refused; where the words went
     * is not reported, because nothing outside needs to know and a caller that inferred it would
     * get a share arriving over an open preview wrong (design/chat.md).
     *
     * Appends rather than replaces, through the composer's own [appendedDraft] rule: a share
     * arriving over a caption or a draft being typed must neither overwrite those words nor drop
     * its own. It waits for the saved draft to be put back first, so the words land after it.
     */
    internal suspend fun applyComposerRequest(request: ComposerRequest): StagingOutcome {
        draftRestored.await()
        val outcome = if (request.attachments.isNotEmpty()) stage(request) else StagingOutcome(accepted = emptyList())
        if (request.text.isNotBlank()) (captionFieldFlow.value ?: draft).appendWords(request.text)
        return outcome
    }

    private fun TextFieldState.appendWords(text: String) {
        setTextAndPlaceCursorAtEnd(appendedDraft(this.text.toString(), text))
    }

    /**
     * Opens the preview on a fresh batch of picks, or **adds to the one already open** — a no-op
     * when the producer returned none. Returns how many the per-message cap left out, so the
     * caller can say so out loud (§7b).
     *
     * The open case is what makes adding from inside the preview work at all: the picker and the
     * camera both come back through here, so neither needed its own path — and a *share* arriving
     * mid-compose appends the same way instead of replacing what is staged.
     *
     * [arrivedWithText] reaches [MediaPreviewState.captionFocusPending] and nothing else; the words
     * themselves arrive through [applyComposerRequest]. An already-open preview ignores it — adding
     * is not arriving, and nothing here may raise a keyboard over photos being looked at.
     */
    private fun openMediaPreview(picks: List<PendingAttachment>, arrivedWithText: Boolean): Int {
        if (picks.isEmpty()) return 0
        val existing = mediaPreviewFlow.value
        if (existing == null) {
            val opened = mediaPreviewFor(picks, arrivedWithText) ?: return 0
            captionFieldFlow.value = TextFieldState()
            mediaPreviewFlow.value = opened
            return 0
        }
        val added = addPicksToPreview(existing, picks)
        mediaPreviewFlow.value = added.state
        return added.droppedByCap
    }

    /** Tracks the carousel's own settled page (never a live, in-flight one — the caller only
     * ever reports a pager's `settledPage`), so a rotation reopens on the same slide. */
    fun setMediaPreviewIndex(index: Int) {
        mediaPreviewFlow.update { it?.let { state -> withCurrentIndex(state, index) } }
    }

    /** The caption field has taken the focus a seeded preview opened owing it. Claimed once, so a
     * rotation cannot re-raise the keyboard over photos the user was looking at. */
    fun onCaptionFocused() {
        mediaPreviewFlow.update { it?.let(::captionFocusConsumed) }
    }

    /** Drops the CURRENT pick, closing the preview outright once the last one is gone — the one
     * exit that does NOT go through [requestCloseMediaPreview]: emptying the bundle is the
     * deliberate act, not an accidental one to guard against. Removing the last pick has to take
     * the caption with it, or the field outlives the screen and the next preview opens holding
     * words the user wrote for a bundle they just emptied. */
    fun removeCurrentMediaPreviewPick() {
        val before = mediaPreviewFlow.value
        val lent = before?.draftLent == true
        val caption = captionFieldFlow.value?.text?.toString().orEmpty()
        val removed = before?.picks?.getOrNull(before.currentIndex)
        mediaPreviewFlow.update { it?.let(::removeCurrentPick) }
        if (before != null && removed != null && isEdited(before, removed.localId)) discardEditedCopies(listOf(removed))
        if (mediaPreviewFlow.value == null) {
            captionFieldFlow.value = null
            // Emptying the bundle sends nothing, so it is a discard as far as the draft is concerned.
            settleDraft(lent, PreviewExit.Discarded, caption)
        }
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

    /** The confirm's own "Discard" — drops whatever was staged, with nothing sent. The caption goes
     * with it: it belongs to this preview and to no other, and a field left behind would seed the
     * next one. A draft the preview borrowed gets the caption back as the user left it. */
    fun closeMediaPreview() {
        val lent = mediaPreviewFlow.value?.draftLent == true
        val caption = captionFieldFlow.value?.text?.toString().orEmpty()
        mediaPreviewFlow.value?.let { discardEditedCopies(editedPicks(it)) }
        dropMediaPreview()
        settleDraft(lent, PreviewExit.Discarded, caption)
    }

    private fun dropMediaPreview() {
        mediaPreviewFlow.value = null
        captionFieldFlow.value = null
    }

    /**
     * What the draft becomes when a preview ends ([draftAfterPreview]). [caption] is read before
     * the exit drops the field. A send that spends a lent draft also discards its saved copy at
     * once, for the reason [send] does: a process lost straight after it must not bring the sent
     * words back.
     */
    private fun settleDraft(lent: Boolean, exit: PreviewExit, caption: String) {
        val current = draft.text.toString()
        val next = draftAfterPreview(lent, exit, current, caption)
        if (next != current) draft.setTextAndPlaceCursorAtEnd(next)
        if (lent && exit == PreviewExit.Sent) composerDraft.discard()
    }

    /**
     * The send FAB, once `ChatScreen`'s own size pre-check (`oversizedPick`) has already let
     * every pick through. [stageAndEnqueue]s the open preview's picks as one outbound row, skipping
     * [send]'s blank-text guard: a bare-image message is valid (architecture §5), and
     * [MediaPreviewState.picks] is never empty while the preview is open. Closes the preview
     * immediately — the point of tapping send is that the preview goes away, not that it waits
     * on the network first. A draft the preview borrowed is spent by the send and cleared.
     *
     * It reads the preview itself rather than taking the screen's copy: a second tap can arrive
     * before the screen has recomposed past the first, holding a state that is no longer open, and
     * acting on it would send the picks again and settle the draft a second time. With nothing
     * open it does nothing.
     */
    internal fun sendMediaPreview() {
        val state = mediaPreviewFlow.value ?: return
        // Read before the close, which drops the field — and read from the field itself, which is
        // the text the user is looking at. Sending from anywhere else is how unseen words ship.
        val caption = captionFieldFlow.value?.text?.toString().orEmpty().trim()
        stageAndEnqueue(caption, state.picks)
        // An edited pick sent its copy; the original it was rendered from is now read by nothing,
        // and when the app wrote it (a capture, a copied-in share) nothing else will delete it.
        discardEditedCopies(state.picks.mapNotNull { state.originals[it.localId] })
        dropMediaPreview()
        settleDraft(state.draftLent, PreviewExit.Sent, caption)
    }

    /**
     * Deletes app-written bytes nothing will point at again — an edited copy whose pick was
     * removed or whose preview was discarded, or the original behind an edited pick that was sent.
     * Never a sent pick's own bytes: they are what the queued bubble draws and what a retried
     * upload reads. A `content://` original is the renderer's to refuse, not this list's.
     */
    private fun discardEditedCopies(picks: List<PendingAttachment>) {
        if (picks.isEmpty()) return
        viewModelScope.launch { picks.forEach { photoEditRenderer.discard(it) } }
    }

    /** The preview's pencil: opens the editor on the current pick. */
    fun openPhotoEditor() {
        mediaPreviewFlow.update { it?.let(::openPhotoEditor) }
    }

    fun rotatePhotoEdit(clockwise: Boolean) {
        mediaPreviewFlow.update { state ->
            val editor = state?.editor ?: return@update state
            withEditorWork(state, editor.work.rotated(clockwise))
        }
    }

    /** Cancel and system Back: closes the editor, or asks first when there are changes to lose. */
    fun cancelPhotoEdit() {
        mediaPreviewFlow.update { it?.let(::requestEditorCancel) }
    }

    /** "Keep editing" on the discard question. */
    fun keepPhotoEdit() {
        mediaPreviewFlow.update { it?.let(::keepEditing) }
    }

    /** "Discard" on the discard question: leaves the preview's pick exactly as it was. */
    fun discardPhotoEdit() {
        mediaPreviewFlow.update { it?.let(::closePhotoEditor) }
    }

    /** Revert: the working spec back to the identity. Nothing changes on the preview until Done,
     * which then restores the original rather than rendering a copy of it. */
    fun revertPhotoEdit() {
        mediaPreviewFlow.update { it?.let(::revertEditorWork) }
    }

    internal fun selectPhotoEditTool(tool: EditorTool) {
        mediaPreviewFlow.update { it?.let { state -> withEditorTool(state, tool) } }
    }

    /** A handle or the frame has moved: [crop] is the window the drag produced. */
    fun setPhotoEditCrop(crop: CropRect) {
        mediaPreviewFlow.update { it?.let { state -> withEditorCrop(state, crop) } }
    }

    /** [frameAspect] is the turned photo's own pixel aspect, which only the screen has measured. */
    internal fun setPhotoEditCropAspect(aspect: CropAspect, frameAspect: Float) {
        mediaPreviewFlow.update { it?.let { state -> withCropAspect(state, aspect, frameAspect) } }
    }

    fun resetPhotoEditCrop() {
        mediaPreviewFlow.update { it?.let(::resetEditorCrop) }
    }

    /** A finished stroke, already on the upright photo. */
    internal fun addPhotoEditStroke(stroke: PenStroke) {
        mediaPreviewFlow.update { it?.let { state -> addEditorStroke(state, stroke) } }
    }

    fun undoPhotoEditStroke() {
        mediaPreviewFlow.update { it?.let(::undoEditorStroke) }
    }

    fun redoPhotoEditStroke() {
        mediaPreviewFlow.update { it?.let(::redoEditorStroke) }
    }

    fun setPhotoEditPenColor(color: Int) {
        mediaPreviewFlow.update { it?.let { state -> withPen(state, color = color) } }
    }

    internal fun setPhotoEditPenSize(size: PenSize) {
        mediaPreviewFlow.update { it?.let { state -> withPen(state, size = size) } }
    }

    /**
     * Done: renders the spec from the pick's **original** and swaps the result in, then deletes the
     * edited copy it replaced. An identity spec renders nothing and restores the original. A render
     * that throws keeps the editor open and says so, rather than closing as if it had landed.
     *
     * Runs on [viewModelScope] so a rotation mid-render does not lose the result. If the pick left
     * the preview while the render ran, the new copy is deleted rather than orphaned.
     */
    fun finishPhotoEdit() {
        val state = mediaPreviewFlow.value ?: return
        val editor = state.editor ?: return
        if (editor.saving) return
        val original = originalPick(state, editor.localId) ?: return
        val edit = editor.work
        mediaPreviewFlow.update { it?.let(::editorSaving) }
        viewModelScope.launch {
            val edited = if (edit.isIdentity) {
                null
            } else {
                try {
                    photoEditRenderer.render(original, edit)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    mediaPreviewFlow.update { it?.let(::editorSaveFailed) }
                    return@launch
                } catch (e: OutOfMemoryError) {
                    // Decoding is capped, but a capped photo plus its turned copy is still two
                    // large bitmaps; running short is a failed edit, not a crash.
                    mediaPreviewFlow.update { it?.let(::editorSaveFailed) }
                    return@launch
                }
            }
            val current = mediaPreviewFlow.value
            if (current == null || current.picks.none { it.localId == editor.localId }) {
                edited?.let { photoEditRenderer.discard(it) }
                return@launch
            }
            val applied = applyPhotoEdit(current, editor.localId, edit, edited)
            mediaPreviewFlow.value = applied.state
            applied.superseded?.let { photoEditRenderer.discard(it) }
        }
    }

    /**
     * A video too big to send has nothing else to be done with it, so the trim editor opens on it
     * at once — the first such video in [added], and only once ([MediaPreviewState.trimPrompted]):
     * backing out of the editor leaves the user on the preview with the reason in front of them.
     */
    private fun promptTrimIfOverCap(added: List<PendingAttachment>) {
        val state = mediaPreviewFlow.value ?: return
        val over = added.firstOrNull { pick ->
            isVideoMime(pick.mimeType) && (pick.sizeBytes ?: 0) > ATTACHMENT_MAX_BYTES && pick.localId !in state.trimPrompted
        } ?: return
        val index = state.picks.indexOfFirst { it.localId == over.localId }
        if (index < 0) return
        mediaPreviewFlow.value = markTrimPrompted(withCurrentIndex(state, index), over.localId)
        openTrimEditorOn(over.localId)
    }

    /** The preview's pencil on a video slide. */
    fun openTrimEditor() {
        val state = mediaPreviewFlow.value ?: return
        val pick = state.picks.getOrNull(state.currentIndex) ?: return
        openTrimEditorOn(pick.localId)
    }

    /**
     * Opens the editor on the original. Length and size come from the pick itself, read when it
     * was picked; a video whose length could not be read cannot be trimmed, and the editor does
     * not open on it.
     */
    private fun openTrimEditorOn(localId: String) {
        val original = mediaPreviewFlow.value?.let { originalPick(it, localId) } ?: return
        val totalMs = original.durationMs?.toLong() ?: return
        val totalBytes = original.sizeBytes ?: return
        mediaPreviewFlow.update {
            it?.let { current -> openTrimEditor(current, localId, totalMs, totalBytes, ATTACHMENT_MAX_BYTES) }
        }
    }

    /** The cut Done started, while it runs — what Cancel stops. */
    private var trimJob: Job? = null

    internal fun setTrimRange(range: TrimRange) {
        mediaPreviewFlow.update { it?.let { state -> withTrimWork(state, range) } }
    }

    fun resetTrim() {
        mediaPreviewFlow.update { it?.let { state -> resetTrimWork(state, ATTACHMENT_MAX_BYTES) } }
    }

    /**
     * Cancel on the trim editor. While a cut is running it stops the cut and stays in the editor —
     * a cut that has fallen back to re-encoding everything can take long enough to want out of —
     * and otherwise closes the editor.
     */
    fun cancelTrim() {
        if (mediaPreviewFlow.value?.trimEditor?.saving == true) {
            trimJob?.cancel()
            trimJob = null
            mediaPreviewFlow.update { it?.let(::trimCutStopped) }
            return
        }
        mediaPreviewFlow.update { it?.let(::closeTrimEditor) }
    }

    /**
     * Done on the trim editor: cuts the original to the range, swaps the cut in, and deletes the
     * cut it replaced — [finishPhotoEdit]'s shape. A range that keeps the whole video cuts nothing
     * and restores the original; a cut that throws keeps the editor open and says so.
     */
    fun finishTrim() {
        val state = mediaPreviewFlow.value ?: return
        val session = state.trimEditor ?: return
        if (session.saving) return
        val original = originalPick(state, session.localId) ?: return
        val range = session.work
        mediaPreviewFlow.update { it?.let(::trimSaving) }
        trimJob = viewModelScope.launch {
            val trimmed = if (isWholeVideo(range, session.totalMs)) {
                null
            } else {
                try {
                    videoEditor.trim(original, range) { progress ->
                        mediaPreviewFlow.update { it?.let { state -> trimProgress(state, progress) } }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    mediaPreviewFlow.update { it?.let(::trimSaveFailed) }
                    return@launch
                }
            }
            val current = mediaPreviewFlow.value
            if (current == null || current.picks.none { it.localId == session.localId }) {
                trimmed?.let { photoEditRenderer.discard(it) }
                return@launch
            }
            val applied = applyTrim(current, session.localId, range, trimmed)
            mediaPreviewFlow.value = applied.state
            applied.superseded?.let { photoEditRenderer.discard(it) }
        }
    }

    companion object {
        fun factory(
            cache: MessageCache,
            history: HistoryApi,
            session: SessionRepository,
            outbox: Outbox,
            eventStream: EventStream,
            commandsCache: CommandsCache,
            actionsApi: ActionsApi,
            healthApi: HealthApi,
            historyEpochStore: HistoryEpochStore,
            notifiedCursorStore: NotifiedCursorStore,
            composerDraft: ComposerDraft,
            photoEditRenderer: PhotoEditRenderer,
            videoEditor: VideoEditor,
            submitter: MessageSubmitter,
            linkPreviews: LinkPreviewSource,
        ) = viewModelFactory {
            initializer {
                ChatViewModel(
                    cache, history, session, outbox, eventStream, commandsCache, actionsApi,
                    healthApi, historyEpochStore, notifiedCursorStore, composerDraft,
                    photoEditRenderer = photoEditRenderer,
                    videoEditor = videoEditor,
                    submitter = submitter,
                    linkPreviews = linkPreviews,
                )
            }
        }
    }
}

/**
 * The bare-attachment [PendingAttachment] a stopped take hands to [ChatViewModel.sendVoiceNote] —
 * [file] straight from [VoiceRecorderState.Stopped], [durationMs] already resolved by
 * [resolveVoiceNoteDurationMs]. A `file://` URI, not a picker's `content://` one:
 * [com.jarvis.app.data.audio.RecordedAudioCache] reads that scheme back to tell a recorded take
 * apart from anything else a message can carry. Touches disk ([File.length]) — callers keep this
 * off Main.
 *
 * [displayName] reaches the hub as this part's own metadata filename, and its `.ogg` extension is
 * what `attachmentCacheFile` (`ui/chat/attachments/AttachmentFileCache.kt`) reads back to give the
 * cached copy a real extension, unlike [file]'s own bare-uuid on-disk name. It does not reach a
 * receiving app through Share, though: `resolveLocalAttachment` hands out a `content://` URI over
 * that same cache file, and stock `FileProvider` reports the cache file's own name
 * (`<attachment.id>.ogg`) as `DISPLAY_NAME` — never this string.
 */
private fun voiceNotePendingAttachment(file: File, durationMs: Int): PendingAttachment {
    val mimeType = "audio/ogg"
    return PendingAttachment(
        localId = UUID.randomUUID().toString(),
        uri = localFileUri(file),
        mimeType = mimeType,
        kind = attachmentKindForMime(mimeType),
        displayName = "Voice message ${VOICE_NOTE_NAME_TIME_FORMAT.format(ZonedDateTime.now())}.ogg",
        sizeBytes = file.length(),
        durationMs = durationMs,
    )
}

/** [voiceNotePendingAttachment]'s own display-name clock — `HH-mm-ss` rather than `HH:mm:ss`
 * since `:` is not a safe filename character on every receiving app's storage. */
private val VOICE_NOTE_NAME_TIME_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss", Locale.US)

/** [ChatViewModel.startAwaitingGrace]'s own patience — see that function's KDoc for the
 * below-LLM-resolve reasoning. Short enough that a genuine wait still reads as "waiting" almost
 * immediately, long enough that the ordinary fast path never gets to draw the dots at all. */
private const val BLOCK_AWAITING_GRACE_MS = 250L

/** [ChatViewModel.startAwaitingTimeout]'s own patience — see that function's KDoc for the
 * reasoning against the hub's long-poll window. */
private const val BLOCK_AWAITING_TIMEOUT_MS = 45_000L

/** [ChatViewModel.onThinkingBeat]'s own patience before showing the row — the same fast-resolve
 * guard [BLOCK_AWAITING_GRACE_MS] gives a block tap's dots, sized for the same
 * reason: short enough a genuinely slow turn still reads as "working" almost immediately, long
 * enough that an effectively-instant turn's reply cancels it via [ChatViewModel.onMessageArrived]
 * before anything is ever shown. */
private const val THINKING_SHOW_GRACE_MS = 400L

/**
 * Where elapsed time since a turn started falls against the escalation ladder — the presentation
 * (hue, speed) is [ThinkingIndicator]'s business; this is only ever which rung it is on. The
 * spell word itself never reads this: only the glyph escalates.
 */
enum class ThinkingTier { PLAIN, WORKING, STUCK }

/** [ThinkingTier.WORKING] begins here. */
internal const val THINKING_TIER_WORKING_AT_MS = 4_000L

/** [ThinkingTier.STUCK] begins here. */
internal const val THINKING_TIER_STUCK_AT_MS = 12_000L

/**
 * A boundary belongs to the tier it enters, not the one it leaves — a turn exactly
 * [THINKING_TIER_WORKING_AT_MS] old already reads as [ThinkingTier.WORKING]. Pure and independent
 * of any clock, so a boundary can be asserted directly rather than through a running countdown.
 */
internal fun tierFor(elapsedMs: Long): ThinkingTier = when {
    elapsedMs < THINKING_TIER_WORKING_AT_MS -> ThinkingTier.PLAIN
    elapsedMs < THINKING_TIER_STUCK_AT_MS -> ThinkingTier.WORKING
    else -> ThinkingTier.STUCK
}

/**
 * The thread's paging configuration, in one place so the tests that pin its behaviour build the
 * very pager the screen does.
 */
internal fun threadPagingConfig() = PagingConfig(
    pageSize = HistoryApi.PAGE_SIZE,
    // Prefetch the next older page a full extra page ahead of the scroll edge.
    // A backfill writes to Room, which invalidates the PagingSource and forces a
    // reload; at the default distance (one page) a fast fling outruns the load and
    // catches that reload re-rendering on screen. Loading two pages ahead keeps the
    // write — and its reload — off-screen, so the fling stays smooth.
    prefetchDistance = HistoryApi.PAGE_SIZE * 2,
    // Every message holds a stable absolute position; an unloaded one is a null slot.
    enablePlaceholders = true,
    // A scroll or a landing further than this from what is loaded jumps: the target's
    // page is loaded directly instead of every page between.
    jumpThreshold = HistoryApi.PAGE_SIZE * 3,
    maxSize = MAX_LOADED_ROWS,
)

/**
 * How many rows the pager keeps in memory: ten pages around the reader. The disk keeps the whole
 * thread and an evicted page is a placeholder that refills from Room. Paging refuses a value
 * under `pageSize + 2 * prefetchDistance` (250 here).
 */
private const val MAX_LOADED_ROWS = 500
