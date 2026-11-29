package com.jarvis.app.data.signals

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
internal data class NextAlarmPayloadBody(
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    @SerialName("next_alarm_at")
    val nextAlarmAt: String? = null,
    val timezone: String,
)

@Serializable
internal data class PutSignalRequestBody(
    val payload: NextAlarmPayloadBody,
    @SerialName("observed_at") val observedAt: String,
)

/**
 * Publishes or clears this device's `next_alarm` ambient signal on the hub
 * (`PUT` / `DELETE /v1/signals/next_alarm`). The device identity comes solely
 * from the bearer token.
 */
interface SignalsApi {
    suspend fun putNextAlarm(
        baseUrl: String,
        token: String,
        nextAlarmAtIso: String?,
        timezone: String,
        observedAtIso: String,
    ): NetworkOutcome<Unit>

    suspend fun deleteNextAlarm(
        baseUrl: String,
        token: String,
    ): NetworkOutcome<Unit>
}

class SignalsApiImpl(private val http: JsonHttp) : SignalsApi {

    override suspend fun putNextAlarm(
        baseUrl: String,
        token: String,
        nextAlarmAtIso: String?,
        timezone: String,
        observedAtIso: String,
    ): NetworkOutcome<Unit> {
        val body = protocolJson.encodeToString(
            PutSignalRequestBody.serializer(),
            PutSignalRequestBody(
                payload = NextAlarmPayloadBody(
                    nextAlarmAt = nextAlarmAtIso,
                    timezone = timezone,
                ),
                observedAt = observedAtIso,
            ),
        )
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/signals/next_alarm")
            .header("Authorization", "Bearer $token")
            .put(body.toRequestBody("application/json".toMediaType()))
            .build()

        return http.execute(request)
    }

    override suspend fun deleteNextAlarm(
        baseUrl: String,
        token: String,
    ): NetworkOutcome<Unit> {
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/signals/next_alarm")
            .header("Authorization", "Bearer $token")
            .delete()
            .build()

        return http.execute(request)
    }
}
