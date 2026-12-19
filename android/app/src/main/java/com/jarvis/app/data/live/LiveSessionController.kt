package com.jarvis.app.data.live

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.SystemClock
import androidx.core.telecom.CallEndpointCompat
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
import okhttp3.OkHttpClient

/**
 * App-scoped controller owning the single active Jarvis Live session.
 *
 * Lives in [com.jarvis.app.AppContainer] (never screen-scoped) so:
 * - The Return-to-Live bar can show it from any screen, and [LiveCallService] keeps it running
 *   while the app is in the background.
 * - `EventStream` stays running and `Notifier` stays suppressed while Live is active.
 * - `SettingsViewModel.signOut()` can terminate any active session cleanly.
 */
class LiveSessionController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val sessionRepository: SessionRepository,
    private val eventStream: EventStream,
    httpClient: OkHttpClient,
    private val messagesApi: MessagesApi? = null,
    private val attachmentSource: AttachmentUploadSource? = null,
    private val preferencesStore: LivePreferencesStore? = null,
    private val defaultVoice: String = DEFAULT_VOICE,
) {
    private val client = LiveSessionClient(httpClient)
    private var audioEngine: LiveAudioEngine? = null
    private var sseJob: Job? = null
    private var reconnectAttempts = 0
    private var manualStop = false
    private var initialRouteChosen = false

    private val telecom = LiveTelecom(context, scope)
    private val idleWatchdog = LiveIdleWatchdog(
        scope = scope,
        now = SystemClock::elapsedRealtime,
        onWarning = ::onIdleWarning,
        onExpired = ::onIdleExpired,
    )

    /** Causal 24 kHz prosody analyzer driving the native Compose `JarvisAvatar`. */
    val prosodyAnalyzer: PcmProsodyAnalyzer = PcmProsodyAnalyzer()

    /** Optional hook for additional outgoing 24 kHz voice consumers. */
    @Volatile
    var onAudioOutListener: ((ByteArray) -> Unit)? = null

    private val _uiState = MutableStateFlow(LiveUiState())
    val uiState: StateFlow<LiveUiState> = _uiState.asStateFlow()

    private var lastTranscriptRole: String? = null
    private var turnCompleted = false

    fun startSession(voice: String? = null) {
        if (_uiState.value.isActive) return
        manualStop = false
        reconnectAttempts = 0
        prosodyAnalyzer.reset(resetBaseline = true)
        _uiState.value = LiveUiState(state = LiveState.CONNECTING)
        LiveCallNotifications.clearIdleEnded(context)
        scope.launch {
            val session = sessionRepository.currentSession()
            if (manualStop) return@launch
            if (session == null) {
                _uiState.update { it.copy(state = LiveState.ERROR, errorMessage = "Not signed in.") }
                return@launch
            }
            val resolvedVoice = voice
                ?: runCatching { preferencesStore?.prefs?.first()?.voice }.getOrNull()
                ?: defaultVoice
            if (manualStop) return@launch
            eventStream.setLiveForeground(true)
            if (sseJob == null || sseJob?.isActive != true) {
                sseJob = scope.launch { eventStream.run() }
            }
            connectInternal(session.connection.baseUrl, session.token, resolvedVoice)
        }
    }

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
        return client.sendJson("""{"type":"image_attachment","attachment_id":"$attachmentId"}""")
    }

    /**
     * Uploads a picked/captured image via `POST /v1/attachments` and immediately notifies
     * Gemini 4 Live via `{"type":"image_attachment","attachment_id":...}` so Jarvis sees it natively.
     */
    fun uploadAndSendPhoto(uri: Uri) {
        val api = messagesApi ?: return
        val source = attachmentSource ?: return
        scope.launch {
            _uiState.update {
                it.copy(
                    uploadingAttachment = true,
                    attachmentNotice = "Sharing photo…",
                    lastSharedPhotoUri = uri.toString(),
                )
            }
            val session = sessionRepository.currentSession()
            if (session == null) {
                _uiState.update { it.copy(uploadingAttachment = false, attachmentNotice = "Not signed in.") }
                return@launch
            }
            val uriStr = uri.toString()
            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
            val ext = mime.substringAfter('/', "jpg").substringBefore(';')
            val filename = "live_photo_${System.currentTimeMillis()}.$ext"
            val sizeBytes = runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
            }.getOrNull()?.takeIf { it > 0L }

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

            when (outcome) {
                is NetworkOutcome.Success -> {
                    val sent = sendImageAttachment(outcome.body.id)
                    _uiState.update {
                        it.copy(
                            uploadingAttachment = false,
                            attachmentNotice = if (sent) "Photo shared with Jarvis" else "Live session not ready",
                        )
                    }
                    delay(2_600L)
                    _uiState.update { it.copy(attachmentNotice = null) }
                }
                else -> {
                    _uiState.update {
                        it.copy(uploadingAttachment = false, attachmentNotice = "Couldn't upload photo")
                    }
                    delay(2_600L)
                    _uiState.update { it.copy(attachmentNotice = null) }
                }
            }
        }
    }

    fun endSession() {
        manualStop = true
        val engineToStop = audioEngine
        audioEngine = null
        prosodyAnalyzer.reset(resetBaseline = true)
        eventStream.setLiveForeground(false)
        sseJob?.cancel()
        sseJob = null
        endCall()
        _uiState.value = LiveUiState(state = LiveState.IDLE)
        // Offload WS close + AudioRecord/AudioTrack teardown to IO so the hang-up animation
        // runs at 120fps on the main thread with zero hitch.
        scope.launch(Dispatchers.IO) {
            client.close()
            engineToStop?.stop()
        }
    }

    private fun connectInternal(baseUrl: String, token: String, voice: String) {
        val engine = audioEngine ?: LiveAudioEngine(
            context = context,
            onMicChunk = { pcm -> client.sendMicPcm(pcm) },
            onMicLevel = { level ->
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
            onAudioOut = { pcm24k ->
                audioEngine?.writePlayback(pcm24k)
                prosodyAnalyzer.feedPcm16(pcm24k)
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
            onControl = ::handleControlEvent,
            onClosed = { code, _ ->
                if (manualStop) return@connect
                if (code == LiveSessionClient.CLOSE_AGENT_UNAVAILABLE) {
                    teardownInternal()
                    _uiState.update {
                        it.copy(state = LiveState.ERROR, errorMessage = "Jarvis is offline.")
                    }
                } else if (code == LiveSessionClient.CLOSE_REPLACED) {
                    teardownInternal()
                    _uiState.value = LiveUiState(state = LiveState.IDLE)
                } else {
                    maybeReconnect(baseUrl, token, voice)
                }
            },
            onFailure = {
                if (!manualStop) {
                    maybeReconnect(baseUrl, token, voice)
                }
            },
        )
    }

    private fun handleControlEvent(event: LiveControlEvent) {
        if (event !is LiveControlEvent.Unknown) idleWatchdog.touch()
        when (event) {
            is LiveControlEvent.Ready -> {
                reconnectAttempts = 0
                _uiState.update {
                    it.copy(
                        state = LiveState.LISTENING,
                        errorMessage = null,
                        readySeq = it.readySeq + 1,
                    )
                }
            }
            is LiveControlEvent.Transcript -> {
                _uiState.update { cur ->
                    if (event.role == "user") {
                        val freshTurn = turnCompleted || lastTranscriptRole == "assistant"
                        turnCompleted = false
                        lastTranscriptRole = "user"
                        val nextUser = if (freshTurn) {
                            event.text.trimStart()
                        } else {
                            appendTranscriptChunk(cur.userCaption, event.text)
                        }
                        cur.copy(
                            userCaption = nextUser.takeLast(600),
                            assistantCaption = if (freshTurn) "" else cur.assistantCaption,
                        )
                    } else {
                        val freshAssistant = lastTranscriptRole == "user"
                        turnCompleted = false
                        lastTranscriptRole = "assistant"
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
                audioEngine?.flushPlayback()
                prosodyAnalyzer.reset()
                turnCompleted = false
                _uiState.update {
                    it.copy(
                        state = LiveState.LISTENING,
                        interruptSeq = it.interruptSeq + 1,
                    )
                }
            }
            LiveControlEvent.TurnComplete -> {
                turnCompleted = true
                _uiState.update {
                    it.copy(
                        state = if (it.activeToolName != null) LiveState.THINKING else LiveState.LISTENING,
                    )
                }
            }
            is LiveControlEvent.ToolStatus -> {
                if (event.state == "running") {
                    _uiState.update { it.copy(state = LiveState.THINKING, activeToolName = event.name) }
                } else {
                    _uiState.update {
                        it.copy(
                            activeToolName = null,
                            state = if (it.state == LiveState.THINKING) LiveState.LISTENING else it.state,
                        )
                    }
                }
            }
            is LiveControlEvent.Unknown -> Unit
        }
    }

    private fun maybeReconnect(baseUrl: String, token: String, voice: String) {
        if (reconnectAttempts >= 1) {
            teardownInternal()
            _uiState.update {
                it.copy(state = LiveState.ERROR, errorMessage = "Connection lost.")
            }
            return
        }
        reconnectAttempts += 1
        _uiState.update { it.copy(state = LiveState.RECONNECTING) }
        scope.launch {
            delay(1_200L)
            if (!manualStop) {
                connectInternal(baseUrl, token, voice)
            }
        }
    }

    private fun teardownInternal() {
        client.close()
        audioEngine?.stop()
        audioEngine = null
        prosodyAnalyzer.reset(resetBaseline = true)
        eventStream.setLiveForeground(false)
        sseJob?.cancel()
        sseJob = null
        endCall()
        _uiState.update {
            it.copy(onHold = false, idleSecondsLeft = null, callStartedAtMillis = 0L, audioOptions = emptyList())
        }
    }

    /** Hangs up the Telecom call and drops the foreground service; safe to call twice. */
    private fun endCall() {
        idleWatchdog.stop()
        telecom.stop()
        LiveCallService.stop(context)
        initialRouteChosen = false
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
                prosodyAnalyzer.reset()
                idleWatchdog.pause()
            } else {
                idleWatchdog.resume()
            }
            _uiState.update { it.copy(onHold = held) }
        }

        override fun onRemoteDisconnect() {
            if (_uiState.value.isActive) endSession()
        }

        override fun onEndpointsChanged(current: CallEndpointCompat?, available: List<CallEndpointCompat>) {
            audioEngine?.setLocalEffects(current?.type != CallEndpointCompat.TYPE_BLUETOOTH)
            _uiState.update {
                it.copy(
                    audioRoute = current?.let(::routeOf) ?: it.audioRoute,
                    audioOptions = audioOptionsOf(current, available),
                )
            }
            if (!initialRouteChosen && available.isNotEmpty()) {
                initialRouteChosen = true
                // A conversation, not a phone call held to the ear: start on a headset if one is
                // connected, else the speaker — never Telecom's default earpiece.
                val preferred = available.firstOrNull { it.type == CallEndpointCompat.TYPE_BLUETOOTH }
                    ?: available.firstOrNull { it.type == CallEndpointCompat.TYPE_WIRED_HEADSET }
                    ?: available.firstOrNull { it.type == CallEndpointCompat.TYPE_SPEAKER }
                if (preferred != null && preferred.identifier != current?.identifier) {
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

    fun dismissSharedPhoto() {
        _uiState.update { it.copy(lastSharedPhotoUri = null, attachmentNotice = null) }
    }

    companion object {
        const val DEFAULT_VOICE = "Charon"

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
            val needsSpace = last in ".?!:," && !first.isWhitespace() && first.isLetterOrDigit()
            return if (needsSpace) "$existing $chunk" else existing + chunk
        }
    }
}
