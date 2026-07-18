package com.jarvis.app.data.chat

import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.protocolJson
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
private data class SendMessageBody(
    @SerialName("client_msg_id") val clientMsgId: String,
    @SerialName("client_ts") val clientTs: String,
    val text: String,
)

/** How the client *speaks* — one plain POST, as opposed to [HistoryApi], which catches up. */
interface MessagesApi {
    /**
     * Send a user message. **Idempotent on [clientMsgId]:** a replay returns the row the
     * hub already produced rather than a second one (architecture §5), which is what makes
     * an outbox retry safe — re-sending the same id finishes the send, never repeats it.
     */
    suspend fun send(
        baseUrl: String,
        token: String,
        clientMsgId: String,
        clientTs: String,
        text: String,
    ): NetworkOutcome<Message>
}

class MessagesApiImpl(private val http: JsonHttp) : MessagesApi {

    override suspend fun send(
        baseUrl: String,
        token: String,
        clientMsgId: String,
        clientTs: String,
        text: String,
    ): NetworkOutcome<Message> {
        val body = protocolJson.encodeToString(
            SendMessageBody.serializer(),
            SendMessageBody(clientMsgId = clientMsgId, clientTs = clientTs, text = text),
        )
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/messages")
            .header("Authorization", "Bearer $token")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        return when (val outcome = http.send(request, MessageDto.serializer())) {
            is NetworkOutcome.Success -> NetworkOutcome.Success(outcome.body.toMessage())
            is NetworkOutcome.HttpFailure -> outcome
            NetworkOutcome.Offline -> NetworkOutcome.Offline
            NetworkOutcome.Timeout -> NetworkOutcome.Timeout
            NetworkOutcome.Unreachable -> NetworkOutcome.Unreachable
            NetworkOutcome.UnexpectedBody -> NetworkOutcome.UnexpectedBody
        }
    }
}
