package com.jarvis.app.data.actions

import com.jarvis.app.data.model.protocolJson
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
private data class ActionRequestBody(
    @SerialName("message_id") val messageId: Int,
    @SerialName("action_id") val actionId: String,
)

/**
 * A tap on a live block's declared affordance — `POST /v1/actions` (architecture §5).
 * [messageId] is the block's own address: at most one interactive block per message makes it
 * unambiguous, so no block id ever needs to travel. [actionId] is the reserved `"confirm"`/
 * `"cancel"` for a confirmation.
 *
 * Online-only, and deliberately the asymmetry's other half from a queued message
 * (architecture §4): [JsonHttp]'s own pre-flight refuses with [NetworkOutcome.Offline] before
 * ever touching the network, rather than queuing the tap for later. The hub answers `202` with no
 * body either way — the outcome is never in this response, it always arrives later over SSE once
 * the agent resolves the block.
 */
interface ActionsApi {
    suspend fun post(baseUrl: String, token: String, messageId: Int, actionId: String): NetworkOutcome<Unit>
}

class ActionsApiImpl(private val http: JsonHttp) : ActionsApi {

    override suspend fun post(
        baseUrl: String,
        token: String,
        messageId: Int,
        actionId: String,
    ): NetworkOutcome<Unit> {
        val body = protocolJson.encodeToString(
            ActionRequestBody.serializer(),
            ActionRequestBody(messageId = messageId, actionId = actionId),
        )
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/actions")
            .header("Authorization", "Bearer $token")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        return http.execute(request)
    }
}
