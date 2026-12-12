package com.jarvis.app.data.voice

import android.media.MediaRecorder
import com.jarvis.app.ui.chat.attachments.stagedAttachmentFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

/** Where a voice note's raw take lands before anything reads it — its own bucket among the
 * staging directories ([stagedAttachmentFile]), distinct because a sent take is *moved* out of
 * this one while a capture is left where it is. */
private const val VOICE_NOTE_CACHE_DIR = "voice_notes"

/** A release before this many ms in discards the take rather than keeping it. Deliberately
 * silent: the recording bar appearing and vanishing is the only feedback an accidental brush of
 * the mic leaves, and no other gesture on this control can be mistaken for it. */
internal const val VOICE_NOTE_MIN_KEEP_MS = 1_000L

/** Capture stops on its own at this mark; the gesture holding it may still be live past it —
 * see [VoiceRecorder.stop]'s own note. */
internal const val VOICE_NOTE_MAX_DURATION_MS = 5 * 60 * 1_000L

/** How often the elapsed count is recomputed while a take runs. Well under a second, so the
 * displayed second turns over close to when it actually does rather than up to a second late. */
internal const val VOICE_NOTE_TICK_MS = 200L

/**
 * A fresh destination for one take — a new, randomly-named file every time, so a re-record
 * (this take discarded, or simply a second hold) never collides with the file before it. See
 * [stagedAttachmentFile] for what it shares with a capture, and for the main-thread caveat.
 */
internal fun newVoiceNoteFile(cacheDir: File): File =
    stagedAttachmentFile(cacheDir, VOICE_NOTE_CACHE_DIR, "${UUID.randomUUID()}.ogg")

/**
 * The one Android object [VoiceRecorder] touches — a thin seam over [android.media.MediaRecorder]
 * so the state machine above it is testable without a real encoder, the same reasoning
 * `AudioEngine` gives `AudioPlaybackController`.
 */
internal interface VoiceRecorderEngine {
    /** Begins writing to [file]. Throws on a hard failure (e.g. the mic is unavailable). */
    fun start(file: File)

    /** Throws if the underlying encoder rejects the stop — notably, on some devices, a take too
     * short to have produced a valid frame. [VoiceRecorder.stop] is what decides whether that is
     * actually a problem, since a take this short is discarded either way. */
    fun stop()
    fun release()

    /** Suspends writing without ending the take — `MediaRecorder.pause()`/`.resume()`, API 24+.
     * Throws on a hard failure the same way [start] does. */
    fun pause()
    fun resume()

    /** `MediaRecorder.getMaxAmplitude()` — the peak input level since the last call, 0..32767.
     * The platform docs leave its behaviour undefined while paused or freshly resumed;
     * [VoiceRecorder.maxAmplitude] is what keeps this from ever being called in that window,
     * rather than this seam having to guess at what it would return. */
    fun maxAmplitude(): Int
}

/** [VoiceRecorderEngine] backed by a real [MediaRecorder] — never unit-tested directly (there is
 * no JVM encoder to run it against); [VoiceRecorder]'s own tests inject a fake instead.
 *
 * **`OutputFormat.OGG` + `AudioEncoder.OPUS` need API 29**, and this app's `minSdk` lands exactly
 * on that floor — confirmed against `app/build.gradle.kts` rather than assumed, so there is no
 * pre-29 fallback to design around.
 */
internal class AndroidVoiceRecorderEngine : VoiceRecorderEngine {
    private var recorder: MediaRecorder? = null

    @Suppress("DEPRECATION") // The Context-taking constructor needs API 31; this one has covered minSdk 29 since MediaRecorder existed.
    override fun start(file: File) {
        val newRecorder = MediaRecorder()
        recorder = newRecorder
        newRecorder.setAudioSource(MediaRecorder.AudioSource.MIC)
        newRecorder.setOutputFormat(MediaRecorder.OutputFormat.OGG)
        newRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
        newRecorder.setOutputFile(file.absolutePath)
        newRecorder.prepare()
        newRecorder.start()
    }

    override fun stop() {
        recorder?.stop()
    }

    override fun release() {
        recorder?.release()
        recorder = null
    }

    override fun pause() {
        recorder?.pause()
    }

    override fun resume() {
        recorder?.resume()
    }

    override fun maxAmplitude(): Int = recorder?.maxAmplitude ?: 0
}

/** Where one take currently stands. */
internal sealed interface VoiceRecorderState {
    /** Nothing captured, nothing held on disk. */
    data object Idle : VoiceRecorderState

    /** A `MediaRecorder` is live, writing to a temp file. */
    data object Recording : VoiceRecorderState

    /** Capture suspended without ending the take — the same live `MediaRecorder`, not writing.
     * [VoiceRecorder.stop]/[VoiceRecorder.cancel] tear this down exactly as they do
     * [Recording]; only [VoiceRecorder.pause]/[VoiceRecorder.resume] treat it differently. */
    data object Paused : VoiceRecorderState

    /** Capture ended and the clip stayed on disk. [durationMs] is measured against the injected
     * clock, not read back from the file, so it is available the instant capture stops. */
    data class Stopped(val file: File, val durationMs: Long) : VoiceRecorderState

    /** The take was thrown away — a slide-to-cancel latched. Terminal: nothing after this state
     * ever reads the file again, and [VoiceRecorder.start] treats it like any other non-Recording
     * state, so the next hold simply begins a fresh take. */
    data object Cancelled : VoiceRecorderState
}

/**
 * One take's own state machine — plain and Compose-free, the same shape `FileChipDownload`
 * gives the file chip's download (`FileChipDownloadState.kt`): easy to test directly, every
 * transition's return value the same [VoiceRecorderState] [current] itself settles on.
 *
 * [cacheDir] and [engineFactory] are suppliers, not resolved values, so a disk touch
 * ([newVoiceNoteFile]'s `mkdirs()`) or an encoder spin-up never happens before [start] is
 * actually called — the caller decides what thread that runs on. [elapsedRealtimeMs] is a clock
 * reading, injected so a test can drive duration without a real wall clock.
 *
 * [start]/[pause]/[resume]/[stop]/[cancel] all take [mutex] before touching [engine] — every one
 * of them is a full state transition, and two running at once is reachable in this app, not
 * hypothetical: the 5-minute cap and a send tapped in the same instant both read `current` and
 * both call [stop] from their own `withContext(voiceIoDispatcher)` block, which is a *pool*, so
 * they can land on different threads with no ordering between them. Closed here, on the class,
 * rather than guarded at each call site — a call site is exactly the thing this file keeps
 * growing, and a guard that has to be remembered at a fourth or fifth one is a guard that will
 * eventually be forgotten at it. A transition that blocks inside the lock (a wedged
 * `MediaRecorder.stop()`, the exact failure `ChatViewModel.stopVoiceTakeOnBackground`'s own doc
 * records) still blocks every later transition behind it — that is accepted, not overlooked: a
 * wedged encoder was already going to poison anything reading [current] afterward, and moving the
 * trigger that used to reach a wedged `stop()` to `ON_PAUSE` is what keeps the lock from ever
 * being asked to wait on one in the first place.
 *
 * [current] is a [StateFlow], not a plain property with a private setter — a caller that needs to
 * know only "is there still a live take" (the locked bar's pause/resume control) reads this
 * directly rather than a second, hand-toggled flag mirroring it: nothing can desync from a value
 * because nothing is copying it anywhere. [currentFlow] is where the five transitions above
 * actually write; there is no separate backing field for them to fall out of step with.
 */
internal class VoiceRecorder(
    private val cacheDir: () -> File,
    private val engineFactory: () -> VoiceRecorderEngine,
    private val elapsedRealtimeMs: () -> Long,
) {
    private val currentFlow = MutableStateFlow<VoiceRecorderState>(VoiceRecorderState.Idle)
    val current: StateFlow<VoiceRecorderState> = currentFlow.asStateFlow()

    private val mutex = Mutex()

    private var engine: VoiceRecorderEngine? = null
    private var file: File? = null
    private var startedAtMs: Long = 0L

    /** Total ms spent paused across every pause/resume cycle so far this take, plus
     * [pausedSinceMs] for the span still open — [elapsedMs] is what turns the two into the one
     * number both the live timer and [stop]'s own duration go through, so neither computes it
     * independently. */
    private var pausedAccumulatedMs: Long = 0L

    /** When the current pause began, or `null` while not paused. */
    private var pausedSinceMs: Long? = null

    /** Active capture time so far — wall time since [start] minus every paused span, including
     * one still open. The single reader [stop]'s [VoiceRecorderState.Stopped.durationMs] and the
     * caller's live timer both go through, so a pause freezes both by construction rather than
     * needing its own branch in either. */
    fun elapsedMs(): Long {
        val now = elapsedRealtimeMs()
        val openPauseMs = pausedSinceMs?.let { now - it } ?: 0L
        return now - startedAtMs - pausedAccumulatedMs - openPauseMs
    }

    /** The take's current peak input level, or `null` while there is nothing live to read one
     * from. Deliberately narrower than [elapsedMs]'s own reach: [VoiceRecorderState.Paused]
     * returns `null` here rather than a reading, since [VoiceRecorderEngine.maxAmplitude] leaves
     * that case undefined — a caller polling this is what "flattened, never blanked" means in
     * practice, holding whatever samples it already has instead of asking the engine for one it
     * cannot trust. */
    fun maxAmplitude(): Int? {
        if (currentFlow.value !is VoiceRecorderState.Recording) return null
        return engine?.maxAmplitude()
    }

    /** Releases [activeEngine] and deletes [activeFile] — the terminal cleanup a discarded
     * sub-second take, a hard failure, and a mid-take cancel all end with, so the three paths
     * that end without a usable file don't each restate it. Callers are responsible for stopping
     * the engine first where that is still meaningful; this only ever tears down. */
    private fun releaseAndDelete(activeFile: File, activeEngine: VoiceRecorderEngine?) {
        activeEngine?.release()
        activeFile.delete()
        engine = null
        file = null
    }

    /**
     * Begins a fresh take. A no-op while already [VoiceRecorderState.Recording] or
     * [VoiceRecorderState.Paused] — every other state (including [VoiceRecorderState.Stopped])
     * starts a new one, the same "new file per attempt" posture [newVoiceNoteFile] already takes:
     * a take nobody has claimed yet is simply abandoned on disk, harmless the same way an
     * orphaned cache file from app death is (see this class's own callers).
     *
     * A hard failure — the encoder throws on `start` — deletes whatever the failed attempt wrote
     * and leaves [current] at [VoiceRecorderState.Idle], never a stale [VoiceRecorderState.Recording].
     */
    suspend fun start(): Unit = mutex.withLock {
        if (currentFlow.value is VoiceRecorderState.Recording || currentFlow.value is VoiceRecorderState.Paused) return@withLock
        val target = newVoiceNoteFile(cacheDir())
        val newEngine = engineFactory()
        try {
            newEngine.start(target)
        } catch (e: RuntimeException) {
            newEngine.release()
            target.delete()
            currentFlow.value = VoiceRecorderState.Idle
            return@withLock
        }
        engine = newEngine
        file = target
        startedAtMs = elapsedRealtimeMs()
        pausedAccumulatedMs = 0L
        pausedSinceMs = null
        currentFlow.value = VoiceRecorderState.Recording
    }

    /**
     * Suspends capture without ending the take — a no-op from anything but
     * [VoiceRecorderState.Recording], mirroring [stop]/[cancel]'s own idempotence on a state that
     * cannot be acted on. An engine that throws is a hard failure exactly like one on [start]: the
     * take cannot be trusted past it, so it is torn down and deleted rather than left in a state
     * nothing can verify.
     */
    suspend fun pause(): VoiceRecorderState = mutex.withLock {
        if (currentFlow.value !is VoiceRecorderState.Recording) return@withLock currentFlow.value
        val activeFile = file ?: return@withLock currentFlow.value
        val activeEngine = engine
        try {
            activeEngine?.pause()
        } catch (e: RuntimeException) {
            releaseAndDelete(activeFile, activeEngine)
            currentFlow.value = VoiceRecorderState.Idle
            return@withLock currentFlow.value
        }
        pausedSinceMs = elapsedRealtimeMs()
        currentFlow.value = VoiceRecorderState.Paused
        currentFlow.value
    }

    /**
     * Resumes a paused take — a no-op from anything but [VoiceRecorderState.Paused]. Folds the
     * span just closed into [pausedAccumulatedMs] before clearing [pausedSinceMs], so [elapsedMs]
     * never double-counts it. An engine failure is handled the same as [pause]'s own.
     */
    suspend fun resume(): VoiceRecorderState = mutex.withLock {
        if (currentFlow.value !is VoiceRecorderState.Paused) return@withLock currentFlow.value
        val activeFile = file ?: return@withLock currentFlow.value
        val activeEngine = engine
        try {
            activeEngine?.resume()
        } catch (e: RuntimeException) {
            releaseAndDelete(activeFile, activeEngine)
            currentFlow.value = VoiceRecorderState.Idle
            return@withLock currentFlow.value
        }
        pausedSinceMs?.let { pausedAccumulatedMs += elapsedRealtimeMs() - it }
        pausedSinceMs = null
        currentFlow.value = VoiceRecorderState.Recording
        currentFlow.value
    }

    /**
     * Stops capture — called by both a release and the 5-minute cap, never a second path. The
     * cap's own coroutine calls this and nothing else: it does not touch whatever is tracking the
     * still-live gesture, which is what lets the gesture outlive the cap.
     *
     * Idempotent: once [current] has already left [VoiceRecorderState.Recording]/
     * [VoiceRecorderState.Paused] — a release finding the cap got here first — a second call is a
     * safe no-op that returns the state already reached, so neither caller has to check who got
     * there first. Reachable from [VoiceRecorderState.Paused] too — a stop arriving while paused
     * (the lock bar's send tapped mid-pause) tears down exactly as one from
     * [VoiceRecorderState.Recording] does; [elapsedMs] already excludes the open pause, so the
     * duration below needs no extra branch for it.
     *
     * A take under [VOICE_NOTE_MIN_KEEP_MS] is discarded regardless of whether the engine's own
     * `stop()` succeeds or throws — a take this short can make some encoders throw on stop, and
     * the outcome (the file goes away) is identical either way. At or past that floor, an
     * engine failure is treated as a hard failure: the temp file goes with it, same as a failed
     * `start`, rather than settling into a [VoiceRecorderState.Stopped] pointing at a broken file.
     */
    suspend fun stop(): VoiceRecorderState = mutex.withLock { stopLocked() }

    /**
     * Stops capture if still active, then atomically transfers ownership of the finished take to
     * the single winning caller and resets the recorder to [VoiceRecorderState.Idle].
     *
     * Any concurrent or subsequent caller (duplicate send tap, stale release, late cancel/discard,
     * or teardown) sees [VoiceRecorderState.Idle] and gets `null`, making it structurally
     * impossible for two outbound rows to reference the same recording file or for a late cancel
     * to delete a file already handed to the outbox.
     */
    suspend fun stopAndClaim(): VoiceRecorderState.Stopped? = mutex.withLock {
        val stopped = stopLocked() as? VoiceRecorderState.Stopped ?: return@withLock null
        currentFlow.value = VoiceRecorderState.Idle
        stopped
    }

    private fun stopLocked(): VoiceRecorderState {
        if (currentFlow.value !is VoiceRecorderState.Recording && currentFlow.value !is VoiceRecorderState.Paused) return currentFlow.value
        val activeFile = file ?: return currentFlow.value
        val activeEngine = engine
        val durationMs = elapsedMs()

        if (durationMs < VOICE_NOTE_MIN_KEEP_MS) {
            runCatching { activeEngine?.stop() }
            releaseAndDelete(activeFile, activeEngine)
            currentFlow.value = VoiceRecorderState.Idle
            return currentFlow.value
        }

        try {
            activeEngine?.stop()
        } catch (e: RuntimeException) {
            releaseAndDelete(activeFile, activeEngine)
            currentFlow.value = VoiceRecorderState.Idle
            return currentFlow.value
        }
        activeEngine?.release()
        engine = null
        file = null
        currentFlow.value = VoiceRecorderState.Stopped(activeFile, durationMs)
        return currentFlow.value
    }

    /**
     * Throws away the current take — called once a slide-to-cancel latches. Handles every state
     * the gesture can still be alive in: [VoiceRecorderState.Recording] and
     * [VoiceRecorderState.Paused] (cancelled before the cap, paused or not — a paused take tears
     * down exactly the same, there is just nothing new for the engine to have written since), where
     * it stops the engine first, and [VoiceRecorderState.Stopped] (the cap already stopped capture
     * but left the gesture live — see [stop]'s own note — and the cancel arrived after it), where
     * there is nothing left to stop, only the file to delete. Either way lands in
     * [VoiceRecorderState.Cancelled].
     *
     * A no-op from [VoiceRecorderState.Idle] or an already-[VoiceRecorderState.Cancelled] state —
     * there is nothing to throw away.
     */
    suspend fun cancel(): VoiceRecorderState = mutex.withLock {
        when (val state = currentFlow.value) {
            is VoiceRecorderState.Recording, is VoiceRecorderState.Paused -> {
                val activeFile = file ?: return@withLock currentFlow.value
                val activeEngine = engine
                runCatching { activeEngine?.stop() }
                releaseAndDelete(activeFile, activeEngine)
            }
            is VoiceRecorderState.Stopped -> state.file.delete()
            else -> return@withLock currentFlow.value
        }
        currentFlow.value = VoiceRecorderState.Cancelled
        currentFlow.value
    }
}

/** What the mic does with a `RECORD_AUDIO` runtime permission result — pulled out of
 * `ChatScreen`'s launcher callback so the denied branch (a plain signal, never a silent no-op —
 * §7b) is one function a test can call directly, mirroring `CameraCapture.kt`'s own
 * `onCameraPermissionResult`. */
internal fun onRecordAudioPermissionResult(granted: Boolean, onGranted: () -> Unit, onDenied: () -> Unit) {
    if (granted) onGranted() else onDenied()
}
