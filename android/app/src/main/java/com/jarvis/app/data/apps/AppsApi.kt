package com.jarvis.app.data.apps

import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.Request

/** One callable entry point on an app, as the agent declared it. */
@Serializable
data class AppEntryDto(
    val id: String,
    val method: String,
    val params: List<String> = emptyList(),
)

/**
 * One app the agent is currently offering.
 *
 * `ns` is the identity — it is what [com.jarvis.app.ui.apps.AppCatalog] keys on. `name`
 * is the agent's own label for it, which is why the client shows it rather than a string
 * of its own: the agent owns what the app is called, this app owns what it looks like.
 */
@Serializable
data class AppDto(
    val ns: String,
    val name: String,
    val entries: List<AppEntryDto> = emptyList(),
)

/** Fetches the apps the agent last declared. Matches [com.jarvis.app.data.chat.CommandsApi]: one GET, no cursor. */
interface AppsApi {
    suspend fun list(baseUrl: String, token: String): NetworkOutcome<List<AppDto>>
}

class AppsApiImpl(private val http: JsonHttp) : AppsApi {

    override suspend fun list(baseUrl: String, token: String): NetworkOutcome<List<AppDto>> {
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/v1/apps")
            .header("Authorization", "Bearer $token")
            .get()
            .build()

        return http.send(request, ListSerializer(AppDto.serializer()))
    }
}

/**
 * Holds the last good app list and re-reads it every time the menu is opened.
 *
 * This deliberately does NOT fetch once per process the way the slash menu does. The
 * server keeps its app registry in memory and loses it when it restarts, refilling only
 * when the agent next reconnects — tens of seconds later. A fetch landing inside that
 * window returns an empty list, which is a perfectly successful response, so caching it
 * for the life of the process would leave the screen empty until the app was force-quit.
 *
 * The second reason is that a stale list cannot be honest. An app is drawn as unavailable
 * precisely when the agent is not offering it, so a list that was true ten minutes ago
 * would draw a working tile for an agent that has since gone away.
 *
 * A **failed** refresh keeps the previous list instead of clearing it: losing the network
 * for a moment says nothing about what the agent offers, and blanking the screen over it
 * would be inventing bad news. An empty *success* does replace, because that is the
 * server telling us the registry really is empty.
 */
class AppsCache(private val api: AppsApi) {

    private val lock = Mutex()
    @Volatile private var lastGood: List<AppDto> = emptyList()

    /** What was last seen, for drawing something immediately while [refresh] is in flight. */
    fun lastKnown(): List<AppDto> = lastGood

    suspend fun refresh(baseUrl: String, token: String): List<AppDto> = lock.withLock {
        when (val outcome = api.list(baseUrl, token)) {
            is NetworkOutcome.Success -> outcome.body.also { lastGood = it }
            is NetworkOutcome.HttpFailure -> lastGood
            NetworkOutcome.Offline -> lastGood
            NetworkOutcome.Timeout -> lastGood
            NetworkOutcome.Unreachable -> lastGood
            NetworkOutcome.UnexpectedBody -> lastGood
        }
    }
}
