package com.jarvis.app.data.live

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.telecom.CallEndpointCompat
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.chat.MessagesApi
import com.jarvis.app.data.events.EventStream
import com.jarvis.app.data.network.AttachmentUploadSource
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.time.Instant

/**
 * App-scoped controller owning the single active Jarvis Live session.
 *
 * Lives in [com.jarvis.app.AppContainer] (never screen-scoped) so:
 * - The Return-to-Live bar can show it from any screen, and [LiveCallService] keeps it running
 *   while the app is in the background.
 * - `EventStream` stays running and `Notifier` stays suppressed while Live is active.
 * - `SettingsViewModel.signOut()` can terminate any active session cleanly.
 *
 * Threading: the session's lifecycle state (engine, reconnect count, call id, transcript
 * bookkeeping) changes only on the main thread — UI calls, notification actions, Telecom, the
 * idle watchdog and socket control events all arrive there. Audio stays off it: mic chunks run
 * on the capture thread and playback on OkHttp's, which is also where an interruption flushes
 * playback so stale speech can't slip in behind it. [uiState] is updated atomically from all.
 */
class LiveSessionController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val sessionRepository: SessionRepository,
    private val eventStream: EventStream,
    private val messageCache: MessageCache,
    httpClient: OkHttpClient,
    private val messagesApi: MessagesApi? = null,
    private val attachmentSource: AttachmentUploadSource? = null,
    private val preferencesStore: LivePreferencesStore? = null,
    private val defaultVoice: String = DEFAULT_VOICE,
) {
    private val client = LiveSessionClient(httpClient)
    private val main = CoroutineScope(scope.coroutineContext + Dispatchers.Main.immediate)

    @Volatile private var audioEngine: LiveAudioEngine? = null
    private var sseJob: Job? = null
    private var startJob: Job? = null
    private var reconnectJob: Job? = null
    private var uploadJob: Job? = null
    private var pendingStopJob: Job? = null
    private var sessionGen: Long = 0L
    private var reconnectAttempts = 0
    private var greetingDue = false
    private var manualStop = false
    private var initialRouteChosen = false
    private var currentEndpointType: Int? = null
    private var proximityWakeLock: PowerManager.WakeLock? = null

    /** One id per call, kept across reconnects (Wi-Fi <-> mobile) so the agent resumes it. */
    private var callId: String? = null

    private val telecom = LiveTelecom(context, main)
    private val idleWatchdog = LiveIdleWatchdog(
        scope = main,
        now = SystemClock::elapsedRealtime,
        onWarning = ::onIdleWarning,
        onExpired = ::onIdleExpired,
    )
    private val replyWait = LiveReplyWait(
        scope = main,
        now = SystemClock::elapsedRealtime,
        onWaiting = ::onReplyWaiting,
    )

    /** Causal 24 kHz prosody analyzer driving the native Compose `JarvisAvatar`. */
    val prosodyAnalyzer: PcmProsodyAnalyzer = PcmProsodyAnalyzer()

    /** Optional hook for additional outgoing 24 kHz voice consumers. */
    @Volatile
    var onAudioOutListener: ((ByteArray) -> Unit)? = null

    private val _uiState = MutableStateFlow(LiveUiState())
    val uiState: StateFlow<LiveUiState> = _uiState.asStateFlow()

    private val _cards = MutableStateFlow(LiveCallCards())

    /** Kept apart from [uiState], which changes with every mic level. */
    val cards: StateFlow<LiveCallCards> = _cards.asStateFlow()

    private var lastTranscriptRole: String? = null
    private var turnCompleted = false

    fun startSession(voice: String? = null) {
        if (_uiState.value.isActive) return
        manualStop = false
        reconnectAttempts = 0
        greetingDue = true
        startJob?.cancel()
        reconnectJob?.cancel()
        uploadJob?.cancel()
        val gen = ++sessionGen
        prosodyAnalyzer.reset(resetBaseline = true)
        callId = "c_" + java.util.UUID.randomUUID().toString().replace("-", "")
        _uiState.value = LiveUiState(state = LiveState.CONNECTING)
        _cards.value = LiveCallCards(startedAt = Instant.now())
        LiveCallNotifications.clearIdleEnded(context)
        startJob = main.launch {
            val newestHeld = messageCache.syncAnchor() ?: 0
            if (manualStop || gen != sessionGen) return@launch
            _cards.update { it.copy(afterServerId = newestHeld) }
            val session = sessionRepository.currentSession()
            if (manualStop || gen != sessionGen) return@launch
            if (session == null) {
                _uiState.update { it.copy(state = LiveState.ERROR, errorMessage = "Not signed in.") }
                return@launch
            }
            val livePrefs = runCatching { preferencesStore?.prefs?.first() }.getOrNull()
            val resolvedVoice = voice ?: livePrefs?.voice ?: defaultVoice
            val resolvedLiveMode = livePrefs?.mode ?: LiveMode.GEMINI_LIVE
            val resolvedMode = resolvedLiveMode.wireValue
            _uiState.update { it.copy(activeMode = resolvedLiveMode) }
            if (manualStop || gen != sessionGen) return@launch
            // Wait for any previous AudioRecord/AudioTrack teardown to finish before opening a new one.
            pendingStopJob?.join()
            if (manualStop || gen != sessionGen) return@launch
            eventStream.setLiveForeground(true)
            if (sseJob == null || sseJob?.isActive != true) {
                sseJob = scope.launch { eventStream.run() }
            }
            connectInternal(session.connection.baseUrl, session.token, resolvedVoice, resolvedMode)
        }
    }

    /**
     * True once per call. The call outlives the Live screen, so the screen cannot tell a new call
     * from one it is returning to, or from a reconnect. A screen that closes takes the greeting with
     * it, so a call left while connecting does not wave when reopened later.
     */
    fun takeGreeting(): Boolean = greetingDue.also { greetingDue = false }

    fun closeCard(serverId: Int) = _cards.update { it.copy(closedIds = it.closedIds + serverId) }

    /** Jarvis pointed at these cards, or the user opened one before Jarvis got to it. */
    fun markPointed(serverIds: Set<Int>) = _cards.update { it.copy(pointedIds = it.pointedIds + serverIds) }

    fun toggleMute() {
        val next = !_uiState.value.muted
        audioEngine?.setMuted(next)
        _uiState.update { it.copy(muted = next) }
    }

    fun selectAudioOption(option: LiveAudioOption) {
        option.endpointId?.let(telecom::selectEndpoint)
    }

    /** "Keep going" on the idle warning: restart the silence clock. */
    fun keepGoing() {
        idleWatchdog.touch()
        _uiState.update { it.copy(idleSecondsLeft = null) }
    }

    fun sendImageAttachment(attachmentId: String): Boolean {
        idleWatchdog.touch()
        val payload = buildJsonObject {
            put("type", "image_attachment")
            put("attachment_id", attachmentId)
        }.toString()
        return client.sendJson(payload)
    }

    /**
     * Uploads a picked/captured image via `POST /v1/attachments` and immediately notifies
     * Gemini Live via `{"type":"image_attachment","attachment_id":...}` so Jarvis sees it natively.
     */
    fun uploadAndSendPhoto(uri: Uri) {
        val api = messagesApi ?: return
        val source = attachmentSource ?: return
        val gen = sessionGen
        uploadJob?.cancel()
        uploadJob = scope.launch {
            _uiState.update {
                it.copy(
                    uploadingAttachment = true,
                    attachmentNotice = "Sharing photo…",
                )
            }
            val session = sessionRepository.currentSession()
            if (gen != sessionGen || !_uiState.value.isActive) return@launch
            if (session == null) {
                _uiState.update { it.copy(uploadingAttachment = false, attachmentNotice = "Not signed in.") }
                return@launch
            }
            val uriStr = uri.toString()
            val (mime, filename, sizeBytes) = withContext(Dispatchers.IO) {
                val resolvedMime = context.contentResolver.getType(uri) ?: "image/jpeg"
                val ext = resolvedMime.substringAfter('/', "jpg").substringBefore(';')
                val resolvedName = "live_photo_${System.currentTimeMillis()}.$ext"
                val resolvedSize = runCatching {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
                }.getOrNull()?.takeIf { it > 0L }
                Triple(resolvedMime, resolvedName, resolvedSize)
            }

            val outcome = runCatching {
                api.uploadAttachment(
                    baseUrl = session.connection.baseUrl,
                    token = session.token,
                    mimeType = mime,
                    filename = filename,
                    sizeBytes = sizeBytes,
                    width = null,
                    height = null,
                    blurPreview = null,
                    durationMs = null,
                    openBytes = { source.open(uriStr) },
                )
            }.getOrNull()

            if (gen != sessionGen || !_uiState.value.isActive) return@launch
            when (outcome) {
                is NetworkOutcome.Success -> {
                    val sent = sendImageAttachment(outcome.body.id)
                    val isPipeline = _uiState.value.activeMode == LiveMode.PIPELINE
                    if (sent && !isPipeline) main.launch { expectReply() }
                    val notice = when {
                        !sent -> "Live session not ready"
                        isPipeline -> "Photo ready — ask about it"
                        else -> "Photo shared with Jarvis"
                    }
                    _uiState.update {
                        it.copy(
                            uploadingAttachment = false,
                            attachmentNotice = notice,
                            lastSharedPhotoUri = if (sent) uriStr else it.lastSharedPhotoUri,
                            photoStaged = if (sent) isPipeline else it.photoStaged,
                        )
                    }
                    delay(2_600L)
                    _uiState.update {
                        if (it.attachmentNotice == notice) it.copy(attachmentNotice = null) else it
                    }
                }
                else -> {
                    val notice = "Couldn't upload photo"
                    _uiState.update {
                        it.copy(uploadingAttachment = false, attachmentNotice = notice)
                    }
                    delay(2_600L)
                    _uiState.update {
                        if (it.attachmentNotice == notice) it.copy(attachmentNotice = null) else it
                    }
                }
            }
        }
    }

    fun endSession() {
        manualStop = true
        sessionGen += 1
        startJob?.cancel()
        startJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        uploadJob?.cancel()
        uploadJob = null
        val wsToClose = client.detach()
        val engineToStop = audioEngine
        audioEngine = null
        prosodyAnalyzer.reset(resetBaseline = true)
        eventStream.setLiveForeground(false)
        sseJob?.cancel()
        sseJob = null
        endCall()
        _uiState.value = LiveUiState(state = LiveState.IDLE)
        // Offload WS close + AudioRecord/AudioTrack teardown to IO so the hang-up animation
        // runs at 120fps on the main thread with zero hitch; tracked so a fast redial awaits it.
        pendingStopJob = scope.launch(Dispatchers.IO) {
            wsToClose?.close(1000, "client_closed")
            engineToStop?.stop()
        }
    }

    private fun connectInternal(baseUrl: String, token: String, voice: String, mode: String) {
        val engine = audioEngine ?: LiveAudioEngine(
            context = context,
            onMicChunk = { pcm -> client.sendMicPcm(pcm) },
            onMicLevel = { level ->
                if (level > VOICE_LEVEL) replyWait.heardVoice()
                _uiState.update { cur ->
                    val smoothed = cur.micLevel * 0.55f + level * 0.45f
                    if (kotlin.math.abs(smoothed - cur.micLevel) > 0.015f || (level == 0f && cur.micLevel != 0f)) {
                        cur.copy(micLevel = if (level == 0f && smoothed < 0.02f) 0f else smoothed)
                    } else {
                        cur
                    }
                }
            },
        ).also { audioEngine = it }

        if (!engine.start()) {
            teardownInternal()
            _uiState.update {
                it.copy(state = LiveState.ERROR, errorMessage = "Microphone permission required.")
            }
            return
        }

        // Both are no-ops on a reconnect: the call and its silence clock outlive the socket.
        if (_uiState.value.callStartedAtMillis == 0L) {
            telecom.start(telecomListener)
            idleWatchdog.start()
        }

        client.connect(
            baseUrl = baseUrl,
            token = token,
            voice = voice,
            callId = callId,
            mode = mode,
            onAudioOut = { pcm24k ->
                audioEngine?.writePlayback(pcm24k)
                if (!_uiState.value.onHold) {
                    prosodyAnalyzer.feedPcm16(pcm24k)
                }
                onAudioOutListener?.invoke(pcm24k)
                idleWatchdog.touch()
                _uiState.update { cur ->
                    // Do not yank THINKING -> SPEAKING on trailing filler PCM while a tool is actively running
                    // (otherwise TurnComplete immediately yanks it right back to THINKING).
                    if (cur.state == LiveState.LISTENING ||
                        (cur.state == LiveState.THINKING && cur.activeToolName == null)
                    ) {
                        cur.copy(state = LiveState.SPEAKING)
                    } else {
                        cur
                    }
                }
            },
            onControl = { event ->
                if (event is LiveControlEvent.Interrupted) {
                    audioEngine?.flushPlayback()
                    prosodyAnalyzer.reset()
                }
                main.launch { handleControlEvent(event) }
            },
            onClosed = { code, _ -> main.launch { onSocketClosed(code, baseUrl, token, voice, mode) } },
            onFailure = { _, statusCode ->
                main.launch { onSocketFailure(statusCode, baseUrl, token, voice, mode) }
            },
        )
    }

    private fun onSocketFailure(
        statusCode: Int?,
        baseUrl: String,
        token: String,
        voice: String,
        mode: String,
    ) {
        if (manualStop) return
        if (statusCode == 401 || statusCode == 403) {
            teardownInternal()
            _uiState.update {
                it.copy(state = LiveState.ERROR, errorMessage = "Session expired. Please sign in again.")
            }
            return
        }
        maybeReconnect(baseUrl, token, voice, mode)
    }

    private fun onSocketClosed(
        code: Int,
        baseUrl: String,
        token: String,
        voice: String,
        mode: String,
    ) {
        if (manualStop) return
        if (code == LiveSessionClient.CLOSE_AGENT_UNAVAILABLE) {
            teardownInternal()
            _uiState.update {
                it.copy(state = LiveState.ERROR, errorMessage = "Jarvis is offline.")
            }
        } else if (code == LiveSessionClient.CLOSE_REPLACED) {
            teardownInternal()
            _uiState.value = LiveUiState(state = LiveState.IDLE)
        } else {
            maybeReconnect(baseUrl, token, voice, mode)
        }
    }

    private fun handleControlEvent(event: LiveControlEvent) {
        if (event !is LiveControlEvent.Unknown) idleWatchdog.touch()
        when (event) {
            is LiveControlEvent.Ready -> {
                reconnectAttempts = 0
                _uiState.update {
                    it.copy(
                        state = LiveState.LISTENING,
                        mood = LiveMood.NEUTRAL,
                        errorMessage = null,
                        readySeq = it.readySeq + 1,
                    )
                }
            }
            is LiveControlEvent.Transcript -> {
                // Decided before the updates below, which re-run when a mic-level update races them.
                val fromUser = event.role == "user"
                val freshUser = turnCompleted || lastTranscriptRole == "assistant"
                val freshAssistant = lastTranscriptRole == "user"
                turnCompleted = false
                lastTranscriptRole = if (fromUser) "user" else "assistant"
                if (fromUser) {
                    _uiState.update { cur ->
                        val nextUser = if (freshUser) {
                            event.text.trimStart()
                        } else {
                            appendTranscriptChunk(cur.userCaption, event.text)
                        }
                        cur.copy(
                            userCaption = nextUser.takeLast(600),
                            assistantCaption = if (freshUser) "" else cur.assistantCaption,
                            photoStaged = false,
                        )
                    }
                    expectReply()
                } else {
                    replyWait.cancel()
                    _uiState.update { cur ->
                        val nextAssistant = if (freshAssistant) {
                            event.text.trimStart()
                        } else {
                            appendTranscriptChunk(cur.assistantCaption, event.text)
                        }
                        cur.copy(assistantCaption = nextAssistant.takeLast(2000))
                    }
                }
            }
            LiveControlEvent.Interrupted -> {
                turnCompleted = false
                _uiState.update {
                    it.copy(
                        state = LiveState.LISTENING,
                        mood = LiveMood.NEUTRAL,
                        interruptSeq = it.interruptSeq + 1,
                    )
                }
                // The words that cut Jarvis off can be transcribed before the interruption lands.
                if (lastTranscriptRole == "user") expectReply()
            }
            LiveControlEvent.TurnComplete -> {
                replyWait.cancel()
                turnCompleted = true
                _uiState.update {
                    it.copy(
                        state = if (it.activeToolName != null) LiveState.THINKING else LiveState.LISTENING,
                        mood = LiveMood.NEUTRAL,
                    )
                }
            }
            is LiveControlEvent.ToolStatus -> {
                if (event.state == "running") {
                    replyWait.cancel()
                    _uiState.update {
                        it.copy(
                            state = LiveState.THINKING,
                            activeToolName = event.name,
                            photoStaged = if (event.name == "ask_jarvis") false else it.photoStaged,
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            activeToolName = null,
                            state = if (it.state == LiveState.THINKING) LiveState.LISTENING else it.state,
                        )
                    }
                    expectReply()
                }
            }
            is LiveControlEvent.Mood -> _uiState.update { it.copy(mood = event.mood) }
            is LiveControlEvent.Unknown -> Unit
        }
    }

    /** Speech already playing is the reply, and a late transcript must not start another wait. */
    private fun expectReply() {
        if (_uiState.value.state == LiveState.LISTENING || replyPending()) replyWait.expect()
    }

    private fun replyPending(): Boolean =
        _uiState.value.let { it.state == LiveState.THINKING && it.activeToolName == null }

    private fun onReplyWaiting(waiting: Boolean) {
        _uiState.update { cur ->
            when {
                waiting && cur.state == LiveState.LISTENING && !cur.onHold -> cur.copy(state = LiveState.THINKING)
                !waiting && cur.state == LiveState.THINKING && cur.activeToolName == null ->
                    cur.copy(state = LiveState.LISTENING)
                else -> cur
            }
        }
    }

    private fun maybeReconnect(baseUrl: String, token: String, voice: String, mode: String) {
        if (reconnectAttempts >= 1) {
            teardownInternal()
            _uiState.update {
                it.copy(state = LiveState.ERROR, errorMessage = "Connection lost.")
            }
            return
        }
        reconnectAttempts += 1
        replyWait.cancel()
        val gen = sessionGen
        _uiState.update {
            it.copy(
                state = LiveState.RECONNECTING,
                mood = LiveMood.NEUTRAL,
                photoStaged = false,
                uploadingAttachment = false,
                lastSharedPhotoUri = if (it.photoStaged) null else it.lastSharedPhotoUri,
            )
        }
        reconnectJob?.cancel()
        reconnectJob = main.launch {
            delay(1_200L)
            if (!manualStop && gen == sessionGen) {
                connectInternal(baseUrl, token, voice, mode)
            }
        }
    }

    private fun teardownInternal() {
        sessionGen += 1
        startJob?.cancel()
        startJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        uploadJob?.cancel()
        uploadJob = null
        val wsToClose = client.detach()
        val engineToStop = audioEngine
        audioEngine = null
        prosodyAnalyzer.reset(resetBaseline = true)
        eventStream.setLiveForeground(false)
        sseJob?.cancel()
        sseJob = null
        endCall()
        _uiState.update {
            it.copy(
                mood = LiveMood.NEUTRAL,
                onHold = false,
                idleSecondsLeft = null,
                callStartedAtMillis = 0L,
                audioOptions = emptyList(),
                photoStaged = false,
                uploadingAttachment = false,
                lastSharedPhotoUri = null,
            )
        }
        pendingStopJob = scope.launch(Dispatchers.IO) {
            wsToClose?.close(1000, "client_closed")
            engineToStop?.stop()
        }
    }

    /** Hangs up the Telecom call and drops the foreground service; safe to call twice. */
    private fun endCall() {
        idleWatchdog.stop()
        replyWait.cancel()
        telecom.stop()
        LiveCallService.stop(context)
        initialRouteChosen = false
        currentEndpointType = null
        releaseProximityWakeLock()
    }

    @SuppressLint("WakelockTimeout")
    private fun updateProximityWakeLock() {
        val shouldHold = _uiState.value.isActive &&
            !_uiState.value.onHold &&
            currentEndpointType == CallEndpointCompat.TYPE_EARPIECE
        if (shouldHold) {
            val lock = proximityWakeLock ?: run {
                val pm = context.getSystemService(PowerManager::class.java) ?: return
                if (!pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) return
                pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, PROXIMITY_LOCK_TAG)
                    .also { proximityWakeLock = it }
            }
            if (!lock.isHeld) {
                runCatching { lock.acquire(PROXIMITY_LOCK_TIMEOUT_MS) }
            }
        } else {
            releaseProximityWakeLock()
        }
    }

    private fun releaseProximityWakeLock() {
        val lock = proximityWakeLock ?: return
        if (lock.isHeld) {
            runCatching { lock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY) }
        }
    }

    private fun onCallRunning() {
        _uiState.update { it.copy(callStartedAtMillis = System.currentTimeMillis()) }
        LiveCallService.start(context)
    }

    private val telecomListener = object : LiveTelecom.Listener {
        override fun onCallStarted() = onCallRunning()

        // Without Telecom the call still runs and can still go to the background; only system
        // routing and hold are lost.
        override fun onCallUnavailable(error: Throwable) = onCallRunning()

        override fun onHoldChanged(held: Boolean) {
            audioEngine?.setHeld(held)
            if (held) {
                replyWait.cancel()
                onReplyWaiting(false)
                prosodyAnalyzer.reset()
                idleWatchdog.pause()
            } else {
                idleWatchdog.resume()
            }
            _uiState.update { it.copy(onHold = held) }
            updateProximityWakeLock()
        }

        override fun onRemoteDisconnect() {
            if (_uiState.value.isActive) endSession()
        }

        override fun onEndpointsChanged(current: CallEndpointCompat?, available: List<CallEndpointCompat>) {
            currentEndpointType = current?.type
            audioEngine?.setLocalEffects(current?.type != CallEndpointCompat.TYPE_BLUETOOTH)
            _uiState.update {
                it.copy(
                    audioRoute = current?.let(::routeOf) ?: it.audioRoute,
                    audioOptions = audioOptionsOf(current, available),
                )
            }
            updateProximityWakeLock()
            if (!initialRouteChosen && current != null && available.isNotEmpty()) {
                initialRouteChosen = true
                pickInitialOverrideEndpoint(current, available)?.let { preferred ->
                    telecom.selectEndpoint(preferred.identifier.toString())
                }
            }
        }

        override fun onSystemMuteChanged(muted: Boolean) {
            if (muted == _uiState.value.muted) return
            audioEngine?.setMuted(muted)
            _uiState.update { it.copy(muted = muted) }
        }
    }

    private fun onIdleWarning(secondsLeft: Int?) {
        val first = secondsLeft != null && _uiState.value.idleSecondsLeft == null
        _uiState.update { it.copy(idleSecondsLeft = secondsLeft) }
        if (first) playIdleChime()
    }

    private fun onIdleExpired() {
        endSession()
        LiveCallNotifications.postIdleEnded(context)
    }

    private fun playIdleChime() {
        scope.launch(Dispatchers.IO) {
            val tone = runCatching { ToneGenerator(AudioManager.STREAM_VOICE_CALL, 70) }.getOrNull() ?: return@launch
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 400)
            delay(600)
            tone.release()
        }
    }

    fun sendStagedPhotos(): Boolean {
        if (!_uiState.value.photoStaged) return false
        idleWatchdog.touch()
        val payload = buildJsonObject { put("type", "send_pending_photos") }.toString()
        val sent = client.sendJson(payload)
        if (sent) {
            _uiState.update { it.copy(photoStaged = false, attachmentNotice = null) }
            main.launch { expectReply() }
        }
        return sent
    }

    fun dismissSharedPhoto() {
        if (_uiState.value.photoStaged) {
            val payload = buildJsonObject { put("type", "clear_pending_photos") }.toString()
            client.sendJson(payload)
        }
        _uiState.update {
            it.copy(lastSharedPhotoUri = null, attachmentNotice = null, photoStaged = false)
        }
    }

    companion object {
        const val DEFAULT_VOICE = "Charon"

        /** Mic level above which the user counts as speaking. */
        const val VOICE_LEVEL = 0.08f
        private const val PROXIMITY_LOCK_TAG = "jarvis:live-earpiece-proximity"
        private const val PROXIMITY_LOCK_TIMEOUT_MS = 60 * 60 * 1_000L

        /**
         * Trust Telecom when it already routed to an active Bluetooth or wired headset (avoiding
         * hijacking phone-initiated calls onto a paired Wear OS watch). Only override Telecom's
         * default earpiece to speaker, since Live Mode is a face-to-face voice conversation.
         */
        internal fun pickInitialOverrideEndpoint(
            current: CallEndpointCompat?,
            available: List<CallEndpointCompat>,
        ): CallEndpointCompat? {
            if (current == null || current.type != CallEndpointCompat.TYPE_EARPIECE) return null
            return available.firstOrNull { it.type == CallEndpointCompat.TYPE_SPEAKER }
        }

        internal fun routeOf(endpoint: CallEndpointCompat): LiveAudioRoute = when (endpoint.type) {
            CallEndpointCompat.TYPE_BLUETOOTH -> LiveAudioRoute.BLUETOOTH
            CallEndpointCompat.TYPE_EARPIECE, CallEndpointCompat.TYPE_WIRED_HEADSET -> LiveAudioRoute.EARPIECE
            else -> LiveAudioRoute.SPEAKER
        }

        /** Headsets first, then speaker, then earpiece or wired — with a disabled Bluetooth row
         * when none is connected, so the menu says where a headset would appear. */
        internal fun audioOptionsOf(
            current: CallEndpointCompat?,
            available: List<CallEndpointCompat>,
        ): List<LiveAudioOption> {
            val rank = mapOf(
                CallEndpointCompat.TYPE_BLUETOOTH to 0,
                CallEndpointCompat.TYPE_SPEAKER to 1,
                CallEndpointCompat.TYPE_WIRED_HEADSET to 2,
                CallEndpointCompat.TYPE_EARPIECE to 3,
            )
            val options = available.sortedBy { rank[it.type] ?: 4 }.map { ep ->
                LiveAudioOption(
                    endpointId = ep.identifier.toString(),
                    route = routeOf(ep),
                    label = when (ep.type) {
                        CallEndpointCompat.TYPE_SPEAKER -> "Speaker"
                        CallEndpointCompat.TYPE_EARPIECE -> "Phone"
                        CallEndpointCompat.TYPE_WIRED_HEADSET -> "Wired headset"
                        else -> ep.name.toString().trim().ifEmpty { "Bluetooth" }
                    },
                    enabled = true,
                    selected = ep.identifier == current?.identifier,
                )
            }
            if (available.any { it.type == CallEndpointCompat.TYPE_BLUETOOTH }) return options
            val placeholder = LiveAudioOption(
                endpointId = null,
                route = LiveAudioRoute.BLUETOOTH,
                label = "Bluetooth",
                enabled = false,
                selected = false,
            )
            return listOf(placeholder) + options
        }

        /**
         * Joins streaming ASR/TTS chunks without breaking mid-word tokens while inserting
         * a missing space when a sentence-ending punctuation mark meets the next word directly.
         */
        internal fun appendTranscriptChunk(existing: String, chunk: String): String {
            if (existing.isEmpty()) return chunk
            if (chunk.isEmpty()) return existing
            val last = existing.last()
            val first = chunk.first()
            val needsSpace = last in ".?!:," && !first.isWhitespace() && first.isLetter()
            return if (needsSpace) "$existing $chunk" else existing + chunk
        }
    }
}
