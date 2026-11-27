package com.jarvis.app.data.apps

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.jarvis.app.data.model.protocolJson
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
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
 * Disk persistence for the last declared app manifest so the drawer can populate on frame 1 of
 * a cold start before `GET /v1/apps` answers.
 */
interface AppsManifestStore {
    suspend fun read(): List<AppDto>
    suspend fun save(apps: List<AppDto>)
    suspend fun clear()
}

internal val Context.appsManifestDataStore by preferencesDataStore(name = "apps_manifest")

class DataStoreAppsManifestStore(
    context: Context,
    private val json: Json = protocolJson,
) : AppsManifestStore {
    private val dataStore = context.applicationContext.appsManifestDataStore

    override suspend fun read(): List<AppDto> {
        val raw = try {
            dataStore.data
                .map { prefs -> prefs[MANIFEST_JSON] }
                .first()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return emptyList()
        } ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return try {
            json.decodeFromString(ListSerializer(AppDto.serializer()), raw)
        } catch (_: SerializationException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    override suspend fun save(apps: List<AppDto>) {
        val raw = json.encodeToString(ListSerializer(AppDto.serializer()), apps)
        dataStore.edit { prefs -> prefs[MANIFEST_JSON] = raw }
    }

    override suspend fun clear() {
        dataStore.edit { it.clear() }
    }

    private companion object {
        val MANIFEST_JSON = stringPreferencesKey("apps_manifest_json")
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
class AppsCache(
    private val api: AppsApi,
    private val store: AppsManifestStore? = null,
) {

    private val lock = Mutex()
    private val refreshLock = Mutex()
    @Volatile private var lastGood: List<AppDto> = emptyList()
    private var hasRefreshed = false
    private var clearEpoch = 0L

    /** What was last seen, for drawing something immediately while [refresh] is in flight. */
    fun lastKnown(): List<AppDto> = lastGood

    /**
     * Loads the persisted manifest when [lastKnown] is empty and no [refresh] has succeeded yet,
     * ensuring a stale disk copy never overwrites a completed refresh (even an empty `200 []`).
     */
    suspend fun loadPersisted(): List<AppDto> = lock.withLock {
        val manifestStore = store ?: return@withLock lastGood
        if (hasRefreshed || lastGood.isNotEmpty()) {
            return@withLock lastGood
        }
        val persisted = runCatching { manifestStore.read() }
            .onFailure { if (it is CancellationException) throw it }
            .getOrElse { emptyList() }
        if (!hasRefreshed && lastGood.isEmpty() && persisted.isNotEmpty()) {
            lastGood = persisted
        }
        lastGood
    }

    suspend fun refresh(baseUrl: String, token: String): List<AppDto> = refreshLock.withLock {
        val startEpoch = lock.withLock { clearEpoch }
        val outcome = api.list(baseUrl, token)
        lock.withLock {
            if (clearEpoch != startEpoch) return@withLock lastGood
            when (outcome) {
                is NetworkOutcome.Success -> {
                    hasRefreshed = true
                    lastGood = outcome.body
                    runCatching { store?.save(outcome.body) }
                        .onFailure { if (it is CancellationException) throw it }
                    outcome.body
                }
                is NetworkOutcome.HttpFailure -> lastGood
                NetworkOutcome.Offline -> lastGood
                NetworkOutcome.Timeout -> lastGood
                NetworkOutcome.Unreachable -> lastGood
                NetworkOutcome.UnexpectedBody -> lastGood
            }
        }
    }

    suspend fun clear() {
        lock.withLock {
            clearEpoch++
            hasRefreshed = false
            lastGood = emptyList()
            runCatching { store?.clear() }
                .onFailure { if (it is CancellationException) throw it }
        }
    }
}
