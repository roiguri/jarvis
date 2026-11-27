package com.jarvis.app.data.push

import com.jarvis.app.data.model.protocolJson
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
private data class PushRegisterRequestBody(
    // `protocolJson` leaves `encodeDefaults` off, which would otherwise drop a value that
    // never varies from its own default — exactly this field, always (see Block.kt's `kind`
    // for the same fix). Omitting it would violate the contract's required `platform` key.
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val platform: String = "android",
    @SerialName("token_or_topic") val tokenOrTopic: String,
)

/**
 * Puts this device's current FCM token on the hub — `POST /v1/push/register`
 * (`docs/CONTRACT.md`, `PushRegisterRequest`). The device itself is never named on the
 * wire: it comes from the bearer token, so a device may only register itself.
 *
 * Same shape as [com.jarvis.app.data.actions.ActionsApi]'s POST: a bare 2xx with no
 * response body is the only success case [JsonHttp.execute] models.
 */
interface PushApi {
    suspend fun register(baseUrl: String, token: String, fcmToken: String): NetworkOutcome<Unit>
}

class PushApiImpl(private val http: JsonHttp) : PushApi {

    override suspend fun register(
        baseUrl: String,
        token: String,
        fcmToken: String,
    ): NetworkOutcome<Unit> {
        val body = protocolJson.encodeToString(
            PushRegisterRequestBody.serializer(),
            PushRegisterRequestBody(tokenOrTopic = fcmToken),
        )
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/push/register")
            .header("Authorization", "Bearer $token")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        return http.execute(request)
    }
}
