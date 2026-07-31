package com.jarvis.app.data.network

import com.jarvis.app.data.model.protocolJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** The single OkHttp client for the app. */
object HttpClientFactory {
    fun create(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()
}

/**
 * Runs a request off the main thread and folds the result — and every way it can
 * fail — into a [NetworkOutcome]. The transport-exception → outcome mapping lives
 * here so the API layer above never touches OkHttp exception types.
 */
class JsonHttp(
    private val client: OkHttpClient,
    private val connectivity: Connectivity,
    private val json: Json = protocolJson,
) {
    suspend fun <T> send(
        request: Request,
        deserializer: DeserializationStrategy<T>,
    ): NetworkOutcome<T> = call(request) { bodyText ->
        try {
            NetworkOutcome.Success(json.decodeFromString(deserializer, bodyText))
        } catch (_: SerializationException) {
            NetworkOutcome.UnexpectedBody
        } catch (_: IllegalArgumentException) {
            NetworkOutcome.UnexpectedBody
        }
    }

    /** For endpoints with no response body (sign-out, the actions POST): any 2xx is success. */
    suspend fun execute(request: Request): NetworkOutcome<Unit> =
        call(request) { NetworkOutcome.Success(Unit) }

    private suspend fun <T> call(
        request: Request,
        onSuccess: (bodyText: String) -> NetworkOutcome<T>,
    ): NetworkOutcome<T> {
        if (!connectivity.isOnline()) return NetworkOutcome.Offline
        return withContext(Dispatchers.IO) {
            try {
                client.newCall(request).execute().use { response ->
                    // OkHttp 5: Response.body is non-null (it was nullable in 4.x).
                    val bodyText = response.body.string()
                    if (response.isSuccessful) {
                        onSuccess(bodyText)
                    } else {
                        val apiError = runCatching {
                            json.decodeFromString(ApiErrorEnvelope.serializer(), bodyText).error
                        }.getOrNull()
                        NetworkOutcome.HttpFailure(response.code, apiError)
                    }
                }
            } catch (_: SocketTimeoutException) {
                NetworkOutcome.Timeout
            } catch (_: InterruptedIOException) {
                // OkHttp's callTimeout surfaces as InterruptedIOException("timeout").
                NetworkOutcome.Timeout
            } catch (_: UnknownHostException) {
                NetworkOutcome.Unreachable
            } catch (_: ConnectException) {
                NetworkOutcome.Unreachable
            } catch (_: java.io.IOException) {
                NetworkOutcome.Unreachable
            }
        }
    }
}
