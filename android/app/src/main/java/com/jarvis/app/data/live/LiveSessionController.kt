package com.jarvis.app.data.live

import android.content.Context
import android.net.Uri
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
 * - Slice 5's Return-to-Live bar and Post-MVP PiP/ForegroundService drop right in.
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

    fun cycleAudioRoute() {
        val next = audioEngine?.cycleRoute() ?: return
        _uiState.update { it.copy(audioRoute = next) }
    }

    fun selectAudioOption(option: LiveAudioOption) {
        audioEngine?.selectOption(option)
    }

    fun refreshAudioOptions() {
        audioEngine?.refreshOptions()
    }

    fun refreshAudioRoute() {
        audioEngine?.refreshRoute()
    }

    fun sendImageAttachment(attachmentId: String): Boolean {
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
            onRingMuteChanged = { ringMuted ->
                _uiState.update { it.copy(ringMuted = ringMuted) }
            },
            onExternalCallAnswered = {
                scope.launch { endSession() }
            },
            onRouteChanged = { route, btAvail, options ->
                _uiState.update {
                    it.copy(
                        audioRoute = route,
                        bluetoothAvailable = btAvail,
                        audioOptions = options,
                    )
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

        client.connect(
            baseUrl = baseUrl,
            token = token,
            voice = voice,
            onAudioOut = { pcm24k ->
                audioEngine?.writePlayback(pcm24k)
                prosodyAnalyzer.feedPcm16(pcm24k)
                onAudioOutListener?.invoke(pcm24k)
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
    }

    fun dismissSharedPhoto() {
        _uiState.update { it.copy(lastSharedPhotoUri = null, attachmentNotice = null) }
    }

    companion object {
        const val DEFAULT_VOICE = "Charon"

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
