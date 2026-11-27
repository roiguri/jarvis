package com.jarvis.app.data.apps

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The app list is re-read on every menu open, which is the difference that matters
 * between this and the slash-menu cache above it. The server holds its registry in
 * memory and refills it only when the agent reconnects, so an empty answer is a
 * temporary truth that must never be kept, and a network failure is not an answer at
 * all and must never overwrite one.
 */
class AppsCacheTest {

    private val memory = AppDto(
        ns = "memory",
        name = "Memory",
        entries = listOf(AppEntryDto(id = "list", method = "GET", params = listOf("path"))),
    )

    private val travel = AppDto(
        ns = "travel",
        name = "Travel",
        entries = listOf(AppEntryDto(id = "tile", method = "GET")),
    )

    private class FakeManifestStore(
        initial: List<AppDto> = emptyList(),
        private val readFailure: Throwable? = null,
    ) : AppsManifestStore {
        var saved: List<AppDto> = initial
        var saves = 0
        var clears = 0
        var reads = 0

        override suspend fun read(): List<AppDto> {
            reads++
            readFailure?.let { throw it }
            return saved
        }

        override suspend fun save(apps: List<AppDto>) {
            saves++
            saved = apps
        }

        override suspend fun clear() {
            clears++
            saved = emptyList()
        }
    }

    private class FakeAppsApi(vararg outcomes: NetworkOutcome<List<AppDto>>) : AppsApi {
        private val queued = outcomes.toMutableList()
        var calls = 0
            private set

        override suspend fun list(baseUrl: String, token: String): NetworkOutcome<List<AppDto>> {
            calls++
            return if (queued.size > 1) queued.removeAt(0) else queued.first()
        }
    }

    @Test
    fun `a successful refresh returns what the agent declared`() = runTest {
        val cache = AppsCache(FakeAppsApi(NetworkOutcome.Success(listOf(memory))))

        assertEquals(listOf(memory), cache.refresh("https://hub.example", "tok"))
    }

    @Test
    fun `every refresh hits the network - the list is never served from memory alone`() = runTest {
        val api = FakeAppsApi(NetworkOutcome.Success(listOf(memory)))
        val cache = AppsCache(api)

        cache.refresh("https://hub.example", "tok")
        cache.refresh("https://hub.example", "tok")
        cache.refresh("https://hub.example", "tok")

        assertEquals(3, api.calls)
    }

    @Test
    fun `an empty success replaces a previous list, because the registry really is empty`() = runTest {
        val api = FakeAppsApi(
            NetworkOutcome.Success(listOf(memory)),
            NetworkOutcome.Success(emptyList()),
        )
        val cache = AppsCache(api)

        cache.refresh("https://hub.example", "tok")

        assertEquals(emptyList<AppDto>(), cache.refresh("https://hub.example", "tok"))
    }

    @Test
    fun `a failed refresh keeps the last good list rather than blanking the screen`() = runTest {
        val api = FakeAppsApi(
            NetworkOutcome.Success(listOf(memory)),
            NetworkOutcome.Offline,
        )
        val cache = AppsCache(api)

        cache.refresh("https://hub.example", "tok")

        assertEquals(listOf(memory), cache.refresh("https://hub.example", "tok"))
    }

    @Test
    fun `a failure before anything succeeded yields an empty list, not a crash`() = runTest {
        val cache = AppsCache(FakeAppsApi(NetworkOutcome.Timeout))

        assertEquals(emptyList<AppDto>(), cache.refresh("https://hub.example", "tok"))
    }

    @Test
    fun `lastKnown is empty until a refresh succeeds, then serves without the network`() = runTest {
        val api = FakeAppsApi(NetworkOutcome.Success(listOf(memory)))
        val cache = AppsCache(api)

        assertEquals(emptyList<AppDto>(), cache.lastKnown())
        cache.refresh("https://hub.example", "tok")

        assertEquals(listOf(memory), cache.lastKnown())
        assertEquals(1, api.calls)
    }

    @Test
    fun `persisted manifest loads when lastKnown is empty`() = runTest {
        val store = FakeManifestStore(initial = listOf(memory))
        val cache = AppsCache(FakeAppsApi(NetworkOutcome.Success(listOf(memory))), store)

        assertEquals(emptyList<AppDto>(), cache.lastKnown())
        assertEquals(listOf(memory), cache.loadPersisted())
        assertEquals(listOf(memory), cache.lastKnown())
    }

    @Test
    fun `200 empty list replaces lastKnown and clears persisted manifest`() = runTest {
        val store = FakeManifestStore(initial = listOf(memory))
        val api = FakeAppsApi(
            NetworkOutcome.Success(listOf(memory)),
            NetworkOutcome.Success(emptyList()),
        )
        val cache = AppsCache(api, store)

        cache.refresh("https://hub.example", "tok")
        assertEquals(listOf(memory), store.saved)

        val next = cache.refresh("https://hub.example", "tok")
        assertEquals(emptyList<AppDto>(), next)
        assertEquals(emptyList<AppDto>(), cache.lastKnown())
        assertEquals(emptyList<AppDto>(), store.saved)
        assertEquals(2, store.saves)
    }

    @Test
    fun `failed refresh preserves lastKnown and leaves persisted manifest untouched`() = runTest {
        val store = FakeManifestStore(initial = listOf(memory))
        val api = FakeAppsApi(NetworkOutcome.Offline)
        val cache = AppsCache(api, store)

        assertEquals(listOf(memory), cache.loadPersisted())
        assertEquals(listOf(memory), cache.refresh("https://hub.example", "tok"))
        assertEquals(listOf(memory), cache.lastKnown())
        assertEquals(listOf(memory), store.saved)
        assertEquals(0, store.saves)
    }

    @Test
    fun `loadPersisted does not overwrite an already-completed refresh`() = runTest {
        val staleStore = FakeManifestStore(initial = listOf(memory))
        val nonEmptyCache = AppsCache(FakeAppsApi(NetworkOutcome.Success(listOf(travel))), staleStore)
        nonEmptyCache.refresh("https://hub.example", "tok")

        // Even if a store still held an older list, a completed refresh wins.
        staleStore.saved = listOf(memory)
        assertEquals(listOf(travel), nonEmptyCache.loadPersisted())
        assertEquals(listOf(travel), nonEmptyCache.lastKnown())

        // An empty 200 refresh must likewise never be overwritten by an older disk copy.
        val emptyRefreshCache = AppsCache(FakeAppsApi(NetworkOutcome.Success(emptyList())), staleStore)
        emptyRefreshCache.refresh("https://hub.example", "tok")
        staleStore.saved = listOf(memory)
        assertEquals(emptyList<AppDto>(), emptyRefreshCache.loadPersisted())
        assertEquals(emptyList<AppDto>(), emptyRefreshCache.lastKnown())
        assertEquals(0, staleStore.reads)
    }

    @Test
    fun `clear wipes memory and persisted store and resets refresh guard`() = runTest {
        val store = FakeManifestStore()
        val cache = AppsCache(FakeAppsApi(NetworkOutcome.Success(listOf(memory))), store)
        cache.refresh("https://hub.example", "tok")

        cache.clear()

        assertEquals(emptyList<AppDto>(), cache.lastKnown())
        assertEquals(emptyList<AppDto>(), store.saved)
        assertEquals(1, store.clears)
        // After clear, loadPersisted may read from the store again if repopulated.
        store.saved = listOf(travel)
        assertEquals(listOf(travel), cache.loadPersisted())
    }

    @Test
    fun `store read failures degrade to empty while cancellation propagates`() = runTest {
        val failingCache = AppsCache(
            FakeAppsApi(NetworkOutcome.Offline),
            FakeManifestStore(readFailure = IllegalStateException("corrupt")),
        )
        assertEquals(emptyList<AppDto>(), failingCache.loadPersisted())
        assertEquals(emptyList<AppDto>(), failingCache.lastKnown())

        val cancellingCache = AppsCache(
            FakeAppsApi(NetworkOutcome.Offline),
            FakeManifestStore(readFailure = CancellationException("cancelled")),
        )
        val result = runCatching { cancellingCache.loadPersisted() }
        assertTrue(result.exceptionOrNull() is CancellationException)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DataStoreAppsManifestStoreTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store = DataStoreAppsManifestStore(context)

    private val travel = AppDto(
        ns = "travel",
        name = "Travel",
        entries = listOf(AppEntryDto(id = "tile", method = "GET")),
    )

    @Test
    fun `saved manifest round-trips and clear empties it`() = runTest {
        store.clear()

        store.save(listOf(travel))
        assertEquals(listOf(travel), store.read())

        store.clear()
        assertEquals(emptyList<AppDto>(), store.read())
    }

    @Test
    fun `corrupt JSON in DataStore degrades cleanly to empty list`() = runTest {
        store.clear()
        val manifestKey = stringPreferencesKey("apps_manifest_json")

        context.appsManifestDataStore.edit { prefs ->
            prefs[manifestKey] = "{not valid json"
        }
        assertEquals(emptyList<AppDto>(), store.read())

        context.appsManifestDataStore.edit { prefs ->
            prefs[manifestKey] = """{"wrong":"shape"}"""
        }
        assertEquals(emptyList<AppDto>(), store.read())
        store.clear()
    }
}
