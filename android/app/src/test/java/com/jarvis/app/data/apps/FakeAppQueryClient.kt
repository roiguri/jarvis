package com.jarvis.app.data.apps

import com.jarvis.app.data.model.protocolJson
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Raw JSON-encoded equivalents of [NetworkOutcome] and [CachedQuery] for tests.
 *
 * Storing serialized JSON and decoding through each call's [DeserializationStrategy] eliminates
 * `@Suppress("UNCHECKED_CAST")` boilerplate across ViewModel tests while exercising real DTO
 * deserialization on every call.
 */
typealias RawQueryOutcome = NetworkOutcome<String>
typealias RawCachedQuery = CachedQuery<String>

inline fun <reified T> querySuccess(
    value: T,
    json: Json = protocolJson,
): RawQueryOutcome = NetworkOutcome.Success(json.encodeToString(value))

inline fun <reified T> queryCached(
    value: T,
    fetchedAtMs: Long,
    json: Json = protocolJson,
): RawCachedQuery = CachedQuery(json.encodeToString(value), fetchedAtMs)

fun <T> RawQueryOutcome.decodeWith(
    deserializer: DeserializationStrategy<T>,
    json: Json = protocolJson,
): NetworkOutcome<T> = when (this) {
    is NetworkOutcome.Success -> NetworkOutcome.Success(json.decodeFromString(deserializer, body))
    is NetworkOutcome.HttpFailure -> this
    NetworkOutcome.Offline -> NetworkOutcome.Offline
    NetworkOutcome.Timeout -> NetworkOutcome.Timeout
    NetworkOutcome.Unreachable -> NetworkOutcome.Unreachable
    NetworkOutcome.UnexpectedBody -> NetworkOutcome.UnexpectedBody
}

fun <T> RawCachedQuery.decodeWith(
    deserializer: DeserializationStrategy<T>,
    json: Json = protocolJson,
): CachedQuery<T> = CachedQuery(
    value = json.decodeFromString(deserializer, value),
    fetchedAtMs = fetchedAtMs,
)

/**
 * Reusable typed [AppQueryClient] test double backed by serialized JSON outcomes.
 */
class FakeAppQueryClient(
    private vararg val outcomes: RawQueryOutcome,
    private val json: Json = protocolJson,
) : AppQueryClient {
    val memoryHits = mutableMapOf<Pair<String, Map<String, String>>, RawCachedQuery>()
    val diskHits = mutableMapOf<Pair<String, Map<String, String>>, RawCachedQuery>()
    var defaultMemoryHit: RawCachedQuery? = null
    var defaultDiskHit: RawCachedQuery? = null
    val evicted = mutableListOf<Pair<String, Map<String, String>>>()
    var cacheMemoryOnSuccess = false
    var cacheTimestampMs: () -> Long = { 0L }
    var getGate: CompletableDeferred<Unit>? = null

    val calls = mutableListOf<Pair<String, Map<String, String>>>()
    private var index = 0

    override fun <T> peekMemory(
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): CachedQuery<T>? =
        (memoryHits[entryId to params] ?: defaultMemoryHit)?.decodeWith(deserializer, json)

    override suspend fun <T> peek(
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): CachedQuery<T>? =
        (diskHits[entryId to params] ?: defaultDiskHit)?.decodeWith(deserializer, json)

    override suspend fun evict(
        ns: String,
        entryId: String,
        params: Map<String, String>,
    ) {
        val key = entryId to params
        evicted += key
        memoryHits.remove(key)
        diskHits.remove(key)
        defaultMemoryHit = null
        defaultDiskHit = null
    }

    override suspend fun <T> get(
        baseUrl: String,
        token: String,
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): NetworkOutcome<T> {
        val key = entryId to params
        calls += key
        getGate?.await()
        val outcome = outcomes[minOf(index, outcomes.lastIndex)]
        index++
        if (cacheMemoryOnSuccess && outcome is NetworkOutcome.Success) {
            memoryHits[key] = CachedQuery(outcome.body, cacheTimestampMs())
        }
        return outcome.decodeWith(deserializer, json)
    }

    override suspend fun <T> post(
        baseUrl: String,
        token: String,
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): NetworkOutcome<T> = throw NotImplementedError()
}
