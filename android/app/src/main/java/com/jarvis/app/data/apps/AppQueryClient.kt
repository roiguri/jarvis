package com.jarvis.app.data.apps

import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.serialization.DeserializationStrategy
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

/**
 * Asks an app a question, through the hub, and waits for the agent's answer.
 *
 * Unlike every other call the app makes, this one is a relay: the hub parks the request,
 * hands it to the agent over the long-poll the agent already holds open, and answers with
 * whatever comes back. So the wait is the agent's round trip, not the hub's own work, and
 * it is bounded by the hub rather than by us.
 */
interface AppQueryClient {
    suspend fun <T> get(
        baseUrl: String,
        token: String,
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): NetworkOutcome<T>
}

class AppQueryClientImpl(private val http: JsonHttp) : AppQueryClient {

    override suspend fun <T> get(
        baseUrl: String,
        token: String,
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): NetworkOutcome<T> {
        val url = (baseUrl.trimEnd('/') + "/v1/apps/$ns/q/$entryId").toHttpUrl()
            .newBuilder()
            .apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        return http.send(request, deserializer, slowCallTimeoutMs = QUERY_CALL_TIMEOUT_MS)
    }

    private companion object {
        /**
         * Longer than the app's default, because the hub holds a parked query for twenty
         * seconds before giving up on the agent. Time out sooner than the hub does and two
         * things break: a slow-but-successful answer is thrown away, and the hub's own
         * "the agent did not answer" is never seen — the failure arrives as a dead socket
         * instead of as the explanation the hub took the trouble to produce.
         *
         * Measured, not guessed: at the default ten-second read timeout every query died
         * before the agent could possibly reply, while the hub had already parked it and
         * queued the work — so the agent answered into a connection nobody was holding.
         */
        const val QUERY_CALL_TIMEOUT_MS = 30_000L
    }
}
