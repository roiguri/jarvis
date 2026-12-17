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

/** Selected VoIP audio output route on Android 15+ (`setCommunicationDevice`). */
enum class LiveAudioRoute {
    SPEAKER,
    EARPIECE,
    BLUETOOTH,
}

/** One selectable audio output entry in the Live audio output menu. */
data class LiveAudioOption(
    val deviceId: Int?,
    val route: LiveAudioRoute,
    val label: String,
    val enabled: Boolean,
    val selected: Boolean,
)

/** Immutable UI snapshot exposed by [LiveSessionController]. */
data class LiveUiState(
    val state: LiveState = LiveState.IDLE,
    val muted: Boolean = false,
    val ringMuted: Boolean = false,
    val micLevel: Float = 0f,
    val audioRoute: LiveAudioRoute = LiveAudioRoute.SPEAKER,
    val bluetoothAvailable: Boolean = false,
    val audioOptions: List<LiveAudioOption> = emptyList(),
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
