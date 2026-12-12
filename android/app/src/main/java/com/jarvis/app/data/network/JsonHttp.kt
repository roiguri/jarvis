package com.jarvis.app.data.network

import com.jarvis.app.data.model.protocolJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.FileNotFoundException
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

/** A decoded response body alongside its raw JSON text so callers can cache without re-serializing. */
data class DecodedBody<T>(val value: T, val rawJson: String)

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
    /**
     * [slowCallTimeoutMs] relaxes this one request's timeouts, for a route that is
     * deliberately silent while it works.
     *
     * It exists for the relayed app query: the hub parks it, asks the agent over the
     * long-poll, and answers only when the agent does — so **no bytes flow for as long as
     * that takes**, and the socket looks idle the whole time. Both the read timeout and
     * the call timeout have to clear the hub's own limit, because the read timeout is the
     * one that measures silence and it fires first. Raising only the call timeout leaves
     * the request dying on the shorter of the two, which is exactly as broken as changing
     * nothing.
     */
    suspend fun <T> send(
        request: Request,
        deserializer: DeserializationStrategy<T>,
        slowCallTimeoutMs: Long? = null,
    ): NetworkOutcome<T> = call(request, slowCallTimeoutMs) { bodyText ->
        decodeOutcome(bodyText, deserializer) { NetworkOutcome.Success(it) }
    }

    /** Same transport and error mapping as [send], retaining the raw JSON text on success. */
    suspend fun <T> sendWithRaw(
        request: Request,
        deserializer: DeserializationStrategy<T>,
        slowCallTimeoutMs: Long? = null,
    ): NetworkOutcome<DecodedBody<T>> = call(request, slowCallTimeoutMs) { bodyText ->
        decodeOutcome(bodyText, deserializer) { NetworkOutcome.Success(DecodedBody(it, bodyText)) }
    }

    private inline fun <T, R> decodeOutcome(
        bodyText: String,
        deserializer: DeserializationStrategy<T>,
        wrap: (T) -> NetworkOutcome<R>,
    ): NetworkOutcome<R> = try {
        wrap(json.decodeFromString(deserializer, bodyText))
    } catch (_: SerializationException) {
        NetworkOutcome.UnexpectedBody
    } catch (_: IllegalArgumentException) {
        NetworkOutcome.UnexpectedBody
    }

    /** For endpoints with no response body (sign-out, the actions POST): any 2xx is success. */
    suspend fun execute(request: Request): NetworkOutcome<Unit> =
        call(request, null) { NetworkOutcome.Success(Unit) }

    private suspend fun <T> call(
        request: Request,
        slowCallTimeoutMs: Long?,
        onSuccess: (bodyText: String) -> NetworkOutcome<T>,
    ): NetworkOutcome<T> {
        if (!connectivity.isOnline()) return NetworkOutcome.Offline
        // newBuilder shares the connection pool and dispatcher, so a per-call timeout
        // costs a wrapper object rather than a second client. Read AND call, never one:
        // the read timeout is what measures a quiet socket, so it is the one a parked
        // request trips first.
        val caller = slowCallTimeoutMs
            ?.let {
                client.newBuilder()
                    .readTimeout(it, TimeUnit.MILLISECONDS)
                    .callTimeout(it, TimeUnit.MILLISECONDS)
                    .build()
            }
            ?: client
        return withContext(Dispatchers.IO) {
            try {
                caller.newCall(request).execute().use { response ->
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
            } catch (e: FileNotFoundException) {
                // Missing local upload source is terminal, never a transient network error.
                throw e
            } catch (_: java.io.IOException) {
                NetworkOutcome.Unreachable
            }
        }
    }
}
