package com.jarvis.app.data.audio

import android.media.MediaPlayer
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.network.AttachmentFileDownloader
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** How often the ticker re-reads the engine's own position while a clip plays. */
private const val POSITION_TICK_MS = 200L

/**
 * One attachment's playback status, as [AudioPlaybackController] exposes it — plain and
 * Compose-free, the same shape [com.jarvis.app.ui.chat.attachments.FileDownloadState] already
 * gives the file chip's own single-fetch state machine, so a cell can collect this without a
 * real [android.media.MediaPlayer] underneath.
 */
sealed interface AudioPlayerState {
    /** Nothing fetched, nothing playing. */
    data object Idle : AudioPlayerState

    /** The download-first fetch is in flight. [fraction] mirrors
     * [AttachmentFileDownloader]'s own — null draws an indeterminate ring rather than a faked
     * percentage. */
    data class Downloading(val fraction: Float?) : AudioPlayerState

    data class Playing(val positionMs: Int, val durationMs: Int) : AudioPlayerState

    data class Paused(val positionMs: Int, val durationMs: Int) : AudioPlayerState

    /** A failed or offline fetch, or a clip the decoder could not open — the cell shows the
     * same tap-to-retry affordance the file chip already uses; retrying is just calling
     * [AudioPlaybackController.toggle] again with the same attachment. */
    data object Error : AudioPlayerState
}

/**
 * The one Android object [AudioPlaybackController] touches — a thin seam over
 * [android.media.MediaPlayer] so the state machine above it is testable without a real decoder.
 * [prepare] bridges `prepareAsync`'s listener callback into a suspend call; the blocking
 * `prepare()` is never used, since it would stall the caller for as long as the codec takes to
 * warm up.
 */
interface AudioEngine {
    suspend fun prepare(path: String): Int
    fun start()
    fun pause()
    fun seekTo(positionMs: Int)
    fun currentPositionMs(): Int
    fun setOnCompletionListener(onCompletion: () -> Unit)
    fun release()
}

/** [AudioEngine] backed by a real [MediaPlayer] — never unit-tested directly (there is no JVM
 * decoder to run it against); [AudioPlaybackController]'s own tests inject a fake instead. */
class AndroidAudioEngine : AudioEngine {
    private val player = MediaPlayer()

    override suspend fun prepare(path: String): Int = suspendCancellableCoroutine { continuation ->
        player.setOnPreparedListener { mp ->
            if (continuation.isActive) continuation.resume(mp.duration)
        }
        player.setOnErrorListener { _, what, extra ->
            if (continuation.isActive) {
                continuation.resumeWithException(IOException("MediaPlayer error ($what, $extra)"))
            }
            true
        }
        continuation.invokeOnCancellation { player.reset() }
        try {
            player.setDataSource(path)
            player.prepareAsync()
        } catch (e: IOException) {
            continuation.resumeWithException(e)
        }
    }

    override fun start() = player.start()
    override fun pause() = player.pause()
    override fun seekTo(positionMs: Int) {
        player.seekTo(positionMs)
    }

    override fun currentPositionMs(): Int = player.currentPosition
    override fun setOnCompletionListener(onCompletion: () -> Unit) {
        player.setOnCompletionListener { onCompletion() }
    }

    override fun release() = player.release()
}

/**
 * The single-player rule's home. Instantiated once (`AppContainer`, `by lazy` — the same tier
 * as [AttachmentFileDownloader]), never a `ChatViewModel` property and never state a cell owns
 * itself: a `LazyColumn` row (and the cell inside it) can be recreated by scrolling while its
 * clip is still playing, so "only one clip plays at a time" has nowhere to live if the state
 * sits in the thing that might be discarded out from under it.
 *
 * Wraps exactly one live [AudioEngine] at a time. [toggle] starting a fresh attachment always
 * releases whatever engine was serving the previous one first — there is only one instance
 * ([engine]) to hold, so "attachment B stops attachment A" is structural, not a rule this class
 * has to remember to run.
 *
 * [download] is [AttachmentFileDownloader.download], reused verbatim — this class never opens a
 * connection of its own. It only ever hands the download a destination file (the same
 * `attachment_files/` cache [com.jarvis.app.ui.chat.attachments.FileAttachmentCell] already
 * reads and writes, keyed the same way via [attachmentCacheFile]), then plays that file once
 * the fetch — or an earlier session's own cache hit — has put bytes there. [cacheDir] is
 * deferred rather than a resolved `File`: reading `Context.cacheDir` can create the directory on
 * first touch, which is a disk touch that must run off [ioDispatcher], not at construction or
 * on whatever thread calls [toggle].
 *
 * [scope] outlives any one screen on purpose — playback (and the fetch behind it) must survive
 * the row that started it leaving composition, which is the entire reason this class exists
 * outside the Compose tree at all.
 */
class AudioPlaybackController(
    private val scope: CoroutineScope,
    private val cacheDir: () -> File,
    private val download: suspend (url: String, destination: File, onProgress: (Float) -> Unit) -> Boolean,
    private val engineFactory: () -> AudioEngine = { AndroidAudioEngine() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(scope: CoroutineScope, cacheDir: () -> File, downloader: AttachmentFileDownloader) :
        this(scope, cacheDir, downloader::download)

    /** The one attachment currently occupying [state] — every other attachment's own
     * [stateFor] reads [AudioPlayerState.Idle] regardless of what it last did. */
    private val _activeAttachmentId = MutableStateFlow<String?>(null)
    val activeAttachmentId: StateFlow<String?> = _activeAttachmentId.asStateFlow()

    private val _state = MutableStateFlow<AudioPlayerState>(AudioPlayerState.Idle)
    val state: StateFlow<AudioPlayerState> = _state.asStateFlow()

    private var engine: AudioEngine? = null
    private var job: Job? = null
    private var tickerJob: Job? = null

    /** The state a cell for [attachmentId] renders — [AudioPlayerState.Idle] whenever some
     * other attachment (or nothing) is the active one. */
    fun stateFor(attachmentId: String): Flow<AudioPlayerState> =
        combine(_activeAttachmentId, _state) { activeId, state ->
            if (activeId == attachmentId) state else AudioPlayerState.Idle
        }

    /**
     * The player button's single entry point — what it does depends on [attachment]'s own
     * current state, mirroring [com.jarvis.app.ui.chat.attachments.chipBodyTapAction]'s own
     * one-tap-one-mapping shape rather than exposing a play/pause/retry method apiece for the
     * cell to choose between:
     * - not the active attachment, or [AudioPlayerState.Idle]/[AudioPlayerState.Error] — starts
     *   the download-first fetch (a cache hit skips straight to playback).
     * - [AudioPlayerState.Playing] — pauses.
     * - [AudioPlayerState.Paused] — resumes from the same position.
     * - [AudioPlayerState.Downloading] — a no-op; the fetch is already running and there is
     *   nothing else this tap could start.
     *
     * [dispatchTap] is the one-tap-one-mapping logic itself, shared with [playLocal] — the two
     * differ only in how "start fresh" fetches its bytes.
     */
    fun toggle(attachment: Attachment, url: String) = dispatchTap(attachment.id) { startFresh(attachment, url) }

    /**
     * The queued bubble's own entry point — [file] is already sitting on disk, so there is no
     * fetch step at all. Keyed on [localId] (a [com.jarvis.app.data.model.PendingAttachment.localId],
     * since a note this fresh has no hub id to key on yet) rather than an [Attachment]'s own id,
     * but otherwise indistinguishable from [toggle] once that id is the active one: pause, resume
     * and the downloading no-op all fall out of the same [dispatchTap].
     */
    fun playLocal(localId: String, file: File) = dispatchTap(localId) { startFreshLocal(localId, file) }

    /**
     * Fetch-only entry point for [com.jarvis.app.ui.chat.attachments.AudioPlayerCell]'s own
     * file-chip-style download affordance: an inbound note whose bytes are not local yet shows
     * a download glyph rather than the play button, and that tap must be able to finish without
     * also starting playback — unlike [toggle], whose [startFresh] always plays once the bytes
     * are ready. Deliberately never touches [_activeAttachmentId] or [engine]: a download must
     * not evict whatever [toggle] already has [AudioPlayerState.Playing] elsewhere, the one-clip
     * rule being about playback, not fetching, so several of these can run alongside each other
     * and alongside a clip that is actually playing.
     *
     * Reuses [cacheDir]/[download] verbatim, so the destination and the fetch stay the one
     * mechanism [startFresh] already resolves against — a play tap that follows finds the bytes
     * already there and skips straight to [beginPlayback]. The caller owns the coroutine this
     * runs in (mirroring how [com.jarvis.app.ui.chat.attachments.FileAttachmentCell] owns its
     * own download job), so cancelling it is the caller's to do, not this controller's.
     */
    suspend fun downloadOnly(attachment: Attachment, url: String, onProgress: (Float) -> Unit = {}): Boolean {
        val destination = withContext(ioDispatcher) { attachmentCacheFile(cacheDir(), attachment) }
        val cached = withContext(ioDispatcher) { destination.exists() }
        if (cached) return true
        return download(url, destination, onProgress)
    }

    private fun dispatchTap(id: String, startFresh: () -> Unit) {
        if (_activeAttachmentId.value != id) {
            startFresh()
            return
        }
        when (_state.value) {
            is AudioPlayerState.Playing -> pauseActive()
            is AudioPlayerState.Paused -> resumeActive()
            AudioPlayerState.Idle, AudioPlayerState.Error -> startFresh()
            is AudioPlayerState.Downloading -> Unit
        }
    }

    /** Seeking only ever acts on the attachment that is actually active, and only while its
     * duration is known ([AudioPlayerState.Playing]/[AudioPlayerState.Paused]) — a slider drag
     * on a cell that scrolled out of being the active one, or one that hasn't loaded yet, has
     * nothing to seek. */
    fun seekTo(attachmentId: String, positionMs: Int) {
        if (_activeAttachmentId.value != attachmentId) return
        when (val current = _state.value) {
            is AudioPlayerState.Playing -> {
                val clamped = positionMs.coerceIn(0, current.durationMs)
                engine?.seekTo(clamped)
                _state.value = AudioPlayerState.Playing(clamped, current.durationMs)
            }
            is AudioPlayerState.Paused -> {
                val clamped = positionMs.coerceIn(0, current.durationMs)
                engine?.seekTo(clamped)
                _state.value = AudioPlayerState.Paused(clamped, current.durationMs)
            }
            AudioPlayerState.Idle, AudioPlayerState.Error, is AudioPlayerState.Downloading -> Unit
        }
    }

    /**
     * Called when the chat screen leaves the foreground — backgrounded, or navigated away from.
     * A playing clip has no notification, lock-screen control, or `MediaSession` the user could
     * reach without coming back to this screen, so foreground is the only place it can be
     * controlled from at all; leaving it decoding unattended has no way to be stopped otherwise.
     *
     * Pauses rather than releases: [pauseActive] already tears down the ticker the same way a
     * manual pause tap does, and returning to the chat finds the clip paused at the position it
     * was left at, exactly as if the user had tapped pause themselves — never reset to the start.
     * A no-op whenever nothing is [AudioPlayerState.Playing].
     */
    fun pauseForBackground() {
        pauseActive()
    }

    private fun startFresh(attachment: Attachment, url: String) {
        releaseActive()
        val id = attachment.id
        _activeAttachmentId.value = id
        _state.value = AudioPlayerState.Downloading(fraction = null)
        job = scope.launch {
            val destination = withContext(ioDispatcher) { attachmentCacheFile(cacheDir(), attachment) }
            val cached = withContext(ioDispatcher) { destination.exists() }
            val ready = cached || download(url, destination) { fraction ->
                if (_activeAttachmentId.value == id) _state.value = AudioPlayerState.Downloading(fraction)
            }
            if (_activeAttachmentId.value != id) return@launch // superseded while fetching
            if (!ready) {
                _state.value = AudioPlayerState.Error
                return@launch
            }
            beginPlayback(id, destination, attachment.durationMs)
        }
    }

    /** [playLocal]'s own "start fresh" — no destination to resolve and nothing to fetch, since
     * [file] is the queued note's own temp recording. [beginPlayback] falls back to the decoded
     * duration (there is no wire echo yet to prefer over it). */
    private fun startFreshLocal(localId: String, file: File) {
        releaseActive()
        _activeAttachmentId.value = localId
        _state.value = AudioPlayerState.Downloading(fraction = null)
        job = scope.launch { beginPlayback(localId, file, wireDurationMs = null) }
    }

    private suspend fun beginPlayback(id: String, file: File, wireDurationMs: Int?) {
        val newEngine = engineFactory()
        val decodedDurationMs = try {
            withContext(ioDispatcher) { newEngine.prepare(file.absolutePath) }
        } catch (e: CancellationException) {
            newEngine.release()
            throw e
        } catch (_: IOException) {
            newEngine.release()
            if (_activeAttachmentId.value == id) _state.value = AudioPlayerState.Error
            return
        }
        if (_activeAttachmentId.value != id) {
            newEngine.release() // superseded while the decoder was warming up
            return
        }
        // The wire's own duration wins whenever the uploader sent one — the same "trust the
        // wire, only fall back once it's missing" rule width/height already follow for images.
        val durationMs = wireDurationMs ?: decodedDurationMs
        newEngine.setOnCompletionListener { scope.launch { onCompleted(id) } }
        engine = newEngine
        newEngine.start()
        _state.value = AudioPlayerState.Playing(positionMs = 0, durationMs = durationMs)
        startTicker(id)
    }

    private fun onCompleted(id: String) {
        if (_activeAttachmentId.value != id) return
        releaseActive()
    }

    private fun pauseActive() {
        val current = _state.value
        if (current !is AudioPlayerState.Playing) return
        tickerJob?.cancel()
        engine?.pause()
        // Floored the same way the ticker floors its own poll below — the engine's position
        // read here is just as liable to land on a blip as any tick would, and pausing on one
        // must not show the user a position earlier than what was already on screen.
        val positionMs = maxOf(engine?.currentPositionMs() ?: current.positionMs, current.positionMs)
        _state.value = AudioPlayerState.Paused(positionMs, current.durationMs)
    }

    private fun resumeActive() {
        val current = _state.value
        if (current !is AudioPlayerState.Paused) return
        engine?.start()
        _state.value = AudioPlayerState.Playing(current.positionMs, current.durationMs)
        startTicker(_activeAttachmentId.value ?: return)
    }

    private fun startTicker(id: String) {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                delay(POSITION_TICK_MS)
                val current = _state.value
                if (_activeAttachmentId.value != id || current !is AudioPlayerState.Playing) break
                // MediaPlayer.getCurrentPosition() is not guaranteed monotonic between polls —
                // never publish a position earlier than what is already on screen. [current] is
                // read fresh from [_state] on every iteration, so the floor is always this run's
                // own last-displayed position: it starts wherever beginPlayback/resumeActive put
                // it and a deliberate seekTo re-establishes it by writing to [_state] directly,
                // which this loop then reads back as [current] on its very next tick.
                val polled = engine?.currentPositionMs() ?: current.positionMs
                _state.value = AudioPlayerState.Playing(maxOf(polled, current.positionMs), current.durationMs)
            }
        }
    }

    /** Stops and releases whatever is currently active, if anything, and resets to
     * [AudioPlayerState.Idle] — the one place the *assigned* [engine] is ever released; the
     * `newEngine.release()` calls in [beginPlayback] above happen before that assignment, for a
     * decoder that never got to play. A leaked `MediaPlayer` from a clip that did start would
     * mean this was skipped, never a second release path drifting from it. */
    private fun releaseActive() {
        tickerJob?.cancel()
        tickerJob = null
        job?.cancel()
        job = null
        engine?.release()
        engine = null
        _activeAttachmentId.value = null
        _state.value = AudioPlayerState.Idle
    }
}
