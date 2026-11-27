package com.jarvis.app.data.chat

import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.Request

/** The wire shape of one entry in `GET /v1/commands` — the agent's declared slash menu. */
@Serializable
data class CommandDto(val name: String, val description: String)

/** Fetches the slash menu the agent last declared. Matches [HistoryApi]'s shape: one GET, no cursor. */
interface CommandsApi {
    suspend fun list(baseUrl: String, token: String): NetworkOutcome<List<CommandDto>>
}

class CommandsApiImpl(private val http: JsonHttp) : CommandsApi {

    override suspend fun list(baseUrl: String, token: String): NetworkOutcome<List<CommandDto>> {
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/commands")
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        return http.send(request, ListSerializer(CommandDto.serializer()))
    }
}

/**
 * Fetches [CommandsApi] once per process and holds the result in memory — the slash menu
 * is agent-declared and does not change mid-connection, so there is nothing a second
 * fetch would learn (architecture §4).
 *
 * A failed fetch (offline, 5xx, timeout) is never cached: only [NetworkOutcome.Success]
 * writes [cached], so a transient failure leaves the next call free to retry the network
 * rather than being stuck showing an empty menu for the rest of the process.
 */
class CommandsCache(private val api: CommandsApi) {

    private val lock = Mutex()
    @Volatile private var cached: List<CommandDto>? = null

    suspend fun commands(baseUrl: String, token: String): List<CommandDto> {
        cached?.let { return it }
        return lock.withLock {
            cached?.let { return@withLock it }
            when (val outcome = api.list(baseUrl, token)) {
                is NetworkOutcome.Success -> outcome.body.also { cached = it }
                is NetworkOutcome.HttpFailure -> emptyList()
                NetworkOutcome.Offline -> emptyList()
                NetworkOutcome.Timeout -> emptyList()
                NetworkOutcome.Unreachable -> emptyList()
                NetworkOutcome.UnexpectedBody -> emptyList()
            }
        }
    }
}
