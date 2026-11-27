package com.jarvis.app.ui.apps.collections

import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.CachedQuery
import com.jarvis.app.data.apps.CollectionDetailDto
import com.jarvis.app.data.apps.CollectionHeaderDto
import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.data.apps.ItemDeletedDto
import com.jarvis.app.data.apps.CollectionSchemaDto
import com.jarvis.app.data.apps.CollectionSummaryDto
import com.jarvis.app.data.apps.CollectionsHomeDto
import com.jarvis.app.data.apps.SchemaStatusDto
import com.jarvis.app.data.apps.ItemResponseDto
import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.DeserializationStrategy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

class CollectionsUiStateMappingTest {

    private fun summary(id: Int, archived: Boolean = false) = CollectionSummaryDto(
        collectionId = id,
        name = "C$id",
        archived = archived,
        openCount = 1,
        itemCount = 1,
        updatedAt = "2026-10-04T22:05:40Z",
    )

    @Test
    fun `an answer becomes a loaded home, split into live and archived`() {
        val state = toCollectionsUiState(
            NetworkOutcome.Success(CollectionsHomeDto(listOf(summary(1), summary(2, archived = true)))),
        )

        val home = (state as CollectionsUiState.Loaded).home
        assertEquals(listOf(1), home.live.map { it.collectionId })
        assertEquals(listOf(2), home.archived.map { it.collectionId })
    }

    @Test
    fun `an empty answer is a loaded home with nothing in it`() {
        val state = toCollectionsUiState(NetworkOutcome.Success(CollectionsHomeDto()))

        assertTrue((state as CollectionsUiState.Loaded).home.isEmpty)
    }

    @Test
    fun `both flavours of silence read as timed out`() {
        assertEquals(CollectionsUiState.TimedOut, toCollectionsUiState(NetworkOutcome.Timeout))
        assertEquals(
            CollectionsUiState.TimedOut,
            toCollectionsUiState(
                NetworkOutcome.HttpFailure(504, ApiError(code = "agent_timeout", message = "No answer.")),
            ),
        )
    }

    @Test
    fun `an error carries the agent's own message, or a default`() {
        val busy = ApiError(code = "busy", message = "Too many app queries are already waiting.")
        assertEquals(
            CollectionsUiState.Failed("Too many app queries are already waiting."),
            toCollectionsUiState(NetworkOutcome.HttpFailure(429, busy)),
        )
        assertEquals(
            CollectionsUiState.Failed("Jarvis could not read your collections."),
            toCollectionsUiState(NetworkOutcome.HttpFailure(500, null)),
        )
        assertEquals(CollectionsUiState.Failed("You are offline."), toCollectionsUiState(NetworkOutcome.Offline))
        assertEquals(
            CollectionsUiState.Failed("Jarvis is unreachable."),
            toCollectionsUiState(NetworkOutcome.Unreachable),
        )
        assertTrue(toCollectionsUiState(NetworkOutcome.UnexpectedBody) is CollectionsUiState.Failed)
    }

    @Test
    fun `no failure path can reach an empty home`() {
        val failures = listOf(
            NetworkOutcome.Timeout,
            NetworkOutcome.Offline,
            NetworkOutcome.Unreachable,
            NetworkOutcome.UnexpectedBody,
            NetworkOutcome.HttpFailure(status = 500, error = null),
        )
        // The "No collections yet" notice is drawn from a Loaded home alone, so this is what
        // keeps a silent or broken agent from ever being read as having no collections.
        failures.forEach { assertFalse(toCollectionsUiState(it) is CollectionsUiState.Loaded) }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CollectionsViewModelTest {

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeSession(private val session: ActiveSession?) : SessionRepository {
        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()
        override suspend fun currentSession(): ActiveSession? = session
        override suspend fun signIn(
            baseUrl: String,
            username: String,
            password: String,
            deviceName: String,
        ): SignInResult = throw NotImplementedError()

        override suspend fun signOut() = Unit
    }

    private class FakeQueryClient(private vararg val outcomes: NetworkOutcome<Any>) : AppQueryClient {
        override suspend fun <T> post(
            baseUrl: String,
            token: String,
            ns: String,
            entryId: String,
            params: Map<String, String>,
            deserializer: DeserializationStrategy<T>,
        ): NetworkOutcome<T> = throw NotImplementedError()

        val calls = mutableListOf<Pair<String, Map<String, String>>>()
        private var index = 0

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> get(
            baseUrl: String,
            token: String,
            ns: String,
            entryId: String,
            params: Map<String, String>,
            deserializer: DeserializationStrategy<T>,
        ): NetworkOutcome<T> {
            calls += entryId to params
            val outcome = outcomes[minOf(index, outcomes.lastIndex)]
            index++
            return outcome as NetworkOutcome<T>
        }
    }

    private val session = ActiveSession(
        connection = Connection(
            baseUrl = "https://jarvis.example.com",
            userId = "alex",
            displayName = "Alex",
            deviceId = "d_1",
        ),
        token = "tok",
    )

    @Suppress("UNCHECKED_CAST")
    private fun answer(vararg names: String) = NetworkOutcome.Success(
        CollectionsHomeDto(
            names.mapIndexed { i, n ->
                CollectionSummaryDto(i + 1, n, false, 1, 1, "2026-10-04T22:05:40Z")
            },
        ),
    ) as NetworkOutcome<Any>

    private fun vm(client: FakeQueryClient, repo: SessionRepository = FakeSession(session)) =
        CollectionsViewModel(repo, client, ns = "collections")

    @Test
    fun `the query asks for home with no parameters`() = runTest {
        val client = FakeQueryClient(answer("Shopping"))
        vm(client)
        advanceUntilIdle()

        assertEquals("home" to emptyMap<String, String>(), client.calls.single())
    }

    @Test
    fun `waiting is shown until the answer lands, then the home`() = runTest {
        val model = vm(FakeQueryClient(answer("Shopping")))
        assertEquals(CollectionsUiState.Loading, model.state.value)

        advanceUntilIdle()

        val home = (model.state.value as CollectionsUiState.Loaded).home
        assertEquals(listOf("Shopping"), home.live.map { it.name })
    }

    @Test
    fun `an empty answer loads as empty rather than failing`() = runTest {
        val model = vm(FakeQueryClient(answer()))
        advanceUntilIdle()

        assertTrue((model.state.value as CollectionsUiState.Loaded).home.isEmpty)
    }

    @Test
    fun `retry asks again after silence and can recover`() = runTest {
        val client = FakeQueryClient(NetworkOutcome.Timeout, answer("Shopping"))
        val model = vm(client)
        advanceUntilIdle()
        assertEquals(CollectionsUiState.TimedOut, model.state.value)

        model.retry()
        advanceUntilIdle()

        assertEquals(2, client.calls.size)
        assertTrue(model.state.value is CollectionsUiState.Loaded)
    }

    @Test
    fun `a failed read shows its message`() = runTest {
        val model = vm(FakeQueryClient(NetworkOutcome.Offline))
        advanceUntilIdle()

        assertEquals(CollectionsUiState.Failed("You are offline."), model.state.value)
    }

    @Test
    fun `no session fails rather than querying`() = runTest {
        val client = FakeQueryClient(answer("Shopping"))
        val model = vm(client, repo = FakeSession(null))
        advanceUntilIdle()

        assertTrue(model.state.value is CollectionsUiState.Failed)
        assertTrue(client.calls.isEmpty())
    }
}

class CollectionUiStateMappingTest {

    private val detail = CollectionDetailDto(CollectionHeaderDto(name = "Shopping"))

    @Test
    fun `an answer becomes a loaded collection`() {
        assertEquals(CollectionUiState.Loaded(detail), toCollectionUiState(NetworkOutcome.Success(detail)))
    }

    @Test
    fun `the agent's not_found is a gone collection, not a failure`() {
        val gone = toCollectionUiState(
            NetworkOutcome.HttpFailure(404, ApiError(code = "not_found", message = "No collection 3")),
        )

        assertEquals(CollectionUiState.Gone, gone)
    }

    @Test
    fun `the hub's own 404s are failures, since they are not a deleted collection`() {
        val unknownEntry = toCollectionUiState(
            NetworkOutcome.HttpFailure(404, ApiError(code = "unknown_entry", message = "No such entry.")),
        )

        assertEquals(CollectionUiState.Failed("No such entry."), unknownEntry)
    }

    @Test
    fun `both flavours of silence are timed out, and the rest fail with a message`() {
        assertEquals(CollectionUiState.TimedOut, toCollectionUiState(NetworkOutcome.Timeout))
        assertEquals(
            CollectionUiState.TimedOut,
            toCollectionUiState(NetworkOutcome.HttpFailure(504, ApiError("agent_timeout", "No answer."))),
        )
        assertEquals(CollectionUiState.Failed("You are offline."), toCollectionUiState(NetworkOutcome.Offline))
        assertEquals(CollectionUiState.Failed("Jarvis is unreachable."), toCollectionUiState(NetworkOutcome.Unreachable))
        assertEquals(
            CollectionUiState.Failed("Jarvis could not read this collection."),
            toCollectionUiState(NetworkOutcome.HttpFailure(500, null)),
        )
        assertTrue(toCollectionUiState(NetworkOutcome.UnexpectedBody) is CollectionUiState.Failed)
    }
}

/** Answers each entry from its own queue, repeating the last answer once a queue runs dry. */
private class RoutedClient(
    val home: MutableList<NetworkOutcome<Any>>,
    val collection: MutableList<NetworkOutcome<Any>> = mutableListOf(),
    val writes: MutableList<NetworkOutcome<Any>> = mutableListOf(),
) : AppQueryClient {
    val calls = mutableListOf<Pair<String, Map<String, String>>>()
    private val taken = mutableMapOf<String, Int>()

    /** Every write asked for, in order. */
    val posts = mutableListOf<Pair<String, Map<String, String>>>()

    /** Cached responses keyed by `(entryId, params)` for synchronous memory and disk peek tests. */
    val memoryHits = mutableMapOf<Pair<String, Map<String, String>>, CachedQuery<Any>>()
    val diskHits = mutableMapOf<Pair<String, Map<String, String>>, CachedQuery<Any>>()
    val evicted = mutableListOf<Pair<String, Map<String, String>>>()

    /** When set, a write waits on it before answering, so a test can hold one in flight. */
    var writeGate: CompletableDeferred<Unit>? = null

    /** When set, a home read waits on it before answering. */
    var homeGate: CompletableDeferred<Unit>? = null

    /** When set, a collection read waits on it before answering, so reads can be held in flight. */
    var collectionGate: CompletableDeferred<Unit>? = null

    /** Optional per-call gates for collection reads (consumed FIFO before falling back to [collectionGate]). */
    val collectionGates = mutableListOf<CompletableDeferred<Unit>>()

    @Suppress("UNCHECKED_CAST")
    override fun <T> peekMemory(
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): CachedQuery<T>? = memoryHits[entryId to params] as CachedQuery<T>?

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T> peek(
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): CachedQuery<T>? = diskHits[entryId to params] as CachedQuery<T>?

    override suspend fun evict(ns: String, entryId: String, params: Map<String, String>) {
        val key = entryId to params
        evicted += key
        memoryHits.remove(key)
        diskHits.remove(key)
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T> post(
        baseUrl: String,
        token: String,
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): NetworkOutcome<T> {
        posts += entryId to params
        writeGate?.await()
        val index = taken.getOrDefault("post", 0)
        taken["post"] = index + 1
        return writes[minOf(index, writes.lastIndex)] as NetworkOutcome<T>
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T> get(
        baseUrl: String,
        token: String,
        ns: String,
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): NetworkOutcome<T> {
        calls += entryId to params
        if (entryId == "home") homeGate?.await()
        if (entryId == "collection") {
            val gate = collectionGates.removeFirstOrNull() ?: collectionGate
            gate?.await()
        }
        val queue = if (entryId == "home") home else collection
        val index = taken.getOrDefault(entryId, 0)
        taken[entryId] = index + 1
        return queue[minOf(index, queue.lastIndex)] as NetworkOutcome<T>
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CollectionsNavigationTest {

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeSession(private val session: ActiveSession?) : SessionRepository {
        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()
        override suspend fun currentSession(): ActiveSession? = session
        override suspend fun signIn(
            baseUrl: String,
            username: String,
            password: String,
            deviceName: String,
        ): SignInResult = throw NotImplementedError()

        override suspend fun signOut() = Unit
    }

    private val session = ActiveSession(
        connection = Connection(
            baseUrl = "https://jarvis.example.com",
            userId = "alex",
            displayName = "Alex",
            deviceId = "d_1",
        ),
        token = "tok",
    )

    @Suppress("UNCHECKED_CAST")
    private fun home(vararg names: String) = NetworkOutcome.Success(
        CollectionsHomeDto(
            names.mapIndexed { i, n -> CollectionSummaryDto(i + 1, n, false, 1, 1, "2026-10-04T22:05:40Z") },
        ),
    ) as NetworkOutcome<Any>

    @Suppress("UNCHECKED_CAST")
    private fun detail(name: String, vararg itemIds: Int) = NetworkOutcome.Success(
        CollectionDetailDto(
            CollectionHeaderDto(name = name),
            itemIds.map { CollectionItemDto(itemId = it, title = "item $it") },
        ),
    ) as NetworkOutcome<Any>

    private fun vm(client: RoutedClient) = CollectionsViewModel(FakeSession(session), client, ns = "collections")

    private fun gone() = NetworkOutcome.HttpFailure(404, ApiError("not_found", "No collection 1")) as NetworkOutcome<Any>

    @Test
    fun `opening a collection asks for it by id and shows the name home knew until it lands`() = runTest {
        val client = RoutedClient(mutableListOf(home("Shopping")), mutableListOf(detail("Shopping")))
        val model = vm(client)
        advanceUntilIdle()

        model.openCollection(1, "Shopping")
        assertEquals(OpenCollection(1, "Shopping", CollectionUiState.Loading), model.open.value)

        advanceUntilIdle()
        assertEquals("collection" to mapOf("collection_id" to "1"), client.calls.last())
        assertTrue(model.open.value?.state is CollectionUiState.Loaded)
    }

    @Test
    fun `coming back refreshes home without ever blanking it`() = runTest {
        val client = RoutedClient(
            home = mutableListOf(home("Shopping"), home("Shopping", "Wine")),
            collection = mutableListOf(detail("Shopping")),
        )
        val model = vm(client)
        advanceUntilIdle()
        model.openCollection(1, "Shopping")
        advanceUntilIdle()

        val seen = mutableListOf<CollectionsUiState>()
        model.closeCollection()
        seen += model.state.value
        advanceUntilIdle()
        seen += model.state.value

        // Home was loaded the moment we came back, and was never Loading in between.
        assertTrue(seen.all { it is CollectionsUiState.Loaded })
        assertEquals(2, (model.state.value as CollectionsUiState.Loaded).home.live.size)
        assertNull(model.open.value)
    }

    @Test
    fun `a refresh that fails keeps the list it had`() = runTest {
        val client = RoutedClient(
            home = mutableListOf(home("Shopping"), NetworkOutcome.Timeout),
            collection = mutableListOf(detail("Shopping")),
        )
        val model = vm(client)
        advanceUntilIdle()
        val before = model.state.value
        model.openCollection(1, "Shopping")
        advanceUntilIdle()

        model.closeCollection()
        advanceUntilIdle()

        assertEquals(before, model.state.value)
    }

    @Test
    fun `closing with nothing open changes nothing and asks for nothing`() = runTest {
        val client = RoutedClient(mutableListOf(home("Shopping")))
        val model = vm(client)
        advanceUntilIdle()
        val before = model.state.value

        model.closeCollection()
        advanceUntilIdle()

        assertNull(model.open.value)
        assertEquals(before, model.state.value)
        assertEquals(1, client.calls.size)
    }

    @Test
    fun `a collection deleted in chat is gone, and home is re-read`() = runTest {
        val client = RoutedClient(
            home = mutableListOf(home("Shopping", "Wine"), home("Wine")),
            collection = mutableListOf(gone()),
        )
        val model = vm(client)
        advanceUntilIdle()

        model.openCollection(1, "Shopping")
        advanceUntilIdle()

        assertEquals(CollectionUiState.Gone, model.open.value?.state)
        val live = (model.state.value as CollectionsUiState.Loaded).home.live
        assertEquals(listOf("Wine"), live.map { it.name })
    }

    @Test
    fun `retry asks again after silence and can recover`() = runTest {
        val client = RoutedClient(
            home = mutableListOf(home("Shopping")),
            collection = mutableListOf(NetworkOutcome.Timeout, detail("Shopping")),
        )
        val model = vm(client)
        advanceUntilIdle()
        model.openCollection(1, "Shopping")
        advanceUntilIdle()
        assertEquals(CollectionUiState.TimedOut, model.open.value?.state)

        model.retryCollection()
        advanceUntilIdle()

        assertTrue(model.open.value?.state is CollectionUiState.Loaded)
    }

    @Test
    fun `restore reopens a remembered collection once, and not when it is already open`() = runTest {
        val client = RoutedClient(mutableListOf(home("Shopping")), mutableListOf(detail("Shopping")))
        val model = vm(client)
        advanceUntilIdle()

        model.restore(7, null)
        advanceUntilIdle()
        model.restore(7, null)
        advanceUntilIdle()

        assertEquals(1, client.calls.count { it.first == "collection" })
        assertEquals(7, model.open.value?.id)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.opened(vararg itemIds: Int): CollectionsViewModel {
        val model = vm(
            RoutedClient(mutableListOf(home("Shopping")), mutableListOf(detail("Shopping", *itemIds))),
        )
        advanceUntilIdle()
        model.openCollection(1, "Shopping")
        advanceUntilIdle()
        return model
    }

    @Test
    fun `an item of the loaded collection opens its sheet, and closing leaves the collection`() = runTest {
        val model = opened(5, 6)

        model.openItem(6)
        assertEquals(6, model.open.value?.itemId)

        model.closeItem()
        assertNull(model.open.value?.itemId)
        assertEquals(1, model.open.value?.id)
    }

    @Test
    fun `an item the collection does not have opens nothing`() = runTest {
        val model = opened(5)

        model.openItem(99)

        assertNull(model.open.value?.itemId)
    }

    @Test
    fun `nothing opens before the collection has loaded`() = runTest {
        val client = RoutedClient(mutableListOf(home("Shopping")), mutableListOf(detail("Shopping", 5)))
        val model = vm(client)
        advanceUntilIdle()
        model.openCollection(1, "Shopping")

        model.openItem(5)

        assertNull(model.open.value?.itemId)
    }

    @Test
    fun `back closes the sheet first and the collection second`() = runTest {
        val model = opened(5)
        model.openItem(5)

        model.back()
        assertNull(model.open.value?.itemId)
        assertEquals(1, model.open.value?.id)

        model.back()
        assertNull(model.open.value)
    }

    @Test
    fun `back with nothing open changes nothing`() = runTest {
        val model = vm(RoutedClient(mutableListOf(home("Shopping"))))
        advanceUntilIdle()

        model.back()

        assertNull(model.open.value)
    }

    @Test
    fun `closing the collection takes its sheet with it`() = runTest {
        val model = opened(5)
        model.openItem(5)

        model.closeCollection()

        assertNull(model.open.value)
    }

    @Test
    fun `a restored sheet stays open when its item is still there`() = runTest {
        val model = vm(RoutedClient(mutableListOf(home("Shopping")), mutableListOf(detail("Shopping", 5, 6))))
        advanceUntilIdle()

        model.restore(1, 6)
        assertEquals(6, model.open.value?.itemId)
        advanceUntilIdle()

        assertEquals(6, model.open.value?.itemId)
    }

    @Test
    fun `a restored sheet closes when its item is gone from the answer`() = runTest {
        val model = vm(RoutedClient(mutableListOf(home("Shopping")), mutableListOf(detail("Shopping", 5))))
        advanceUntilIdle()

        model.restore(1, 99)
        advanceUntilIdle()

        assertNull(model.open.value?.itemId)
        assertTrue(model.open.value?.state is CollectionUiState.Loaded)
    }

    @Test
    fun `a sheet survives a failure so a retry can show it again`() = runTest {
        val client = RoutedClient(
            home = mutableListOf(home("Shopping")),
            collection = mutableListOf(NetworkOutcome.Timeout, detail("Shopping", 5)),
        )
        val model = vm(client)
        advanceUntilIdle()
        model.restore(1, 5)
        advanceUntilIdle()
        assertEquals(CollectionUiState.TimedOut, model.open.value?.state)
        assertEquals(5, model.open.value?.itemId)

        model.retryCollection()
        advanceUntilIdle()

        assertEquals(5, model.open.value?.itemId)
    }

    @Test
    fun `filters start empty and a section can be picked and dropped`() = runTest {
        val model = opened(5)

        assertEquals(CollectionFilters(), model.open.value?.filters)
        model.pickSection("Docs")
        assertEquals("Docs", model.open.value?.filters?.section)
        model.pickSection(null)
        assertNull(model.open.value?.filters?.section)
    }

    @Test
    fun `tags are toggled on and off, in the order they were chosen`() = runTest {
        val model = opened(5)

        model.toggleTag("b")
        model.toggleTag("a")
        assertEquals(listOf("b", "a"), model.open.value?.filters?.tags)

        model.toggleTag("b")
        assertEquals(listOf("a"), model.open.value?.filters?.tags)
    }

    @Test
    fun `clearing tags leaves the section, and clearing filters takes both`() = runTest {
        val model = opened(5)
        model.pickSection("Docs")
        model.toggleTag("a")

        model.clearTags()
        assertEquals(CollectionFilters(section = "Docs"), model.open.value?.filters)

        model.toggleTag("a")
        model.clearFilters()
        assertEquals(CollectionFilters(), model.open.value?.filters)
    }

    @Test
    fun `filters outlive a retry but not leaving the collection`() = runTest {
        val client = RoutedClient(
            home = mutableListOf(home("Shopping")),
            collection = mutableListOf(NetworkOutcome.Timeout, detail("Shopping", 5), NetworkOutcome.Timeout, detail("Shopping", 5)),
        )
        val model = vm(client)
        advanceUntilIdle()
        model.openCollection(1, "Shopping")
        advanceUntilIdle()
        assertEquals(CollectionUiState.TimedOut, model.open.value?.state)
        model.pickSection("Docs")
        model.toggleTag("a")

        model.retryCollection()
        advanceUntilIdle()
        assertTrue(model.open.value?.state is CollectionUiState.Loaded)
        assertEquals(CollectionFilters("Docs", listOf("a")), model.open.value?.filters)

        // Retrying while already loaded keeps both the loaded collection and chosen filters on failure.
        model.retryCollection()
        advanceUntilIdle()
        assertTrue(model.open.value?.state is CollectionUiState.Loaded)
        assertEquals(CollectionFilters("Docs", listOf("a")), model.open.value?.filters)

        model.closeCollection()
        model.openCollection(1, "Shopping")
        advanceUntilIdle()
        assertEquals(CollectionFilters(), model.open.value?.filters)
    }

    @Test
    fun `filters do nothing with no collection open`() = runTest {
        val model = vm(RoutedClient(mutableListOf(home("Shopping"))))
        advanceUntilIdle()

        model.pickSection("Docs")
        model.toggleTag("a")

        assertNull(model.open.value)
    }

}

@OptIn(ExperimentalCoroutinesApi::class)
class CollectionsWriteTest {

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeSession(private val session: ActiveSession?) : SessionRepository {
        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()
        override suspend fun currentSession(): ActiveSession? = session
        override suspend fun signIn(
            baseUrl: String,
            username: String,
            password: String,
            deviceName: String,
        ): SignInResult = throw NotImplementedError()

        override suspend fun signOut() = Unit
    }

    private val session = ActiveSession(
        connection = Connection(
            baseUrl = "https://jarvis.example.com",
            userId = "alex",
            displayName = "Alex",
            deviceId = "d_1",
        ),
        token = "tok",
    )

    private fun item(id: Int, status: String) = CollectionItemDto(
        itemId = id,
        title = "item $id",
        status = status,
        closed = status == "done",
    )

    @Suppress("UNCHECKED_CAST")
    private fun detail(archived: Boolean = false, vararg items: CollectionItemDto) = NetworkOutcome.Success(
        CollectionDetailDto(
            CollectionHeaderDto(
                name = "Packing",
                archived = archived,
                schema = CollectionSchemaDto(status = SchemaStatusDto(listOf("open", "done"), listOf("done"))),
            ),
            items.toList(),
        ),
    ) as NetworkOutcome<Any>

    @Suppress("UNCHECKED_CAST")
    private fun readingDetail(vararg items: CollectionItemDto) = NetworkOutcome.Success(
        CollectionDetailDto(
            CollectionHeaderDto(
                name = "Reading",
                schema = CollectionSchemaDto(status = SchemaStatusDto(listOf("unread", "read"), listOf("read"))),
            ),
            items.toList(),
        ),
    ) as NetworkOutcome<Any>

    private fun readItem(id: Int, status: String) =
        CollectionItemDto(itemId = id, title = "book $id", status = status, closed = status == "read")

    @Suppress("UNCHECKED_CAST")
    private fun home() = NetworkOutcome.Success(
        CollectionsHomeDto(listOf(CollectionSummaryDto(1, "Packing", false, 2, 2, "2026-10-04T22:05:40Z"))),
    ) as NetworkOutcome<Any>

    @Suppress("UNCHECKED_CAST")
    private fun updated(id: Int, status: String) =
        NetworkOutcome.Success(ItemResponseDto(item(id, status))) as NetworkOutcome<Any>

    private fun refused(code: String, message: String, status: Int = 422) =
        NetworkOutcome.HttpFailure(status, ApiError(code, message)) as NetworkOutcome<Any>

    private class Rig(val model: CollectionsViewModel, val client: RoutedClient)

    private fun TestScope.rig(
        collection: List<NetworkOutcome<Any>>,
        writes: List<NetworkOutcome<Any>>,
    ): Rig {
        val client = RoutedClient(mutableListOf(home()), collection.toMutableList(), writes.toMutableList())
        val model = CollectionsViewModel(FakeSession(session), client, ns = "collections")
        return Rig(model, client)
    }

    private suspend fun TestScope.opened(rig: Rig): Rig {
        advanceUntilIdle()
        rig.model.openCollection(1, "Packing")
        advanceUntilIdle()
        return rig
    }

    private fun Rig.statusOf(id: Int) =
        ((model.open.value?.state as CollectionUiState.Loaded).detail.items.first { it.itemId == id }).status

    @Test
    fun `a tick writes done with the changes encoded as one JSON string`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), detail(false, item(1, "done"))), listOf(updated(1, "done"))))

        r.model.toggleItem(1)
        advanceUntilIdle()

        val (entry, params) = r.client.posts.single()
        assertEquals("update_item", entry)
        assertEquals("1", params["item_id"])
        assertEquals("""{"status":"done"}""", params["changes"])
        assertEquals(setOf("item_id", "changes"), params.keys)
    }

    @Test
    fun `a write that lands re-reads the collection, defers home refresh until close, then says what happened with an undo`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), detail(false, item(1, "done"))), listOf(updated(1, "done"))))
        val homeBefore = r.client.calls.count { it.first == "home" }
        val messages = mutableListOf<WriteMessage>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.messages.collect { messages += it } }

        r.model.toggleItem(1)
        advanceUntilIdle()

        assertEquals("done", r.statusOf(1))
        assertEquals(2, r.client.calls.count { it.first == "collection" })
        assertEquals(homeBefore, r.client.calls.count { it.first == "home" })
        assertEquals(listOf(WriteMessage("Marked done", UndoStatus(1, "open"))), messages)
        assertEquals(emptyMap<Int, String>(), r.model.pending.value)

        r.model.closeCollection()
        advanceUntilIdle()
        assertEquals(homeBefore + 1, r.client.calls.count { it.first == "home" })
    }

    @Test
    fun `a tick on a two-state list that is not open and done writes its own states and names them`() = runTest {
        val r = opened(
            rig(
                listOf(readingDetail(readItem(1, "unread")), readingDetail(readItem(1, "read")), readingDetail(readItem(1, "unread"))),
                listOf(
                    NetworkOutcome.Success(ItemResponseDto(readItem(1, "read"))) as NetworkOutcome<Any>,
                    NetworkOutcome.Success(ItemResponseDto(readItem(1, "unread"))) as NetworkOutcome<Any>,
                ),
            ),
        )
        val messages = mutableListOf<WriteMessage>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.messages.collect { messages += it } }

        r.model.toggleItem(1)
        advanceUntilIdle()
        r.model.toggleItem(1)
        advanceUntilIdle()

        assertEquals(
            listOf("""{"status":"read"}""", """{"status":"unread"}"""),
            r.client.posts.map { it.second["changes"] },
        )
        assertEquals(listOf("Marked read", "Moved back to unread"), messages.map { it.text })
    }

    @Test
    fun `a tick does nothing in a list that is not two-state`() = runTest {
        // Three states, so there is no single place a tick could mean.
        val three = NetworkOutcome.Success(
            CollectionDetailDto(
                CollectionHeaderDto(
                    name = "Packing",
                    schema = CollectionSchemaDto(status = SchemaStatusDto(listOf("a", "b", "done"), listOf("done"))),
                ),
                listOf(CollectionItemDto(itemId = 1, title = "x", status = "a", closed = false)),
            ),
        ) as NetworkOutcome<Any>
        val r3 = opened(rig(listOf(three), listOf(updated(1, "done"))))

        r3.model.toggleItem(1)
        advanceUntilIdle()

        assertEquals(emptyList<Pair<String, Map<String, String>>>(), r3.client.posts)
    }

    @Test
    fun `ticking a done item reopens it`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "done")), detail(false, item(1, "open"))), listOf(updated(1, "open"))))
        val messages = mutableListOf<WriteMessage>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.messages.collect { messages += it } }

        r.model.toggleItem(1)
        advanceUntilIdle()

        assertEquals("""{"status":"open"}""", r.client.posts.single().second["changes"])
        assertEquals(listOf(WriteMessage("Moved back to open", UndoStatus(1, "done"))), messages)
    }

    @Test
    fun `a sheet button names the state the agent says the item is in`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), detail(false, item(1, "done"))), listOf(updated(1, "done"))))
        val messages = mutableListOf<WriteMessage>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.messages.collect { messages += it } }

        r.model.setStatus(1, "done")
        advanceUntilIdle()

        assertEquals(listOf(WriteMessage("Moved to Done", UndoStatus(1, "open"))), messages)
    }

    @Test
    fun `undo writes the previous status back and says nothing when it works`() = runTest {
        val r = opened(
            rig(
                listOf(detail(false, item(1, "open")), detail(false, item(1, "done")), detail(false, item(1, "open"))),
                listOf(updated(1, "done"), updated(1, "open")),
            ),
        )
        val messages = mutableListOf<WriteMessage>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.messages.collect { messages += it } }
        r.model.toggleItem(1)
        advanceUntilIdle()

        r.model.undo(messages.single().undo!!)
        advanceUntilIdle()

        assertEquals("""{"status":"open"}""", r.client.posts.last().second["changes"])
        assertEquals("open", r.statusOf(1))
        assertEquals(1, messages.size)
    }

    @Test
    fun `a write that is not answered leaves the list alone, clears the pending state and says why`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"))), listOf(NetworkOutcome.Timeout)))
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.errors.collect { errors += it } }

        r.model.toggleItem(1)
        assertEquals(mapOf(1 to "done"), r.model.pending.value)
        advanceUntilIdle()

        assertEquals("open", r.statusOf(1))
        assertEquals(emptyMap<Int, String>(), r.model.pending.value)
        assertEquals(emptyMap<Int, Boolean>(), r.model.lingering.value)
        assertEquals(listOf("Couldn't save — Jarvis didn't answer in time."), errors)
        assertEquals(1, r.client.calls.count { it.first == "collection" })
    }

    @Test
    fun `not_found refetches and says the item is gone`() = runTest {
        val r = opened(
            rig(
                listOf(detail(false, item(1, "open")), detail(false)),
                listOf(refused("not_found", "No item 1.", 404)),
            ),
        )
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.errors.collect { errors += it } }

        r.model.toggleItem(1)
        advanceUntilIdle()

        assertEquals(listOf("That item is gone."), errors)
        assertEquals(2, r.client.calls.count { it.first == "collection" })
        assertEquals(emptyList<CollectionItemDto>(), (r.model.open.value?.state as CollectionUiState.Loaded).detail.items)
    }

    @Test
    fun `invalid_request shows the agent's own words`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"))), listOf(refused("invalid_request", "`x` is not a status here."))))
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.errors.collect { errors += it } }

        r.model.toggleItem(1)
        advanceUntilIdle()

        assertEquals(listOf("`x` is not a status here."), errors)
    }

    @Test
    fun `anything else is a generic couldn't save with its reason`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"))), listOf(NetworkOutcome.Offline)))
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.errors.collect { errors += it } }

        r.model.toggleItem(1)
        advanceUntilIdle()

        assertEquals(listOf("Couldn't save — You are offline."), errors)
    }

    @Test
    fun `a tap while that item has a write in flight is ignored, not queued`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), detail(false, item(1, "done"))), listOf(updated(1, "done"))))
        r.client.writeGate = kotlinx.coroutines.CompletableDeferred()

        r.model.toggleItem(1)
        runCurrent()
        r.model.toggleItem(1)
        r.model.setStatus(1, "open")
        runCurrent()

        assertEquals(1, r.client.posts.size)
        r.client.writeGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, r.client.posts.size)
    }

    @Test
    fun `different items write independently`() = runTest {
        val r = opened(
            rig(
                listOf(detail(false, item(1, "open"), item(2, "open")), detail(false, item(1, "done"), item(2, "done"))),
                listOf(updated(1, "done"), updated(2, "done")),
            ),
        )
        r.client.writeGate = kotlinx.coroutines.CompletableDeferred()

        r.model.toggleItem(1)
        r.model.toggleItem(2)
        runCurrent()

        assertEquals(setOf(1, 2), r.model.pending.value.keys)
        assertEquals(2, r.client.posts.size)
        r.client.writeGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(emptyMap<Int, String>(), r.model.pending.value)
    }

    @Test
    fun `a tick lingers for 1300 ms in the tab it left, then lets go`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), detail(false, item(1, "done"))), listOf(updated(1, "done"))))

        r.model.toggleItem(1)
        runCurrent()
        assertEquals(mapOf(1 to false), r.model.lingering.value)

        advanceTimeBy(CollectionsViewModel.LINGER_MILLIS - 1)
        runCurrent()
        assertEquals(mapOf(1 to false), r.model.lingering.value)

        advanceTimeBy(2)
        runCurrent()
        assertEquals(emptyMap<Int, Boolean>(), r.model.lingering.value)
    }

    @Test
    fun `a sheet write does not linger`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), detail(false, item(1, "done"))), listOf(updated(1, "done"))))

        r.model.setStatus(1, "done")
        runCurrent()

        assertEquals(emptyMap<Int, Boolean>(), r.model.lingering.value)
    }

    @Test
    fun `an archived collection takes no write`() = runTest {
        val r = opened(rig(listOf(detail(true, item(1, "open"))), listOf(updated(1, "done"))))

        r.model.toggleItem(1)
        r.model.setStatus(1, "done")
        advanceUntilIdle()

        assertEquals(emptyList<Pair<String, Map<String, String>>>(), r.client.posts)
    }

    @Test
    fun `asking for the status an item already has writes nothing`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"))), listOf(updated(1, "open"))))

        r.model.setStatus(1, "open")
        advanceUntilIdle()

        assertEquals(emptyList<Pair<String, Map<String, String>>>(), r.client.posts)
    }

    @Test
    fun `a write for an item the list does not have writes nothing`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"))), listOf(updated(1, "done"))))

        r.model.toggleItem(99)
        advanceUntilIdle()

        assertEquals(emptyList<Pair<String, Map<String, String>>>(), r.client.posts)
    }

    @Test
    fun `the re-read after a write never blanks the collection`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), detail(false, item(1, "done"))), listOf(updated(1, "done"))))
        val seen = mutableListOf<CollectionUiState?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.open.collect { seen += it?.state } }

        r.model.toggleItem(1)
        advanceUntilIdle()

        assertEquals(true, seen.all { it is CollectionUiState.Loaded })
    }

    @Test
    fun `a landed write whose re-read fails stays drawn as written`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), NetworkOutcome.Timeout), listOf(updated(1, "done"))))

        r.model.toggleItem(1)
        advanceUntilIdle()

        // The list still says open, because the re-read failed; the overlay is what says done.
        assertEquals("open", r.statusOf(1))
        assertEquals(mapOf(1 to "done"), r.model.pending.value)
        assertEquals(emptySet<Int>(), r.model.writing.value)
        assertEquals(true, r.model.open.value?.state is CollectionUiState.Loaded)
    }

    @Test
    fun `the overlay of a landed write clears when a later re-read succeeds, with the row correct`() = runTest {
        val r = opened(
            rig(
                listOf(detail(false, item(1, "open"), item(2, "open")), NetworkOutcome.Timeout, detail(false, item(1, "done"), item(2, "done"))),
                listOf(updated(1, "done"), updated(2, "done")),
            ),
        )
        r.model.toggleItem(1)
        advanceUntilIdle()
        assertEquals(mapOf(1 to "done"), r.model.pending.value)

        r.model.toggleItem(2)
        advanceUntilIdle()

        assertEquals(emptyMap<Int, String>(), r.model.pending.value)
        assertEquals("done", r.statusOf(1))
        assertEquals("done", r.statusOf(2))
    }

    @Test
    fun `a landed write's overlay does not outlive the collection`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), NetworkOutcome.Timeout), listOf(updated(1, "done"))))
        r.model.toggleItem(1)
        advanceUntilIdle()
        assertEquals(mapOf(1 to "done"), r.model.pending.value)

        r.model.closeCollection()

        assertEquals(emptyMap<Int, String>(), r.model.pending.value)
    }

    @Test
    fun `a landed write waiting for its re-read takes the next tap from what is drawn`() = runTest {
        val r = opened(
            rig(
                listOf(detail(false, item(1, "open")), NetworkOutcome.Timeout, detail(false, item(1, "open"))),
                listOf(updated(1, "done"), updated(1, "open")),
            ),
        )
        r.model.toggleItem(1)
        advanceUntilIdle()

        // Drawn as done, so this tap reopens it rather than closing it a second time.
        r.model.toggleItem(1)
        advanceUntilIdle()

        assertEquals(listOf("""{"status":"done"}""", """{"status":"open"}"""), r.client.posts.map { it.second["changes"] })
    }

    @Test
    fun `a failed second write puts back the landed first write's overlay, not nothing`() = runTest {
        val r = opened(
            rig(
                listOf(detail(false, item(1, "open")), NetworkOutcome.Timeout),
                listOf(updated(1, "done"), NetworkOutcome.Offline),
            ),
        )
        r.model.toggleItem(1)
        advanceUntilIdle()
        assertEquals(mapOf(1 to "done"), r.model.pending.value)

        // Drawn as done, so this tap asks to reopen it — and fails.
        r.model.toggleItem(1)
        advanceUntilIdle()

        assertEquals(mapOf(1 to "done"), r.model.pending.value)
        assertEquals(emptySet<Int>(), r.model.writing.value)
    }

    @Test
    fun `a failed write drops its overlay at once and the list was never touched`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"))), listOf(NetworkOutcome.Offline)))

        r.model.toggleItem(1)
        advanceUntilIdle()

        assertEquals(emptyMap<Int, String>(), r.model.pending.value)
        assertEquals("open", r.statusOf(1))
    }

    @Test
    fun `undo posts from what the toast captured even when nothing is open`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"))), listOf(updated(7, "open"))))
        r.model.closeCollection()

        r.model.undo(UndoStatus(7, "open"))
        advanceUntilIdle()

        assertEquals("""{"status":"open"}""", r.client.posts.single().second["changes"])
        assertEquals("7", r.client.posts.single().second["item_id"])
    }

    @Test
    fun `undo posts for an item the loaded list no longer has, and says so when it is gone`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), detail(false, item(1, "open"))), listOf(refused("not_found", "No item 9.", 404))))
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.errors.collect { errors += it } }

        r.model.undo(UndoStatus(9, "open"))
        advanceUntilIdle()

        assertEquals(1, r.client.posts.size)
        assertEquals(listOf("That item is gone."), errors)
        assertEquals(emptyMap<Int, String>(), r.model.pending.value)
    }

    @Test
    fun `undo is ignored while its item has a write in flight`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), detail(false, item(1, "done"))), listOf(updated(1, "done"))))
        r.client.writeGate = kotlinx.coroutines.CompletableDeferred()
        r.model.toggleItem(1)
        runCurrent()

        r.model.undo(UndoStatus(1, "open"))
        runCurrent()

        assertEquals(1, r.client.posts.size)
        r.client.writeGate!!.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun `undo works from the overlay too, and puts the item back in the list`() = runTest {
        val r = opened(
            rig(
                listOf(detail(false, item(1, "open")), detail(false, item(1, "done")), detail(false, item(1, "open"))),
                listOf(updated(1, "done"), updated(1, "open")),
            ),
        )
        r.model.toggleItem(1)
        advanceUntilIdle()

        r.model.undo(UndoStatus(1, "open"))
        assertEquals(mapOf(1 to "open"), r.model.pending.value)
        advanceUntilIdle()

        assertEquals("open", r.statusOf(1))
        assertEquals(emptyMap<Int, String>(), r.model.pending.value)
    }

    @Test
    fun `the sheet stays open across a write when its item is still in the re-read`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), detail(false, item(1, "done"))), listOf(updated(1, "done"))))
        r.model.openItem(1)

        r.model.setStatus(1, "done")
        advanceUntilIdle()

        assertEquals(1, r.model.open.value?.itemId)
        assertEquals("done", r.statusOf(1))
    }

    @Test
    fun `the sheet closes when its item is gone from the re-read after a write`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"), item(2, "open")), detail(false, item(2, "open"))), listOf(updated(1, "done"))))
        r.model.openItem(1)

        r.model.setStatus(1, "done")
        advanceUntilIdle()

        assertNull(r.model.open.value?.itemId)
    }

    // ---- adding

    @Suppress("UNCHECKED_CAST")
    private fun sectioned(sections: Boolean, archived: Boolean = false, vararg items: CollectionItemDto) =
        NetworkOutcome.Success(
            CollectionDetailDto(
                CollectionHeaderDto(
                    name = "Packing",
                    archived = archived,
                    schema = CollectionSchemaDto(
                        status = SchemaStatusDto(listOf("open", "done"), listOf("done")),
                        sections = sections,
                    ),
                ),
                items.toList(),
            ),
        ) as NetworkOutcome<Any>

    private fun sectionItem(id: Int, section: String?) =
        CollectionItemDto(itemId = id, title = "item $id", section = section, status = "open", closed = false)

    private fun Rig.params() = client.posts.map { it.second }

    @Test
    fun `an add sends the trimmed title and no section when none is picked`() = runTest {
        val r = opened(rig(listOf(sectioned(true, false, sectionItem(1, "Docs")), sectioned(true)), listOf(updated(9, "open"))))

        r.model.addItem("  Passport  ", null)
        advanceUntilIdle()

        val (entry, params) = r.client.posts.single()
        assertEquals("quick_add", entry)
        assertEquals(mapOf("collection_id" to "1", "title" to "Passport"), params)
    }

    @Test
    fun `a picked section is sent in a sectioned collection`() = runTest {
        val r = opened(rig(listOf(sectioned(true, false, sectionItem(1, "Docs")), sectioned(true)), listOf(updated(9, "open"))))

        r.model.addItem("Passport", "Docs")
        advanceUntilIdle()

        assertEquals("Docs", r.params().single()["section"])
    }

    @Test
    fun `a section is never sent for a collection without sections`() = runTest {
        val r = opened(rig(listOf(sectioned(false, false, sectionItem(1, null)), sectioned(false)), listOf(updated(9, "open"))))

        r.model.addItem("Passport", "Docs")
        advanceUntilIdle()

        assertEquals(setOf("collection_id", "title"), r.params().single().keys)
    }

    @Test
    fun `a blank title, an archived collection and nothing open send nothing`() = runTest {
        val live = opened(rig(listOf(sectioned(false, false, sectionItem(1, null))), listOf(updated(9, "open"))))
        live.model.addItem("   ", null)
        live.model.addItem("", null)
        advanceUntilIdle()
        assertEquals(emptyList<Pair<String, Map<String, String>>>(), live.client.posts)

        val archived = opened(rig(listOf(sectioned(false, true, sectionItem(1, null))), listOf(updated(9, "open"))))
        archived.model.addItem("x", null)
        advanceUntilIdle()
        assertEquals(emptyList<Pair<String, Map<String, String>>>(), archived.client.posts)

        live.model.closeCollection()
        live.model.addItem("x", null)
        advanceUntilIdle()
        assertEquals(emptyList<Pair<String, Map<String, String>>>(), live.client.posts)
    }

    @Test
    fun `a second add while one is in flight is ignored, then the next works`() = runTest {
        val r = opened(rig(listOf(sectioned(false, false, sectionItem(1, null)), sectioned(false)), listOf(updated(9, "open"), updated(10, "open"))))
        r.client.writeGate = kotlinx.coroutines.CompletableDeferred()

        r.model.addItem("one", null)
        runCurrent()
        assertEquals(true, r.model.adding.value)
        r.model.addItem("two", null)
        r.model.addItem("one", null)
        runCurrent()
        assertEquals(1, r.client.posts.size)

        r.client.writeGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(false, r.model.adding.value)
        r.model.addItem("two", null)
        advanceUntilIdle()
        assertEquals(2, r.client.posts.size)
    }

    @Test
    fun `a success re-reads the collection, defers home refresh until close, says where it went and announces the new item`() = runTest {
        val r = opened(
            rig(
                listOf(sectioned(true, false, sectionItem(1, "Docs")), sectioned(true, false, sectionItem(1, "Docs"), sectionItem(9, "Docs"))),
                listOf(updated(9, "open")),
            ),
        )
        val messages = mutableListOf<WriteMessage>()
        val added = mutableListOf<AddedItem>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.messages.collect { messages += it } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.added.collect { added += it } }
        val homeBefore = r.client.calls.count { it.first == "home" }

        r.model.addItem("Passport", "Docs")
        advanceUntilIdle()

        assertEquals(listOf(AddedItem(9, collectionId = 1, listRefreshed = true)), added)
        assertEquals(listOf(WriteMessage("Added to Docs")), messages)
        assertEquals(2, r.client.calls.count { it.first == "collection" })
        assertEquals(homeBefore, r.client.calls.count { it.first == "home" })
        assertEquals(false, r.model.adding.value)
        assertEquals(true, (r.model.open.value?.state as CollectionUiState.Loaded).detail.items.any { it.itemId == 9 })

        r.model.closeCollection()
        advanceUntilIdle()
        assertEquals(homeBefore + 1, r.client.calls.count { it.first == "home" })
    }

    @Test
    fun `an add with no section says it went to the collection, with no undo`() = runTest {
        val r = opened(rig(listOf(sectioned(false, false, sectionItem(1, null)), sectioned(false)), listOf(updated(9, "open"))))
        val messages = mutableListOf<WriteMessage>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.messages.collect { messages += it } }

        r.model.addItem("x", null)
        advanceUntilIdle()

        assertEquals(listOf(WriteMessage("Added to Packing", undo = null)), messages)
    }

    @Test
    fun `a success takes off the filters the new item would not pass`() = runTest {
        val r = opened(rig(listOf(sectioned(true, false, sectionItem(1, "Docs")), sectioned(true)), listOf(updated(9, "open"))))
        r.model.pickSection("Clothes")
        r.model.toggleTag("a")

        r.model.addItem("Umbrella", "Docs")
        advanceUntilIdle()

        assertEquals(CollectionFilters(), r.model.open.value?.filters)
    }

    @Test
    fun `a section filter the new item matches is kept, and tags always go`() = runTest {
        val r = opened(rig(listOf(sectioned(true, false, sectionItem(1, "Docs")), sectioned(true)), listOf(updated(9, "open"))))
        r.model.pickSection("Docs")
        r.model.toggleTag("a")

        r.model.addItem("Umbrella", "Docs")
        advanceUntilIdle()

        assertEquals(CollectionFilters(section = "Docs"), r.model.open.value?.filters)
    }

    @Test
    fun `an add with no section keeps a No section filter only`() = runTest {
        val r = opened(rig(listOf(sectioned(true, false, sectionItem(1, null)), sectioned(true)), listOf(updated(9, "open"))))
        r.model.pickSection(NO_SECTION_KEY)

        r.model.addItem("x", null)
        advanceUntilIdle()

        assertEquals(CollectionFilters(section = NO_SECTION_KEY), r.model.open.value?.filters)
    }

    @Test
    fun `a refused add shows the agent's words and announces nothing, so the draft stays`() = runTest {
        val r = opened(rig(listOf(sectioned(true, false, sectionItem(1, "Docs"))), listOf(refused("invalid_request", "`title` is required."))))
        val errors = mutableListOf<String>()
        val added = mutableListOf<AddedItem>()
        val messages = mutableListOf<WriteMessage>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.errors.collect { errors += it } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.added.collect { added += it } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.messages.collect { messages += it } }

        r.model.addItem("x", null)
        advanceUntilIdle()

        assertEquals(listOf("`title` is required."), errors)
        assertEquals(emptyList<AddedItem>(), added)
        assertEquals(emptyList<WriteMessage>(), messages)
        assertEquals(false, r.model.adding.value)
    }

    @Test
    fun `an add to a collection that is gone re-reads it and says the collection is gone`() = runTest {
        val r = opened(
            rig(
                listOf(sectioned(true, false, sectionItem(1, "Docs")), NetworkOutcome.HttpFailure(404, ApiError("not_found", "No collection 1.")) as NetworkOutcome<Any>),
                listOf(refused("not_found", "No collection 1.", 404)),
            ),
        )
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.errors.collect { errors += it } }

        r.model.addItem("x", null)
        advanceUntilIdle()

        assertEquals(listOf("That collection is gone."), errors)
        assertEquals(CollectionUiState.Gone, r.model.open.value?.state)
    }

    @Test
    fun `any other failure is a generic couldn't save with its reason, and the add can be tried again`() = runTest {
        val r = opened(rig(listOf(sectioned(false, false, sectionItem(1, null)), sectioned(false)), listOf(NetworkOutcome.Offline, updated(9, "open"))))
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.errors.collect { errors += it } }

        r.model.addItem("x", null)
        advanceUntilIdle()
        assertEquals(listOf("Couldn't save — You are offline."), errors)

        r.model.addItem("x", null)
        advanceUntilIdle()
        assertEquals(2, r.client.posts.size)
    }

    @Test
    fun `a landed add whose re-read fails twice still clears the draft and says so plainly, with no flash`() = runTest {
        val r = opened(rig(listOf(sectioned(true, false, sectionItem(1, "Docs")), NetworkOutcome.Timeout), listOf(updated(9, "open"))))
        r.model.pickSection("Docs")
        r.model.toggleTag("a")
        val messages = mutableListOf<WriteMessage>()
        val added = mutableListOf<AddedItem>()
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.messages.collect { messages += it } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.added.collect { added += it } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.errors.collect { errors += it } }

        r.model.addItem("Passport", "Docs")
        advanceUntilIdle()

        // One re-read after the add, and one retry.
        assertEquals(3, r.client.calls.count { it.first == "collection" })
        assertEquals(listOf(AddedItem(9, 1, listRefreshed = false)), added)
        assertEquals(listOf(WriteMessage("Added to Docs — couldn't refresh the list")), messages)
        assertEquals(emptyList<String>(), errors)
        // The list was not refreshed, so the filters are left as they were.
        assertEquals(CollectionFilters("Docs", listOf("a")), r.model.open.value?.filters)
        assertEquals(false, r.model.adding.value)
    }

    @Test
    fun `a re-read that fails once is retried, and then the add reads as an ordinary success`() = runTest {
        val r = opened(
            rig(
                listOf(sectioned(false, false, sectionItem(1, null)), NetworkOutcome.Timeout, sectioned(false, false, sectionItem(1, null), sectionItem(9, null))),
                listOf(updated(9, "open")),
            ),
        )
        val messages = mutableListOf<WriteMessage>()
        val added = mutableListOf<AddedItem>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.messages.collect { messages += it } }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.added.collect { added += it } }

        r.model.addItem("x", null)
        advanceUntilIdle()

        assertEquals(3, r.client.calls.count { it.first == "collection" })
        assertEquals(listOf(AddedItem(9, 1, listRefreshed = true)), added)
        assertEquals(listOf(WriteMessage("Added to Packing")), messages)
        assertEquals(true, (r.model.open.value?.state as CollectionUiState.Loaded).detail.items.any { it.itemId == 9 })
    }

    @Test
    fun `the section and the collection are named exactly as the agent has them`() = runTest {
        val r = opened(rig(listOf(sectioned(true, false, sectionItem(1, "iOS")), sectioned(true)), listOf(updated(9, "open"))))
        val messages = mutableListOf<WriteMessage>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.messages.collect { messages += it } }

        r.model.addItem("x", "iOS")
        advanceUntilIdle()

        assertEquals(listOf(WriteMessage("Added to iOS")), messages)
    }

    @Test
    fun `an add that landed after the collection was left is not for the next one`() {
        val event = AddedItem(itemId = 9, collectionId = 1, listRefreshed = true)

        assertEquals(true, addedAppliesTo(event, openCollectionId = 1))
        assertEquals(false, addedAppliesTo(event, openCollectionId = 2))
    }

    // ---- deleting

    @Suppress("UNCHECKED_CAST")
    private fun deleted(id: Int) = NetworkOutcome.Success(ItemDeletedDto(id)) as NetworkOutcome<Any>

    private fun Rig.openSheet(itemId: Int) {
        model.openItem(itemId)
    }

    @Test
    fun `delete asks first, keep goes back, and nothing is sent`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"))), listOf(deleted(1))))
        r.openSheet(1)

        r.model.askDelete()
        assertEquals(true, r.model.open.value?.confirmingDelete)
        r.model.keepItem()

        assertEquals(false, r.model.open.value?.confirmingDelete)
        assertEquals(1, r.model.open.value?.itemId)
        assertEquals(emptyList<Pair<String, Map<String, String>>>(), r.client.posts)
    }

    @Test
    fun `closing the sheet or opening another item resets the confirmation`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"), item(2, "open"))), listOf(deleted(1))))
        r.openSheet(1)
        r.model.askDelete()

        r.model.closeItem()
        assertEquals(false, r.model.open.value?.confirmingDelete)

        r.openSheet(1)
        r.model.askDelete()
        r.model.openItem(2)
        assertEquals(false, r.model.open.value?.confirmingDelete)
        assertEquals(2, r.model.open.value?.itemId)
    }

    @Test
    fun `back from the confirmation closes the sheet and the confirmation with it`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"))), listOf(deleted(1))))
        r.openSheet(1)
        r.model.askDelete()

        r.model.back()

        assertNull(r.model.open.value?.itemId)
        assertEquals(false, r.model.open.value?.confirmingDelete)
    }

    @Test
    fun `there is nothing to ask about with no sheet open, in an archived collection, or without the confirmation`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"))), listOf(deleted(1))))
        r.model.askDelete()
        assertEquals(false, r.model.open.value?.confirmingDelete)
        r.openSheet(1)
        r.model.confirmDelete()
        advanceUntilIdle()
        assertEquals(emptyList<Pair<String, Map<String, String>>>(), r.client.posts)

        val archived = opened(rig(listOf(detail(true, item(1, "open"))), listOf(deleted(1))))
        archived.model.openItem(1)
        archived.model.askDelete()
        assertEquals(false, archived.model.open.value?.confirmingDelete)
    }

    @Test
    fun `a confirmed delete sends only the item id`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), detail(false)), listOf(deleted(1))))
        r.openSheet(1)
        r.model.askDelete()

        r.model.confirmDelete()
        advanceUntilIdle()

        val (entry, params) = r.client.posts.single()
        assertEquals("delete_item", entry)
        assertEquals(mapOf("item_id" to "1"), params)
    }

    @Test
    fun `a success closes the sheet, re-reads, defers home refresh until close, says what went, offers no undo and hides nothing afterwards`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"), item(2, "open")), detail(false, item(2, "open"))), listOf(deleted(1))))
        val messages = mutableListOf<WriteMessage>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.messages.collect { messages += it } }
        val homeBefore = r.client.calls.count { it.first == "home" }
        r.openSheet(1)
        r.model.askDelete()

        r.model.confirmDelete()
        advanceUntilIdle()

        assertNull(r.model.open.value?.itemId)
        assertEquals(false, r.model.open.value?.confirmingDelete)
        assertEquals(listOf(WriteMessage("Deleted “item 1”", undo = null)), messages)
        assertEquals(2, r.client.calls.count { it.first == "collection" })
        assertEquals(homeBefore, r.client.calls.count { it.first == "home" })
        assertEquals(listOf(2), (r.model.open.value?.state as CollectionUiState.Loaded).detail.items.map { it.itemId })
        assertEquals(emptySet<Int>(), r.model.gone.value)
        assertEquals(emptySet<Int>(), r.model.deleting.value)

        r.model.closeCollection()
        advanceUntilIdle()
        assertEquals(homeBefore + 1, r.client.calls.count { it.first == "home" })
    }

    @Test
    fun `a landed delete whose re-read fails is hidden until a fresh answer, then the overlay goes`() = runTest {
        val r = opened(
            rig(
                listOf(detail(false, item(1, "open"), item(2, "open")), NetworkOutcome.Timeout, detail(false, item(2, "done"))),
                listOf(deleted(1), updated(2, "done")),
            ),
        )
        r.openSheet(1)
        r.model.askDelete()
        r.model.confirmDelete()
        advanceUntilIdle()

        // The list still says item 1 exists; the overlay is what leaves it out.
        assertEquals(true, (r.model.open.value?.state as CollectionUiState.Loaded).detail.items.any { it.itemId == 1 })
        assertEquals(setOf(1), r.model.gone.value)

        r.model.toggleItem(2)
        advanceUntilIdle()

        assertEquals(emptySet<Int>(), r.model.gone.value)
    }

    @Test
    fun `leaving the collection drops the overlay`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), NetworkOutcome.Timeout), listOf(deleted(1))))
        r.openSheet(1)
        r.model.askDelete()
        r.model.confirmDelete()
        advanceUntilIdle()
        assertEquals(setOf(1), r.model.gone.value)

        r.model.closeCollection()

        assertEquals(emptySet<Int>(), r.model.gone.value)
    }

    @Test
    fun `a failed delete hides nothing and says why, with the sheet open and the confirmation reset`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"))), listOf(NetworkOutcome.Offline)))
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.errors.collect { errors += it } }
        r.openSheet(1)
        r.model.askDelete()

        r.model.confirmDelete()
        advanceUntilIdle()

        assertEquals(listOf("Couldn't delete — You are offline."), errors)
        assertEquals(emptySet<Int>(), r.model.gone.value)
        assertEquals(1, r.model.open.value?.itemId)
        assertEquals(false, r.model.open.value?.confirmingDelete)
        assertEquals(emptySet<Int>(), r.model.deleting.value)
    }

    @Test
    fun `a refused delete shows the agent's sentence and keeps the sheet`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open"))), listOf(refused("invalid_request", "`Packing` is archived."))))
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.errors.collect { errors += it } }
        r.openSheet(1)
        r.model.askDelete()

        r.model.confirmDelete()
        advanceUntilIdle()

        assertEquals(listOf("`Packing` is archived."), errors)
        assertEquals(1, r.model.open.value?.itemId)
        assertEquals(false, r.model.open.value?.confirmingDelete)
    }

    @Test
    fun `an item already deleted elsewhere is treated as gone, closed, hidden and re-read`() = runTest {
        val r = opened(
            rig(
                listOf(detail(false, item(1, "open"), item(2, "open")), detail(false, item(2, "open"))),
                listOf(refused("not_found", "No item 1.", 404)),
            ),
        )
        val errors = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { r.model.errors.collect { errors += it } }
        r.openSheet(1)
        r.model.askDelete()

        r.model.confirmDelete()
        advanceUntilIdle()

        assertEquals(listOf("That item was already deleted."), errors)
        assertNull(r.model.open.value?.itemId)
        assertEquals(2, r.client.calls.count { it.first == "collection" })
    }

    @Test
    fun `a second delete while one is in flight is ignored, and the buttons read as busy`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), detail(false)), listOf(deleted(1))))
        r.openSheet(1)
        r.model.askDelete()
        r.client.writeGate = kotlinx.coroutines.CompletableDeferred()

        r.model.confirmDelete()
        runCurrent()
        assertEquals(setOf(1), r.model.deleting.value)
        r.model.confirmDelete()
        r.model.askDelete()
        runCurrent()

        assertEquals(1, r.client.posts.size)
        r.client.writeGate!!.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun `a delete in flight blocks status writes on that item`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), detail(false)), listOf(deleted(1), updated(1, "done"))))
        r.openSheet(1)
        r.model.askDelete()
        r.client.writeGate = kotlinx.coroutines.CompletableDeferred()
        r.model.confirmDelete()
        runCurrent()

        r.model.toggleItem(1)
        r.model.setStatus(1, "done")
        runCurrent()

        assertEquals(listOf("delete_item"), r.client.posts.map { it.first })
        r.client.writeGate!!.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun `a status write in flight blocks the delete question and a confirmed delete`() = runTest {
        val r = opened(rig(listOf(detail(false, item(1, "open")), detail(false, item(1, "done"))), listOf(updated(1, "done"), deleted(1))))
        r.openSheet(1)
        r.model.askDelete()
        r.client.writeGate = kotlinx.coroutines.CompletableDeferred()
        r.model.toggleItem(1)
        runCurrent()

        r.model.confirmDelete()
        r.model.keepItem()
        r.model.askDelete()
        runCurrent()

        assertEquals(listOf("update_item"), r.client.posts.map { it.first })
        assertEquals(false, r.model.open.value?.confirmingDelete)
        r.client.writeGate!!.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun `a stale re-read that started before a delete landed does not bring the item back`() = runTest {
        val r = opened(
            rig(
                listOf(
                    detail(false, item(1, "open"), item(2, "open")),
                    detail(false, item(1, "open"), item(2, "done")),
                    NetworkOutcome.Timeout,
                ),
                listOf(updated(2, "done"), deleted(1)),
            ),
        )
        r.client.collectionGate = kotlinx.coroutines.CompletableDeferred()
        // Item 2's write lands and its re-read starts, held in flight.
        r.model.toggleItem(2)
        runCurrent()
        // Item 1 is deleted while that read is still out; its own re-read is held too.
        r.model.openItem(1)
        r.model.askDelete()
        r.model.confirmDelete()
        runCurrent()

        r.client.collectionGate!!.complete(Unit)
        advanceUntilIdle()

        // The first read still lists item 1, and the second failed: only the overlay hides it.
        assertEquals(true, (r.model.open.value?.state as CollectionUiState.Loaded).detail.items.any { it.itemId == 1 })
        assertEquals(setOf(1), r.model.gone.value)
    }

    @Test
    fun `a stale re-read does not clear the overlay of a status write that landed after it started`() = runTest {
        val r = opened(
            rig(
                listOf(
                    detail(false, item(1, "open"), item(2, "open")),
                    detail(false, item(1, "done"), item(2, "open")),
                    NetworkOutcome.Timeout,
                ),
                listOf(updated(1, "done"), updated(2, "done")),
            ),
        )
        r.client.collectionGate = kotlinx.coroutines.CompletableDeferred()
        r.model.toggleItem(1)
        runCurrent()
        r.model.toggleItem(2)
        runCurrent()

        r.client.collectionGate!!.complete(Unit)
        advanceUntilIdle()

        // Item 1's write landed before the first read began, so that answer covers it; item 2's
        // landed after, and the first read still says open.
        assertEquals(mapOf(2 to "done"), r.model.pending.value)
        assertEquals("open", r.statusOf(2))
    }

    @Test
    fun `a re-read that starts after the landing does clear the overlay`() = runTest {
        val r = opened(
            rig(
                listOf(detail(false, item(1, "open")), detail(false, item(1, "done"))),
                listOf(updated(1, "done")),
            ),
        )

        r.model.toggleItem(1)
        advanceUntilIdle()

        assertEquals(emptyMap<Int, String>(), r.model.pending.value)
        assertEquals("done", r.statusOf(1))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CollectionsSwrTest {

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeSession(private val session: ActiveSession?) : SessionRepository {
        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()
        override suspend fun currentSession(): ActiveSession? = session
        override suspend fun signIn(
            baseUrl: String,
            username: String,
            password: String,
            deviceName: String,
        ): SignInResult = throw NotImplementedError()

        override suspend fun signOut() = Unit
    }

    private val session = ActiveSession(
        connection = Connection(
            baseUrl = "https://jarvis.example.com",
            userId = "alex",
            displayName = "Alex",
            deviceId = "d_1",
        ),
        token = "tok",
    )

    private val fixedNow: Instant = Instant.parse("2026-08-06T12:00:00Z")

    private fun homeDto(vararg names: String) = CollectionsHomeDto(
        names.mapIndexed { i, n -> CollectionSummaryDto(i + 1, n, false, 1, 1, "2026-10-04T22:05:40Z") },
    )

    @Suppress("UNCHECKED_CAST")
    private fun homeOutcome(vararg names: String) =
        NetworkOutcome.Success(homeDto(*names)) as NetworkOutcome<Any>

    private fun item(id: Int, status: String) = CollectionItemDto(
        itemId = id,
        title = "item $id",
        status = status,
        closed = status == "done",
    )

    private fun detailDto(name: String, vararg items: CollectionItemDto) = CollectionDetailDto(
        CollectionHeaderDto(
            name = name,
            schema = CollectionSchemaDto(status = SchemaStatusDto(listOf("open", "done"), listOf("done"))),
        ),
        items.toList(),
    )

    @Suppress("UNCHECKED_CAST")
    private fun detailOutcome(name: String, vararg items: CollectionItemDto) =
        NetworkOutcome.Success(detailDto(name, *items)) as NetworkOutcome<Any>

    @Suppress("UNCHECKED_CAST")
    private fun updated(id: Int, status: String) =
        NetworkOutcome.Success(ItemResponseDto(item(id, status))) as NetworkOutcome<Any>

    @Suppress("UNCHECKED_CAST")
    private fun deleted(id: Int) =
        NetworkOutcome.Success(ItemDeletedDto(id)) as NetworkOutcome<Any>

    @Suppress("UNCHECKED_CAST")
    private fun notFound(message: String) =
        NetworkOutcome.HttpFailure(404, ApiError("not_found", message)) as NetworkOutcome<Any>

    private fun vm(client: RoutedClient, repo: SessionRepository = FakeSession(session)) =
        CollectionsViewModel(repo, client, ns = "collections", now = { fixedNow })

    @Test
    fun `home sync memory hit starts Loaded with refreshingHome true then swaps fresh data`() = runTest {
        val cached = homeDto("Cached")
        val gate = CompletableDeferred<Unit>()
        val client = RoutedClient(mutableListOf(homeOutcome("Fresh"))).apply {
            memoryHits["home" to emptyMap()] = CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
            homeGate = gate
        }

        val model = vm(client)

        assertTrue(model.refreshingHome.value)
        assertEquals(listOf("Cached"), (model.state.value as CollectionsUiState.Loaded).home.live.map { it.name })

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.refreshingHome.value)
        assertEquals(listOf("Fresh"), (model.state.value as CollectionsUiState.Loaded).home.live.map { it.name })
    }

    @Test
    fun `home disk hit emits Loaded before network completes then swaps fresh data`() = runTest {
        val cached = homeDto("Disk")
        val gate = CompletableDeferred<Unit>()
        val client = RoutedClient(mutableListOf(homeOutcome("Fresh"))).apply {
            diskHits["home" to emptyMap()] = CachedQuery(cached, fixedNow.minusSeconds(120).toEpochMilli())
            homeGate = gate
        }

        val model = vm(client)
        assertEquals(CollectionsUiState.Loading, model.state.value)
        assertFalse(model.refreshingHome.value)

        runCurrent()

        assertTrue(model.refreshingHome.value)
        assertEquals(listOf("Disk"), (model.state.value as CollectionsUiState.Loaded).home.live.map { it.name })

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.refreshingHome.value)
        assertEquals(listOf("Fresh"), (model.state.value as CollectionsUiState.Loaded).home.live.map { it.name })
    }

    @Test
    fun `cold home load without cache keeps refreshingHome false while Loading`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val client = RoutedClient(mutableListOf(homeOutcome("Fresh"))).apply {
            homeGate = gate
        }

        val model = vm(client)
        runCurrent()

        assertEquals(CollectionsUiState.Loading, model.state.value)
        assertFalse(model.refreshingHome.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.refreshingHome.value)
        assertTrue(model.state.value is CollectionsUiState.Loaded)
    }

    @Test
    fun `warm home offline keeps cached Loaded clears refreshingHome and emits HOME error`() = runTest {
        val cached = homeDto("Cached")
        val client = RoutedClient(mutableListOf(NetworkOutcome.Offline)).apply {
            memoryHits["home" to emptyMap()] = CachedQuery(cached, fixedNow.minusSeconds(120).toEpochMilli())
        }
        val model = vm(client)
        val errors = mutableListOf<CollectionsRefreshError>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }

        advanceUntilIdle()
        collector.cancel()

        assertEquals(listOf("Cached"), (model.state.value as CollectionsUiState.Loaded).home.live.map { it.name })
        assertFalse(model.refreshingHome.value)
        assertEquals(
            listOf(CollectionsRefreshError("Offline · updated 2 min ago", CollectionsRefreshTarget.HOME)),
            errors,
        )
    }

    @Test
    fun `warm home timeout keeps cached Loaded and emits Couldn't refresh HOME error`() = runTest {
        val cached = homeDto("Cached")
        val client = RoutedClient(mutableListOf(NetworkOutcome.Timeout)).apply {
            memoryHits["home" to emptyMap()] = CachedQuery(cached, fixedNow.minusSeconds(180).toEpochMilli())
        }
        val model = vm(client)
        val errors = mutableListOf<CollectionsRefreshError>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }

        advanceUntilIdle()
        collector.cancel()

        assertEquals(listOf("Cached"), (model.state.value as CollectionsUiState.Loaded).home.live.map { it.name })
        assertFalse(model.refreshingHome.value)
        assertEquals(
            listOf(CollectionsRefreshError("Couldn't refresh · updated 3 min ago", CollectionsRefreshTarget.HOME)),
            errors,
        )
    }

    @Test
    fun `home retry while showing cached data refreshes without blanking and ignores duplicate retry`() = runTest {
        val cached = homeDto("Cached")
        val client = RoutedClient(mutableListOf(NetworkOutcome.Offline, homeOutcome("Fresh"))).apply {
            memoryHits["home" to emptyMap()] = CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
        }
        val model = vm(client)
        advanceUntilIdle()
        assertFalse(model.refreshingHome.value)

        val retryGate = CompletableDeferred<Unit>()
        client.homeGate = retryGate
        model.retry()
        runCurrent()

        assertEquals(listOf("Cached"), (model.state.value as CollectionsUiState.Loaded).home.live.map { it.name })
        assertTrue(model.refreshingHome.value)

        // Duplicate retry while already refreshing is ignored.
        model.retry()
        runCurrent()
        assertEquals(2, client.calls.count { it.first == "home" })

        retryGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("Fresh"), (model.state.value as CollectionsUiState.Loaded).home.live.map { it.name })
        assertFalse(model.refreshingHome.value)
    }

    @Test
    fun `collection sync memory hit opens Loaded immediately then swaps fresh data`() = runTest {
        val cached = detailDto("Cached", item(1, "open"))
        val fresh = detailDto("Fresh", item(1, "done"))
        val gate = CompletableDeferred<Unit>()
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Shopping")),
            collection = mutableListOf(NetworkOutcome.Success(fresh) as NetworkOutcome<Any>),
        ).apply {
            memoryHits["collection" to mapOf("collection_id" to "1")] =
                CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
            collectionGate = gate
        }
        val model = vm(client)
        advanceUntilIdle()

        model.openCollection(1, "Shopping")

        assertTrue(model.refreshingCollection.value)
        assertEquals(CollectionUiState.Loaded(cached), model.open.value?.state)

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.refreshingCollection.value)
        assertEquals(CollectionUiState.Loaded(fresh), model.open.value?.state)
    }

    @Test
    fun `collection disk hit emits Loaded before network completes and preserves filters`() = runTest {
        val cached = detailDto("Disk", item(1, "open"))
        val fresh = detailDto("Fresh", item(1, "open"), item(2, "open"))
        val gate = CompletableDeferred<Unit>()
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Shopping")),
            collection = mutableListOf(NetworkOutcome.Success(fresh) as NetworkOutcome<Any>),
        ).apply {
            diskHits["collection" to mapOf("collection_id" to "1")] =
                CachedQuery(cached, fixedNow.minusSeconds(120).toEpochMilli())
            collectionGate = gate
        }
        val model = vm(client)
        advanceUntilIdle()

        model.openCollection(1, "Shopping")
        assertEquals(CollectionUiState.Loading, model.open.value?.state)
        assertFalse(model.refreshingCollection.value)

        runCurrent()

        assertTrue(model.refreshingCollection.value)
        assertEquals(CollectionUiState.Loaded(cached), model.open.value?.state)

        model.pickSection("Docs")
        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.refreshingCollection.value)
        assertEquals(CollectionUiState.Loaded(fresh), model.open.value?.state)
        assertEquals(CollectionFilters(section = "Docs"), model.open.value?.filters)
    }

    @Test
    fun `cold collection load without cache keeps refreshingCollection false while Loading`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Shopping")),
            collection = mutableListOf(detailOutcome("Fresh", item(1, "open"))),
        ).apply {
            collectionGate = gate
        }
        val model = vm(client)
        advanceUntilIdle()

        model.openCollection(1, "Shopping")
        runCurrent()

        assertEquals(CollectionUiState.Loading, model.open.value?.state)
        assertFalse(model.refreshingCollection.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.refreshingCollection.value)
        assertTrue(model.open.value?.state is CollectionUiState.Loaded)
    }

    @Test
    fun `restore with memory hit keeps sheet when item exists and closes when absent`() = runTest {
        val cached = detailDto("Cached", item(5, "open"))
        val gate = CompletableDeferred<Unit>()
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Shopping")),
            collection = mutableListOf(NetworkOutcome.Success(cached) as NetworkOutcome<Any>),
        ).apply {
            memoryHits["collection" to mapOf("collection_id" to "1")] =
                CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
            collectionGate = gate
        }

        val keepModel = vm(client)
        keepModel.restore(1, 5)
        assertEquals(5, keepModel.open.value?.itemId)
        assertTrue(keepModel.open.value?.state is CollectionUiState.Loaded)

        val dropModel = vm(client)
        dropModel.restore(1, 99)
        assertNull(dropModel.open.value?.itemId)
        assertTrue(dropModel.open.value?.state is CollectionUiState.Loaded)

        gate.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun `background revalidation preserves item sheet opened while cached collection is refreshing`() = runTest {
        val cached = detailDto("Cached", item(5, "open"))
        val fresh = detailDto("Fresh", item(5, "open"), item(6, "open"))
        val gate = CompletableDeferred<Unit>()
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Shopping")),
            collection = mutableListOf(NetworkOutcome.Success(fresh) as NetworkOutcome<Any>),
        ).apply {
            memoryHits["collection" to mapOf("collection_id" to "1")] =
                CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
            collectionGate = gate
        }
        val model = vm(client)
        advanceUntilIdle()

        model.openCollection(1, "Shopping")
        model.openItem(5)
        assertEquals(5, model.open.value?.itemId)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(CollectionUiState.Loaded(fresh), model.open.value?.state)
        assertEquals(5, model.open.value?.itemId)
    }

    @Test
    fun `warm collection offline keeps cached Loaded clears refreshingCollection and emits COLLECTION error`() = runTest {
        val cached = detailDto("Cached", item(1, "open"))
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Shopping")),
            collection = mutableListOf(NetworkOutcome.Offline),
        ).apply {
            memoryHits["collection" to mapOf("collection_id" to "1")] =
                CachedQuery(cached, fixedNow.minusSeconds(120).toEpochMilli())
        }
        val model = vm(client)
        advanceUntilIdle()

        val errors = mutableListOf<CollectionsRefreshError>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }

        model.openCollection(1, "Shopping")
        advanceUntilIdle()
        collector.cancel()

        assertEquals(CollectionUiState.Loaded(cached), model.open.value?.state)
        assertFalse(model.refreshingCollection.value)
        assertEquals(
            listOf(CollectionsRefreshError("Offline · updated 2 min ago", CollectionsRefreshTarget.COLLECTION)),
            errors,
        )
    }

    @Test
    fun `retryCollection while showing cached data refreshes in place preserving filters and itemId`() = runTest {
        val cached = detailDto("Cached", item(5, "open"))
        val fresh = detailDto("Fresh", item(5, "done"))
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Shopping")),
            collection = mutableListOf(NetworkOutcome.Offline, NetworkOutcome.Success(fresh) as NetworkOutcome<Any>),
        ).apply {
            memoryHits["collection" to mapOf("collection_id" to "1")] =
                CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
        }
        val model = vm(client)
        advanceUntilIdle()
        model.openCollection(1, "Shopping")
        advanceUntilIdle()

        model.pickSection("Docs")
        model.openItem(5)
        // Simulate memory eviction so retry must preserve Loaded in place without relying on peekMemory.
        client.memoryHits.clear()
        val retryGate = CompletableDeferred<Unit>()
        client.collectionGate = retryGate

        model.retryCollection()
        runCurrent()

        assertEquals(CollectionUiState.Loaded(cached), model.open.value?.state)
        assertTrue(model.refreshingCollection.value)
        assertEquals(5, model.open.value?.itemId)
        assertEquals(CollectionFilters(section = "Docs"), model.open.value?.filters)

        model.retryCollection()
        runCurrent()
        assertEquals(2, client.calls.count { it.first == "collection" })

        retryGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(CollectionUiState.Loaded(fresh), model.open.value?.state)
        assertFalse(model.refreshingCollection.value)
        assertEquals(5, model.open.value?.itemId)
        assertEquals(CollectionFilters(section = "Docs"), model.open.value?.filters)
    }

    @Test
    fun `not_found on cached collection evicts cache moves to Gone and refreshes home`() = runTest {
        val cached = detailDto("Cached", item(5, "open"))
        val key = "collection" to mapOf("collection_id" to "1")
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Shopping", "Wine"), homeOutcome("Wine")),
            collection = mutableListOf(notFound("No collection 1.")),
        ).apply {
            memoryHits[key] = CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
            diskHits[key] = CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
        }
        val model = vm(client)
        advanceUntilIdle()

        val errors = mutableListOf<CollectionsRefreshError>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }

        model.openCollection(1, "Shopping")
        assertTrue(model.open.value?.state is CollectionUiState.Loaded)
        advanceUntilIdle()
        collector.cancel()

        assertEquals(CollectionUiState.Gone, model.open.value?.state)
        assertNull(model.open.value?.itemId)
        assertFalse(model.refreshingCollection.value)
        assertEquals(listOf(key), client.evicted)
        assertFalse(key in client.memoryHits)
        assertFalse(key in client.diskHits)
        assertEquals(listOf("Wine"), (model.state.value as CollectionsUiState.Loaded).home.live.map { it.name })
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `not_found during refetchOpen evicts cached collection`() = runTest {
        val cached = detailDto("Cached", item(1, "open"))
        val key = "collection" to mapOf("collection_id" to "1")
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Shopping")),
            collection = mutableListOf(NetworkOutcome.Success(cached) as NetworkOutcome<Any>, notFound("No collection 1.")),
            writes = mutableListOf(notFound("No collection 1.")),
        ).apply {
            memoryHits[key] = CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
        }
        val model = vm(client)
        advanceUntilIdle()

        model.openCollection(1, "Shopping")
        advanceUntilIdle()

        model.addItem("Milk", null)
        advanceUntilIdle()

        assertEquals(CollectionUiState.Gone, model.open.value?.state)
        assertEquals(listOf(key), client.evicted)
    }

    @Test
    fun `closing a revalidating collection clears refreshingCollection`() = runTest {
        val cached = detailDto("Cached", item(1, "open"))
        val gate = CompletableDeferred<Unit>()
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Shopping")),
            collection = mutableListOf(detailOutcome("Fresh", item(1, "open"))),
        ).apply {
            memoryHits["collection" to mapOf("collection_id" to "1")] =
                CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
            collectionGate = gate
        }
        val model = vm(client)
        advanceUntilIdle()

        model.openCollection(1, "Shopping")
        assertTrue(model.refreshingCollection.value)

        model.closeCollection()
        assertFalse(model.refreshingCollection.value)
        assertNull(model.open.value)

        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(model.refreshingCollection.value)
    }

    @Test
    fun `stale background revalidation does not clear landed write overlay when refetch fails`() = runTest {
        val cached = detailDto("Cached", item(1, "open"))
        val staleGate = CompletableDeferred<Unit>()
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Shopping")),
            collection = mutableListOf(
                NetworkOutcome.Timeout,
                detailOutcome("PreWrite", item(1, "open")),
            ),
            writes = mutableListOf(updated(1, "done")),
        ).apply {
            memoryHits["collection" to mapOf("collection_id" to "1")] =
                CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
            collectionGates += staleGate
        }
        val model = vm(client)
        advanceUntilIdle()

        // Background revalidation (loadSeq = 1) is paused in flight while user toggles item 1.
        model.openCollection(1, "Shopping")
        runCurrent()
        model.toggleItem(1)
        advanceUntilIdle()

        assertEquals(mapOf(1 to "done"), model.pending.value)

        // Now the pre-write revalidation completes with "open"; it must not clear the landed overlay.
        staleGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(mapOf(1 to "done"), model.pending.value)
        val loaded = (model.open.value?.state as CollectionUiState.Loaded).detail
        assertEquals("PreWrite", loaded.collection.name)
        assertEquals("open", loaded.items.first().status)
    }

    @Test
    fun `stale background revalidation does not overwrite newer refetchOpen answer`() = runTest {
        val cached = detailDto("Cached", item(1, "open"))
        val staleGate = CompletableDeferred<Unit>()
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Shopping")),
            collection = mutableListOf(
                detailOutcome("PostWrite", item(1, "done")),
                detailOutcome("PreWrite", item(1, "open")),
            ),
            writes = mutableListOf(updated(1, "done")),
        ).apply {
            memoryHits["collection" to mapOf("collection_id" to "1")] =
                CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
            collectionGates += staleGate
        }
        val model = vm(client)
        advanceUntilIdle()

        model.openCollection(1, "Shopping")
        runCurrent()
        model.toggleItem(1)
        advanceUntilIdle()

        assertEquals("done", ((model.open.value?.state as CollectionUiState.Loaded).detail.items.first().status))
        assertEquals(emptyMap<Int, String>(), model.pending.value)

        staleGate.complete(Unit)
        advanceUntilIdle()

        assertEquals("done", ((model.open.value?.state as CollectionUiState.Loaded).detail.items.first().status))
    }

    @Test
    fun `retryCollection keeps pending and gone overlays on offline failure then clears on fresh success`() = runTest {
        val initial = detailDto("Packing", item(1, "open"), item(2, "open"))
        val fresh = detailDto("Packing", item(1, "done"))
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Packing")),
            collection = mutableListOf(
                NetworkOutcome.Success(initial) as NetworkOutcome<Any>,
                NetworkOutcome.Timeout,
                NetworkOutcome.Timeout,
                NetworkOutcome.Offline,
                NetworkOutcome.Success(fresh) as NetworkOutcome<Any>,
            ),
            writes = mutableListOf(updated(1, "done"), deleted(2)),
        )
        val model = vm(client)
        advanceUntilIdle()
        model.openCollection(1, "Packing")
        advanceUntilIdle()

        model.toggleItem(1)
        advanceUntilIdle()
        model.openItem(2)
        model.askDelete()
        model.confirmDelete()
        advanceUntilIdle()

        assertEquals(mapOf(1 to "done"), model.pending.value)
        assertEquals(setOf(2), model.gone.value)

        model.retryCollection()
        advanceUntilIdle()
        assertEquals(mapOf(1 to "done"), model.pending.value)
        assertEquals(setOf(2), model.gone.value)

        model.retryCollection()
        advanceUntilIdle()
        assertEquals(emptyMap<Int, String>(), model.pending.value)
        assertEquals(emptySet<Int>(), model.gone.value)
        assertEquals(listOf(item(1, "done")), (model.open.value?.state as CollectionUiState.Loaded).detail.items)
    }

    @Test
    fun `live refresh updates fetched timestamp for subsequent refresh errors`() = runTest {
        var clock = fixedNow
        val fresh = detailDto("Packing", item(1, "open"))
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Packing")),
            collection = mutableListOf(
                NetworkOutcome.Success(fresh) as NetworkOutcome<Any>,
                NetworkOutcome.Offline,
            ),
        )
        val model = CollectionsViewModel(FakeSession(session), client, ns = "collections", now = { clock })
        advanceUntilIdle()
        model.openCollection(1, "Packing")
        advanceUntilIdle()

        clock = fixedNow.plusSeconds(240)
        val errors = mutableListOf<CollectionsRefreshError>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }
        model.retryCollection()
        advanceUntilIdle()
        collector.cancel()

        assertEquals(
            listOf(CollectionsRefreshError("Offline · updated 4 min ago", CollectionsRefreshTarget.COLLECTION)),
            errors,
        )
    }

    @Test
    fun `multiple writes inside open collection defer home refresh until closeCollection and post-close undo refreshes immediately`() = runTest {
        val initial = detailDto("Packing", item(1, "open"), item(2, "open"))
        val afterToggle = detailDto("Packing", item(1, "done"), item(2, "open"))
        val afterAdd = detailDto("Packing", item(1, "done"), item(2, "open"), item(3, "open"))
        val afterDelete = detailDto("Packing", item(1, "done"), item(3, "open"))
        val client = RoutedClient(
            home = mutableListOf(homeOutcome("Packing"), homeOutcome("Packing"), homeOutcome("Packing")),
            collection = mutableListOf(
                NetworkOutcome.Success(initial) as NetworkOutcome<Any>,
                NetworkOutcome.Success(afterToggle) as NetworkOutcome<Any>,
                NetworkOutcome.Success(afterAdd) as NetworkOutcome<Any>,
                NetworkOutcome.Success(afterDelete) as NetworkOutcome<Any>,
            ),
            writes = mutableListOf(updated(1, "done"), updated(3, "open"), deleted(2), updated(1, "open")),
        )
        val model = vm(client)
        advanceUntilIdle()
        assertEquals(1, client.calls.count { it.first == "home" })

        model.openCollection(1, "Packing")
        advanceUntilIdle()

        model.toggleItem(1)
        advanceUntilIdle()
        model.addItem("Socks", null)
        advanceUntilIdle()
        model.openItem(2)
        model.askDelete()
        model.confirmDelete()
        advanceUntilIdle()

        // Three landed writes inside an open collection caused zero home queries.
        assertEquals(1, client.calls.count { it.first == "home" })

        model.closeCollection()
        advanceUntilIdle()
        assertEquals(2, client.calls.count { it.first == "home" })

        // Undo fired after leaving the collection refreshes home immediately.
        model.undo(UndoStatus(1, "open"))
        advanceUntilIdle()
        assertEquals(3, client.calls.count { it.first == "home" })
    }
}
