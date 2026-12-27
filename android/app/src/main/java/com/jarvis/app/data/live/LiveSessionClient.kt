package com.jarvis.app.data.live

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Control event parsed from Hub/Agent JSON frames over `WSS /v1/live`.
 */
sealed interface LiveControlEvent {
    data class Ready(val voice: String, val model: String) : LiveControlEvent
    data class Transcript(val role: String, val text: String) : LiveControlEvent
    data object Interrupted : LiveControlEvent
    data object TurnComplete : LiveControlEvent
    data class ToolStatus(val state: String, val name: String) : LiveControlEvent
    data class Mood(val mood: LiveMood) : LiveControlEvent
    data class Unknown(val type: String) : LiveControlEvent
}

/**
 * Pure OkHttp WebSocket client for `WSS /v1/live`.
 *
 * Derives from the shared [OkHttpClient] with `readTimeout(0)` and `callTimeout(0)`
 * so the 15s HTTP call timeout never kills a Live voice call, plus 20s pings.
 */
class LiveSessionClient(
    baseClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    private val wsClient: OkHttpClient = baseClient.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var socket: WebSocket? = null

    fun connect(
        baseUrl: String,
        token: String,
        voice: String,
        callId: String?,
        mode: String? = null,
        onAudioOut: (ByteArray) -> Unit,
        onControl: (LiveControlEvent) -> Unit,
        onClosed: (code: Int, reason: String) -> Unit,
        onFailure: (Throwable, statusCode: Int?) -> Unit,
    ) {
        close()
        val wsUrl = buildLiveWsUrl(baseUrl, voice, callId, mode)
        val request = Request.Builder()
            .url(wsUrl)
            .header("Authorization", "Bearer $token")
            .build()

        // Only the current socket reports back: a socket already closed or replaced (a hang-up
        // and redial, a reconnect, Hub's 4409 to the old one) must not end the call it left.
        socket = wsClient.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (socket !== webSocket) return
                    if (bytes.size > 1 && bytes[0] == FRAME_VOICE_PCM_24K) {
                        val payload = bytes.toByteArray()
                        onAudioOut(payload.copyOfRange(1, payload.size))
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (socket !== webSocket) return
                    parseControlEvent(text, json)?.let(onControl)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (socket !== webSocket) return
                    socket = null
                    onClosed(code, reason)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (socket !== webSocket) return
                    socket = null
                    onFailure(t, response?.code)
                }
            },
        )
    }

    /** Send a 16 kHz mic PCM chunk prefixed with `0x01`, dropping stale frames
     * if the OkHttp send queue backs up past [MAX_SEND_QUEUE_BYTES]. */
    fun sendMicPcm(pcm16k: ByteArray): Boolean {
        val ws = socket ?: return false
        if (ws.queueSize() > MAX_SEND_QUEUE_BYTES) return false
        val framed = ByteArray(pcm16k.size + 1)
        framed[0] = FRAME_MIC_PCM_16K
        System.arraycopy(pcm16k, 0, framed, 1, pcm16k.size)
        return ws.send(framed.toByteString())
    }

    fun sendJson(text: String): Boolean = socket?.send(text) ?: false

    /** Detaches and returns the current socket without blocking so callers can close ONLY
     * this specific socket on IO without racing a rapid redial. */
    fun detach(): WebSocket? {
        val ws = socket
        socket = null
        return ws
    }

    fun close(code: Int = 1000, reason: String = "client_closed") {
        detach()?.close(code, reason)
    }

    companion object {
        const val FRAME_MIC_PCM_16K: Byte = 0x01
        const val FRAME_VOICE_PCM_24K: Byte = 0x02
        const val MAX_SEND_QUEUE_BYTES: Long = 32_768L

        const val CLOSE_AGENT_UNAVAILABLE = 4408
        const val CLOSE_REPLACED = 4409

        /** [callId] is this phone's id for the whole call, sent again on every reconnect so the
         * agent resumes the same Gemini session instead of starting a new conversation. */
        fun buildLiveWsUrl(
            baseUrl: String,
            voice: String,
            callId: String? = null,
            mode: String? = null,
        ): String {
            val trimmed = baseUrl.trimEnd('/')
            val wsBase = when {
                trimmed.startsWith("https://") -> "wss://" + trimmed.removePrefix("https://")
                trimmed.startsWith("http://") -> "ws://" + trimmed.removePrefix("http://")
                else -> trimmed
            }
            val encodedVoice = URLEncoder.encode(voice, StandardCharsets.UTF_8.name())
            val callParam = callId?.let { "&call_id=" + URLEncoder.encode(it, StandardCharsets.UTF_8.name()) }.orEmpty()
            val modeParam = mode?.takeIf { it.isNotBlank() }
                ?.let { "&mode=" + URLEncoder.encode(it, StandardCharsets.UTF_8.name()) }
                .orEmpty()
            return "$wsBase/v1/live?voice=$encodedVoice$callParam$modeParam"
        }

        fun parseControlEvent(raw: String, json: Json = Json { ignoreUnknownKeys = true }): LiveControlEvent? {
            val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                ?: return null
            val type = obj["type"]?.jsonPrimitive?.contentOrNull ?: return null
            return when (type) {
                "ready" -> LiveControlEvent.Ready(
                    voice = obj["voice"]?.jsonPrimitive?.contentOrNull ?: "",
                    model = obj["model"]?.jsonPrimitive?.contentOrNull ?: "",
                )
                "transcript" -> LiveControlEvent.Transcript(
                    role = obj["role"]?.jsonPrimitive?.contentOrNull ?: "",
                    text = obj["text"]?.jsonPrimitive?.contentOrNull ?: "",
                )
                "interrupted" -> LiveControlEvent.Interrupted
                "turn_complete" -> LiveControlEvent.TurnComplete
                "tool_status" -> LiveControlEvent.ToolStatus(
                    state = obj["state"]?.jsonPrimitive?.contentOrNull ?: "",
                    name = obj["name"]?.jsonPrimitive?.contentOrNull ?: "",
                )
                "mood" -> LiveControlEvent.Mood(LiveMood.fromWire(obj["mood"]?.jsonPrimitive?.contentOrNull))
                else -> LiveControlEvent.Unknown(type)
            }
        }
    }
}
