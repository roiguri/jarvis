package com.jarvis.app.data.actions

import com.jarvis.app.data.model.protocolJson
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * [values] is a [JsonObject] rather than a `Map<String, …>` of some typed value, and that is a
 * wire-fidelity decision rather than laziness on the modelling.
 *
 * The hub requires **every** declared `field_id` to be present, with an explicit `null` for a box
 * left empty — absence is refused, because the agent has to be able to tell *seen and left blank*
 * from *dropped in transit*. `protocolJson` sets `explicitNulls = false`, which would drop exactly
 * those nulls out of a map of nullable values and turn a legal submission into a `422`. A
 * [JsonObject] is written literally, key for key, so the nulls survive.
 *
 * It also keeps the numbers honest in the other direction: the hub promises the agent that a whole
 * number arrives whole (`8`, not `8.0`), which only holds if the client sends the literal it built
 * rather than a `Double` that re-encodes with a decimal point.
 */
@Serializable
private data class ActionRequestBody(
    @SerialName("message_id") val messageId: Int,
    @SerialName("action_id") val actionId: String,
    val values: JsonObject? = null,
)

/**
 * A tap on a live block's declared affordance — `POST /v1/actions` (architecture §5).
 * [messageId] is the block's own address: at most one interactive block per message makes it
 * unambiguous, so no block id ever needs to travel. [actionId] is the reserved `"confirm"`/
 * `"cancel"` for a confirmation, or the reserved `"submit"` for a form.
 *
 * **[values] rides only on a kind that declares fields, and the hub refuses it on any other.**
 * A confirmation passes `null` — not an empty object, which would claim it collects nothing rather
 * than that the question does not arise. See [ActionRequestBody] for why it is a `JsonObject`.
 *
 * Online-only, and deliberately the asymmetry's other half from a queued message
 * (architecture §4): [JsonHttp]'s own pre-flight refuses with [NetworkOutcome.Offline] before
 * ever touching the network, rather than queuing the tap for later. The hub answers `202` with no
 * body either way — the outcome is never in this response, it always arrives later over SSE once
 * the agent resolves the block.
 */
interface ActionsApi {
    suspend fun post(
        baseUrl: String,
        token: String,
        messageId: Int,
        actionId: String,
        values: JsonObject? = null,
    ): NetworkOutcome<Unit>
}

class ActionsApiImpl(private val http: JsonHttp) : ActionsApi {

    override suspend fun post(
        baseUrl: String,
        token: String,
        messageId: Int,
        actionId: String,
        values: JsonObject?,
    ): NetworkOutcome<Unit> {
        val body = protocolJson.encodeToString(
            ActionRequestBody.serializer(),
            ActionRequestBody(messageId = messageId, actionId = actionId, values = values),
        )
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/actions")
            .header("Authorization", "Bearer $token")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        return http.execute(request)
    }
}
