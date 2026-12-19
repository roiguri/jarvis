package com.jarvis.app.data.live

/** High-level lifecycle of the active Live voice session. */
enum class LiveState {
    IDLE,
    CONNECTING,
    LISTENING,
    THINKING,
    SPEAKING,
    RECONNECTING,
    ERROR,
}

/** Kind of audio output the Live call is using, as Telecom reports it. A wired headset shows
 * as [EARPIECE]: Telecom swaps it in for the earpiece, and both are "at your ear". */
enum class LiveAudioRoute {
    SPEAKER,
    EARPIECE,
    BLUETOOTH,
}

/** One selectable audio output entry in the Live audio output menu. [endpointId] is the
 * Telecom endpoint's identifier; `null` only for the "Bluetooth · Not connected" placeholder. */
data class LiveAudioOption(
    val endpointId: String?,
    val route: LiveAudioRoute,
    val label: String,
    val enabled: Boolean,
    val selected: Boolean,
)

/** Immutable UI snapshot exposed by [LiveSessionController]. */
data class LiveUiState(
    val state: LiveState = LiveState.IDLE,
    val muted: Boolean = false,
    /** Telecom put Live on hold for a phone call: mic and Jarvis's voice are off. */
    val onHold: Boolean = false,
    val micLevel: Float = 0f,
    val audioRoute: LiveAudioRoute = LiveAudioRoute.SPEAKER,
    val audioOptions: List<LiveAudioOption> = emptyList(),
    /** Seconds until the idle watchdog hangs up; `null` when no warning is showing. */
    val idleSecondsLeft: Int? = null,
    /** Wall-clock start of the Telecom call, for the notification's timer; 0 before it starts. */
    val callStartedAtMillis: Long = 0L,
    val userCaption: String = "",
    val assistantCaption: String = "",
    val activeToolName: String? = null,
    val errorMessage: String? = null,
    val readySeq: Int = 0,
    val interruptSeq: Int = 0,
    val uploadingAttachment: Boolean = false,
    val attachmentNotice: String? = null,
    val lastSharedPhotoUri: String? = null,
) {
    val isActive: Boolean
        get() = state != LiveState.IDLE && state != LiveState.ERROR
}
