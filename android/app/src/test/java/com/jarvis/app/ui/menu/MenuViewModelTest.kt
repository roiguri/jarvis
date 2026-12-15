package com.jarvis.app.ui.menu

import com.jarvis.app.data.apps.AppDto
import com.jarvis.app.data.apps.AppEntryDto
import com.jarvis.app.data.apps.AppOrderStore
import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.AppsApi
import com.jarvis.app.data.apps.AppsCache
import com.jarvis.app.data.apps.AppsManifestStore
import com.jarvis.app.data.apps.CachedQuery
import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.model.protocolJson
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import com.jarvis.app.ui.apps.AppCatalogEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MenuViewModelTest {

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeSessionRepository(private val session: ActiveSession?) : SessionRepository {
        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()

        override suspend fun currentSession(): ActiveSession? = session

        override suspend fun signIn(
            baseUrl: String,
            username: String,
            password: String,
            deviceName: String,
        ): SignInResult = throw NotImplementedError()

        override suspend fun signOut() = throw NotImplementedError()
    }

    private class FakeAppsApi(private val outcome: NetworkOutcome<List<AppDto>>) : AppsApi {
        var calls = 0
            private set

        override suspend fun list(baseUrl: String, token: String): NetworkOutcome<List<AppDto>> {
            calls++
            return outcome
        }
    }

    private class FakeAppOrderStore(private var saved: List<String> = emptyList()) : AppOrderStore {
        var writes = 0
            private set

        override suspend fun order(): List<String> = saved

        override suspend fun store(order: List<String>) {
            saved = order
            writes++
        }

        fun current(): List<String> = saved
    }

    private class FakeManifestStore(var saved: List<AppDto> = emptyList()) : AppsManifestStore {
        override suspend fun read(): List<AppDto> = saved
        override suspend fun save(apps: List<AppDto>) { saved = apps }
        override suspend fun clear() { saved = emptyList() }
    }

    private class FakeAppQueryClient(
        var peekResult: CachedQuery<JsonElement>? = null,
        private val onGet: suspend (ns: String, entryId: String, params: Map<String, String>) -> NetworkOutcome<JsonElement> = { _, _, _ ->
            NetworkOutcome.Success(JsonNull)
        },
    ) : AppQueryClient {
        val peekCalls = mutableListOf<Pair<String, String>>()
        val getCalls = mutableListOf<Pair<String, String>>()

        override suspend fun <T> peek(
            ns: String,
            entryId: String,
            params: Map<String, String>,
            deserializer: DeserializationStrategy<T>,
        ): CachedQuery<T>? {
            peekCalls += ns to entryId
            return peekResult?.let {
                CachedQuery(protocolJson.decodeFromJsonElement(deserializer, it.value), it.fetchedAtMs)
            }
        }

        override suspend fun <T> get(
            baseUrl: String,
            token: String,
            ns: String,
            entryId: String,
            params: Map<String, String>,
            deserializer: DeserializationStrategy<T>,
        ): NetworkOutcome<T> {
            getCalls += ns to entryId
            return when (val outcome = onGet(ns, entryId, params)) {
                is NetworkOutcome.Success ->
                    NetworkOutcome.Success(protocolJson.decodeFromJsonElement(deserializer, outcome.body))
                is NetworkOutcome.HttpFailure -> outcome
                NetworkOutcome.Offline -> NetworkOutcome.Offline
                NetworkOutcome.Timeout -> NetworkOutcome.Timeout
                NetworkOutcome.Unreachable -> NetworkOutcome.Unreachable
                NetworkOutcome.UnexpectedBody -> NetworkOutcome.UnexpectedBody
            }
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

    private val memory = AppDto(
        ns = "memory",
        name = "Memory",
        entries = listOf(AppEntryDto(id = "list", method = "GET")),
    )

    private fun appsCache(vararg declared: AppDto) =
        AppsCache(FakeAppsApi(NetworkOutcome.Success(declared.toList())))

    /**
     * **The invariant this whole file exists to hold** (`apps.md`, `navigation.md`): the app list
     * is re-read every single time the drawer is opened.
     *
     * It used to be free — the menu was a destination, so every open built a fresh view-model and
     * `init` did the read. The drawer is state inside the chat screen and this view-model now
     * outlives every open, so the refresh only happens because the caller asks for it. Nothing
     * about a view-model that silently stopped asking would look wrong until an agent went away
     * and its row kept working, so the count is asserted rather than the resulting state.
     */
    @Test
    fun `every open re-reads the app list`() = runTest {
        val api = FakeAppsApi(NetworkOutcome.Success(listOf(memory)))
        val vm = MenuViewModel(
            FakeSessionRepository(activeSession("Alex")),
            AppsCache(api),
            FakeAppOrderStore(),
        )
        advanceUntilIdle()
        assertEquals(1, api.calls)

        vm.opened()
        advanceUntilIdle()
        assertEquals(2, api.calls)

        vm.opened()
        advanceUntilIdle()
        assertEquals(3, api.calls)
    }

    private fun activeSession(displayName: String) = ActiveSession(
        connection = Connection(
            baseUrl = "https://jarvis.example.com",
            userId = "alex",
            displayName = displayName,
            deviceId = "d_1",
        ),
        token = "tok",
    )

    @Test
    fun `on init, the declared apps are read and drawn`() = runTest {
        val vm = MenuViewModel(FakeSessionRepository(activeSession("Alex")), appsCache(memory), FakeAppOrderStore())
        advanceUntilIdle()

        assertEquals(listOf("memory"), vm.state.value.apps.map { it.ns })
        assertTrue(vm.state.value.appsLoaded)
    }

    @Test
    fun `an agent offering nothing leaves no rows, so the empty state stands in`() = runTest {
        val vm = MenuViewModel(FakeSessionRepository(activeSession("Alex")), appsCache(), FakeAppOrderStore())
        advanceUntilIdle()

        assertEquals(emptyList<String>(), vm.state.value.apps.map { it.ns })
        assertTrue(vm.state.value.appsLoaded)
    }

    @Test
    fun `with no session the apps load settles instead of hanging`() = runTest {
        val api = FakeAppsApi(NetworkOutcome.Success(listOf(memory)))
        val vm = MenuViewModel(FakeSessionRepository(null), AppsCache(api), FakeAppOrderStore())
        advanceUntilIdle()

        assertTrue(vm.state.value.appsLoaded)
        assertEquals(0, api.calls)
    }

    private val lists = AppDto("lists", "Lists", listOf(AppEntryDto("list", "GET")))
    private val travel = AppDto("travel", "Travel", listOf(AppEntryDto("list", "GET")))

    /** The shipped catalog holds one app, so a rearrange has to be posed against a stand-in. */
    private val threeAppCatalog = linkedMapOf(
        "memory" to AppCatalogEntry(icon = 0, tagline = "", screen = {}),
        "lists" to AppCatalogEntry(icon = 0, tagline = "", screen = {}),
        "travel" to AppCatalogEntry(icon = 0, tagline = "", screen = {}),
    )

    @Test
    fun `a saved order is applied to what the agent declared`() = runTest {
        val store = FakeAppOrderStore(listOf("lists", "memory"))
        val vm = MenuViewModel(
            FakeSessionRepository(activeSession("Alex")),
            appsCache(memory, lists),
            store,
        )
        advanceUntilIdle()

        // Only `memory` is catalogued in this build, so `lists` never reaches the grid —
        // but the saved order naming it must not disturb what does.
        assertEquals(listOf("memory"), vm.state.value.apps.map { it.ns })
    }

    @Test
    fun `every drop is written out, not just the last one`() = runTest {
        val store = FakeAppOrderStore()
        val vm = MenuViewModel(
            FakeSessionRepository(activeSession("Alex")),
            appsCache(memory, lists, travel),
            store,
            threeAppCatalog,
        )
        advanceUntilIdle()

        vm.moveApp(0, 2)
        advanceUntilIdle()
        assertEquals(listOf("lists", "travel", "memory"), store.current())

        vm.moveApp(2, 0)
        advanceUntilIdle()
        assertEquals(listOf("memory", "lists", "travel"), store.current())

        // Two drops, two writes. Persisting on Done instead would leave the first one
        // unwritten until a control the owner may never press.
        assertEquals(2, store.writes)
    }

    @Test
    fun `a reorder is reflected in the rows immediately, not only on reload`() = runTest {
        val vm = MenuViewModel(
            FakeSessionRepository(activeSession("Alex")),
            appsCache(memory, lists, travel),
            FakeAppOrderStore(),
            threeAppCatalog,
        )
        advanceUntilIdle()
        assertEquals(listOf("memory", "lists", "travel"), vm.state.value.apps.map { it.ns })

        vm.moveApp(0, 2)

        assertEquals(listOf("lists", "travel", "memory"), vm.state.value.apps.map { it.ns })
    }

    @Test
    fun `a move that changes nothing does not touch the store`() = runTest {
        val store = FakeAppOrderStore()
        val vm = MenuViewModel(FakeSessionRepository(activeSession("Alex")), appsCache(memory), store)
        advanceUntilIdle()

        vm.moveApp(0, 5)
        vm.moveApp(-1, 0)
        advanceUntilIdle()

        assertEquals(0, store.writes)
        assertEquals(emptyList<String>(), store.current())
    }

    @Test
    fun `persisted manifest populates state before refresh finishes`() = runTest {
        val releaseRefresh = CompletableDeferred<Unit>()
        val freshTravel = AppDto("travel", "Travel", listOf(AppEntryDto("tile", "GET")))
        val gatedApi = object : AppsApi {
            override suspend fun list(baseUrl: String, token: String): NetworkOutcome<List<AppDto>> {
                releaseRefresh.await()
                return NetworkOutcome.Success(listOf(memory, freshTravel))
            }
        }
        val store = FakeManifestStore(saved = listOf(memory))
        val vm = MenuViewModel(
            sessionRepository = FakeSessionRepository(activeSession("Alex")),
            appsCache = AppsCache(gatedApi, store),
            appOrderStore = FakeAppOrderStore(listOf("travel", "memory")),
            catalog = threeAppCatalog,
        )

        runCurrent()
        assertTrue(vm.state.value.appsLoaded)
        assertEquals(listOf("memory"), vm.state.value.apps.map { it.ns })

        releaseRefresh.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("travel", "memory"), vm.state.value.apps.map { it.ns })
    }

    @Test
    fun `drawer open prefetches top ordered app root entry when cache is missing`() = runTest {
        val travelWithTile = AppDto("travel", "Travel", listOf(AppEntryDto("tile", "GET")))
        val queryClient = FakeAppQueryClient(peekResult = null)
        val vm = MenuViewModel(
            sessionRepository = FakeSessionRepository(activeSession("Alex")),
            appsCache = appsCache(memory, travelWithTile),
            appOrderStore = FakeAppOrderStore(listOf("travel", "memory")),
            catalog = threeAppCatalog,
            queryClient = queryClient,
            nowMs = { 100_000L },
        )
        advanceUntilIdle()

        assertEquals(listOf("travel" to "tile"), queryClient.peekCalls)
        assertEquals(listOf("travel" to "tile"), queryClient.getCalls)
    }

    @Test
    fun `drawer open skips prefetch when top app root entry is cached within 60s TTL`() = runTest {
        val travelWithTile = AppDto("travel", "Travel", listOf(AppEntryDto("tile", "GET")))
        var now = 100_000L
        val queryClient = FakeAppQueryClient(
            peekResult = CachedQuery(JsonNull, fetchedAtMs = 40_001L),
        )
        val vm = MenuViewModel(
            sessionRepository = FakeSessionRepository(activeSession("Alex")),
            appsCache = appsCache(travelWithTile),
            appOrderStore = FakeAppOrderStore(),
            catalog = threeAppCatalog,
            queryClient = queryClient,
            nowMs = { now },
        )
        advanceUntilIdle()

        assertEquals(listOf("travel" to "tile"), queryClient.peekCalls)
        assertTrue(queryClient.getCalls.isEmpty())

        // At exact 60_000L boundary, cache is considered stale and refetched.
        now = 100_001L
        vm.opened()
        advanceUntilIdle()
        assertEquals(listOf("travel" to "tile"), queryClient.getCalls)
    }

    @Test
    fun `drawer open skips prefetch when root entry is not declared as GET`() = runTest {
        val travelWrongEntry = AppDto("travel", "Travel", listOf(AppEntryDto("other", "GET")))
        val travelPostEntry = AppDto("travel", "Travel", listOf(AppEntryDto("tile", "POST")))

        val client1 = FakeAppQueryClient()
        MenuViewModel(
            sessionRepository = FakeSessionRepository(activeSession("Alex")),
            appsCache = appsCache(travelWrongEntry),
            appOrderStore = FakeAppOrderStore(),
            catalog = threeAppCatalog,
            queryClient = client1,
        )
        advanceUntilIdle()
        assertTrue(client1.peekCalls.isEmpty())
        assertTrue(client1.getCalls.isEmpty())

        val client2 = FakeAppQueryClient()
        MenuViewModel(
            sessionRepository = FakeSessionRepository(activeSession("Alex")),
            appsCache = appsCache(travelPostEntry),
            appOrderStore = FakeAppOrderStore(),
            catalog = threeAppCatalog,
            queryClient = client2,
        )
        advanceUntilIdle()
        assertTrue(client2.peekCalls.isEmpty())
        assertTrue(client2.getCalls.isEmpty())
    }

    @Test
    fun `drawer open skips second prefetch while one is already in flight`() = runTest {
        val travelWithTile = AppDto("travel", "Travel", listOf(AppEntryDto("tile", "GET")))
        val prefetchEntered = CompletableDeferred<Unit>()
        val releasePrefetch = CompletableDeferred<Unit>()
        val queryClient = FakeAppQueryClient(
            peekResult = null,
            onGet = { _, _, _ ->
                prefetchEntered.complete(Unit)
                releasePrefetch.await()
                NetworkOutcome.Success(JsonNull)
            },
        )
        val vm = MenuViewModel(
            sessionRepository = FakeSessionRepository(activeSession("Alex")),
            appsCache = appsCache(travelWithTile),
            appOrderStore = FakeAppOrderStore(),
            catalog = threeAppCatalog,
            queryClient = queryClient,
        )

        runCurrent()
        prefetchEntered.await()
        assertEquals(1, queryClient.getCalls.size)

        // Second open while the first prefetch is still in flight must not start another.
        vm.opened()
        runCurrent()
        assertEquals(1, queryClient.getCalls.size)
        assertEquals(1, queryClient.peekCalls.size)

        releasePrefetch.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, queryClient.getCalls.size)
    }
}
