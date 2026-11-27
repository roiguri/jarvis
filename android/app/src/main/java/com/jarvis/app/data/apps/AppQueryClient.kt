package com.jarvis.app.data.apps

import com.jarvis.app.data.model.protocolJson
import com.jarvis.app.data.network.DecodedBody
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** A cached query result together with the epoch timestamp when it was fetched. */
data class CachedQuery<T>(
    val value: T,
    val fetchedAtMs: Long,
)

/**
 * Asks an app a question, through the hub, and waits for the agent's answer.
 *
 * Unlike every other call the app makes, this one is a relay: the hub parks the request,
 * hands it to the agent over the long-poll the agent already holds open, and answers with
 * whatever comes back. So the wait is the agent's round trip, not the hub's own work, and
 * it is bounded by the hub rather than by us.
 */
interface AppQueryClient {
    /**
     * Synchronous in-memory cache lookup for frame-0 ViewModel seeding without touching disk.
     */
    fun <T> peekMemory(
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): CachedQuery<T>? = null

    /**
     * Reads memory then disk cache, evicting and returning `null` if the cached JSON no longer
     * decodes cleanly against [deserializer].
     */
    suspend fun <T> peek(
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): CachedQuery<T>? = null

    /** Removes any cached response for this query from memory and disk. */
    suspend fun evict(
        ns: String,
        entryId: String,
        params: Map<String, String>,
    ) {}

    suspend fun <T> get(
        baseUrl: String,
        token: String,
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): NetworkOutcome<T>

    /**
     * Asks an app to change something. **The parameters ride the query string exactly as a
     * read's do, and the body is empty**: the hub collects an entry's params from the query
     * string whatever its verb, so a body would be silently ignored. A structured value, such
     * as a set of changes, is one serialised string param.
     */
    suspend fun <T> post(
        baseUrl: String,
        token: String,
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): NetworkOutcome<T>
}

class AppQueryClientImpl(
    private val http: JsonHttp,
    private val cache: AppQueryCache? = null,
    private val json: Json = protocolJson,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : AppQueryClient {

    private data class InFlightKey(
        val baseUrl: String,
        val token: String,
        val cacheKey: String,
    )

    private class InFlightFetch(
        val deserializer: DeserializationStrategy<*>,
        val deferred: CompletableDeferred<NetworkOutcome<DecodedBody<*>>>,
    )

    // Plain monitor, not a coroutine Mutex: map lookups are non-suspending and cancellation cleanup
    // must run synchronously even while the owning coroutine is cancelling.
    private val inFlightLock = Any()
    private val inFlight = mutableMapOf<InFlightKey, InFlightFetch>()

    override fun <T> peekMemory(
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): CachedQuery<T>? {
        val activeCache = cache ?: return null
        val key = appQueryCacheKey(ns, entryId, params)
        val entry = activeCache.getMemory(key) ?: return null
        val decoded = decodeOrNull(entry.bodyJson, deserializer)
        if (decoded == null) {
            activeCache.evictMemory(key)
            return null
        }
        return CachedQuery(decoded, entry.fetchedAtMs)
    }

    override suspend fun <T> peek(
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): CachedQuery<T>? {
        val activeCache = cache ?: return null
        val key = appQueryCacheKey(ns, entryId, params)
        val entry = activeCache.get(key) ?: return null
        val decoded = decodeOrNull(entry.bodyJson, deserializer)
        if (decoded == null) {
            activeCache.evict(key)
            return null
        }
        return CachedQuery(decoded, entry.fetchedAtMs)
    }

    override suspend fun evict(
        ns: String,
        entryId: String,
        params: Map<String, String>,
    ) {
        cache?.evict(appQueryCacheKey(ns, entryId, params))
    }

    override suspend fun <T> get(
        baseUrl: String,
        token: String,
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): NetworkOutcome<T> {
        val normalizedBaseUrl = baseUrl.trimEnd('/')
        val cacheKey = appQueryCacheKey(ns, entryId, params)
        val inFlightKey = InFlightKey(normalizedBaseUrl, token, cacheKey)
        // Build before publishing to inFlight so a malformed baseUrl fails cleanly without
        // leaving an incomplete Deferred wedged in the in-flight table.
        val request = request(normalizedBaseUrl, token, ns, entryId, params).get().build()

        while (true) {
            val mine = InFlightFetch(
                deserializer = deserializer,
                deferred = CompletableDeferred(),
            )
            val shared = synchronized(inFlightLock) {
                inFlight[inFlightKey] ?: run {
                    inFlight[inFlightKey] = mine
                    null
                }
            }

            if (shared != null) {
                val sharedOutcome = try {
                    shared.deferred.await()
                } catch (e: CancellationException) {
                    // Propagate if this waiter was cancelled; loop to start/join a fresh fetch if
                    // only the owner coroutine was cancelled.
                    if (!currentCoroutineContext().isActive) throw e
                    continue
                }
                return decodeCoalesced(sharedOutcome, shared.deserializer, deserializer)
            }

            val outcome = try {
                http.sendWithRaw(request, deserializer, slowCallTimeoutMs = QUERY_CALL_TIMEOUT_MS).also { result ->
                    if (result is NetworkOutcome.Success) {
                        cache?.put(cacheKey, result.body.rawJson, nowMs())
                    }
                }
            } catch (e: CancellationException) {
                synchronized(inFlightLock) {
                    if (inFlight[inFlightKey] === mine) inFlight.remove(inFlightKey)
                }
                mine.deferred.completeExceptionally(e)
                throw e
            } catch (t: Throwable) {
                synchronized(inFlightLock) {
                    if (inFlight[inFlightKey] === mine) inFlight.remove(inFlightKey)
                }
                mine.deferred.completeExceptionally(t)
                throw t
            }

            synchronized(inFlightLock) {
                if (inFlight[inFlightKey] === mine) inFlight.remove(inFlightKey)
            }
            @Suppress("UNCHECKED_CAST")
            mine.deferred.complete(outcome as NetworkOutcome<DecodedBody<*>>)

            return when (outcome) {
                is NetworkOutcome.Success -> NetworkOutcome.Success(outcome.body.value)
                is NetworkOutcome.HttpFailure -> outcome
                NetworkOutcome.Offline -> NetworkOutcome.Offline
                NetworkOutcome.Timeout -> NetworkOutcome.Timeout
                NetworkOutcome.Unreachable -> NetworkOutcome.Unreachable
                NetworkOutcome.UnexpectedBody -> NetworkOutcome.UnexpectedBody
            }
        }
    }

    override suspend fun <T> post(
        baseUrl: String,
        token: String,
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): NetworkOutcome<T> {
        // OkHttp refuses a POST with no body at all, so the body is present and empty.
        val request = request(baseUrl, token, ns, entryId, params)
            .post(ByteArray(0).toRequestBody(null))
            .build()
        return http.send(request, deserializer, slowCallTimeoutMs = QUERY_CALL_TIMEOUT_MS)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> decodeCoalesced(
        outcome: NetworkOutcome<DecodedBody<*>>,
        ownerDeserializer: DeserializationStrategy<*>,
        callerDeserializer: DeserializationStrategy<T>,
    ): NetworkOutcome<T> = when (outcome) {
        is NetworkOutcome.Success -> {
            if (ownerDeserializer == callerDeserializer) {
                NetworkOutcome.Success(outcome.body.value as T)
            } else {
                decodeOrNull(outcome.body.rawJson, callerDeserializer)
                    ?.let { NetworkOutcome.Success(it) }
                    ?: NetworkOutcome.UnexpectedBody
            }
        }
        is NetworkOutcome.HttpFailure -> outcome
        NetworkOutcome.Offline -> NetworkOutcome.Offline
        NetworkOutcome.Timeout -> NetworkOutcome.Timeout
        NetworkOutcome.Unreachable -> NetworkOutcome.Unreachable
        NetworkOutcome.UnexpectedBody -> NetworkOutcome.UnexpectedBody
    }

    private fun <T> decodeOrNull(
        rawJson: String,
        deserializer: DeserializationStrategy<T>,
    ): T? = try {
        json.decodeFromString(deserializer, rawJson)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun request(
        baseUrl: String,
        token: String,
        ns: String,
        entryId: String,
        params: Map<String, String>,
    ): Request.Builder {
        val url = (baseUrl.trimEnd('/') + "/v1/apps/$ns/q/$entryId").toHttpUrl()
            .newBuilder()
            .apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        return Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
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
