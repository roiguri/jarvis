package com.jarvis.app.ui.chat

import android.os.SystemClock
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
import com.jarvis.app.data.model.attachmentKindForMime
import com.jarvis.app.data.outbox.Outbox
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.voice.AndroidVoiceRecorderEngine
import com.jarvis.app.data.voice.MediaMetadataDurationProbe
import com.jarvis.app.data.voice.VOICE_NOTE_MAX_DURATION_MS
import com.jarvis.app.data.voice.VOICE_NOTE_TICK_MS
import com.jarvis.app.data.voice.VOICE_WAVEFORM_BAR_COUNT
import com.jarvis.app.data.voice.VOICE_WAVEFORM_POLL_MS
import com.jarvis.app.data.voice.VoiceRecorder
import com.jarvis.app.data.voice.VoiceRecorderState
import com.jarvis.app.data.voice.normalizedBarHeight
import com.jarvis.app.data.voice.resolveVoiceNoteDurationMs
import com.jarvis.app.ui.chat.attachments.MediaPreviewState
import com.jarvis.app.ui.chat.attachments.PickedFile
import com.jarvis.app.ui.chat.attachments.addPickedFiles
import com.jarvis.app.ui.chat.attachments.cancelDiscard
import com.jarvis.app.ui.chat.attachments.mediaPreviewFor
import com.jarvis.app.ui.chat.attachments.removeCurrentPick
import com.jarvis.app.ui.chat.attachments.removePickedFile
import com.jarvis.app.ui.chat.attachments.requestDiscard
import com.jarvis.app.ui.chat.attachments.withCurrentIndex
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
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
class ChatViewModel internal constructor(
    private val cache: MessageCache,
    history: HistoryApi,
    private val session: SessionRepository,
    private val outbox: Outbox,
    private val eventStream: EventStream,
    private val commandsCache: CommandsCache,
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

    private var voiceRecorderInstance: VoiceRecorder? = null
    private val voiceDurationProbe = MediaMetadataDurationProbe()
    private var voiceTakeJob: Job? = null

    /** The file behind the take [stopAndSendVoiceTake] has already sent — keyed on the file, not
     * a plain in-progress flag, because a flag set and cleared around a suspending call has
     * exactly the same race a stale Compose read does; the file is already unique per take
     * ([com.jarvis.app.data.voice.newVoiceNoteFile]), so comparing against it asks the one honest
     * question: has *this* take already gone out. */
    private var voiceSentFile: File? = null

    /** [cacheDir] is a supplier, not a stored value — the same reason [VoiceRecorder]'s own
     * constructor takes one, since neither the cache directory's `mkdirs()` nor the encoder's
     * spin-up may happen before a take actually starts. Built once and reused for the rest of
     * this ViewModel's life, the same "new file per attempt" posture the recorder itself already
     * gives every start. */
    private fun voiceRecorder(cacheDir: () -> File): VoiceRecorder =
        voiceRecorderInstance ?: voiceRecorderFactory(cacheDir).also { voiceRecorderInstance = it }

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
            if (recorder.current !is VoiceRecorderState.Recording) {
                // The encoder refused (mic held by another app, hardware failure). The recorder
                // has already cleaned up after itself; this is what corrects `ChatScreen`'s own
                // optimistic `voiceGestureActive = true`.
                voiceStartFailedFlow.tryEmit(Unit)
                return@launch
            }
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
                    // locked bar's send/discard live once it fires.
                    withContext(voiceIoDispatcher) { recorder.stop() }
                    return@launch
                }
                voiceElapsedMsFlow.value = elapsed
                delay(VOICE_NOTE_TICK_MS)
            }
        }
    }

    /** [startVoiceTake]'s own waveform half — reads [VoiceRecorder.maxAmplitude] on a
     * [VOICE_WAVEFORM_POLL_MS] loop and folds each reading into a bounded, oldest-first window
     * the locked bar's waveform draws one bar per entry from. A `null` reading (paused, or the
     * one frame between the loop's own last check and the take actually ending) is skipped rather
     * than appended — the window holds whatever it already has instead of a fabricated silent
     * bar, which is what leaves the strip frozen rather than flattening on its own. The loop's
     * own exit: once the recorder is no longer `Recording` or `Paused` there is nothing left to
     * read, ever again, for this take. */
    private suspend fun pollVoiceWaveform(recorder: VoiceRecorder) {
        while (recorder.current is VoiceRecorderState.Recording || recorder.current is VoiceRecorderState.Paused) {
            recorder.maxAmplitude()?.let { raw ->
                voiceWaveformSamplesFlow.update { (it + normalizedBarHeight(raw)).takeLast(VOICE_WAVEFORM_BAR_COUNT) }
            }
            delay(VOICE_WAVEFORM_POLL_MS)
        }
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
     * either way this must not claim paused when it is not. */
    fun pauseVoiceTake(cacheDir: () -> File) {
        viewModelScope.launch {
            val result = withContext(voiceIoDispatcher) { voiceRecorder(cacheDir).pause() }
            voicePausedFlow.value = result is VoiceRecorderState.Paused
        }
    }

    /** The locked bar's own resume — the same "reflect what actually happened" reasoning
     * [pauseVoiceTake] gives its own result. */
    fun resumeVoiceTake(cacheDir: () -> File) {
        viewModelScope.launch {
            val result = withContext(voiceIoDispatcher) { voiceRecorder(cacheDir).resume() }
            voicePausedFlow.value = result is VoiceRecorderState.Paused
        }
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
        val current = recorder.current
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
     */
    override fun onCleared() {
        voiceTakeJob?.cancel()
        voiceRecorderInstance?.cancel()
        super.onCleared()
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
        uri = "file://${file.absolutePath}",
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
