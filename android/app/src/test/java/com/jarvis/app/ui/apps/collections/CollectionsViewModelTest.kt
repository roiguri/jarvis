package com.jarvis.app.ui.apps.collections

import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.CollectionDetailDto
import com.jarvis.app.data.apps.CollectionHeaderDto
import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.data.apps.CollectionSummaryDto
import com.jarvis.app.data.apps.CollectionsHomeDto
import com.jarvis.app.data.auth.SignInResult
import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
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

    /** Answers each entry from its own queue, repeating the last answer once a queue runs dry. */
    private class RoutedClient(
        val home: MutableList<NetworkOutcome<Any>>,
        val collection: MutableList<NetworkOutcome<Any>> = mutableListOf(),
    ) : AppQueryClient {
        val calls = mutableListOf<Pair<String, Map<String, String>>>()
        private val taken = mutableMapOf<String, Int>()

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
            val queue = if (entryId == "home") home else collection
            val index = taken.getOrDefault(entryId, 0)
            taken[entryId] = index + 1
            return queue[minOf(index, queue.lastIndex)] as NetworkOutcome<T>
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
            collection = mutableListOf(detail("Shopping", 5), NetworkOutcome.Timeout, detail("Shopping", 5)),
        )
        val model = vm(client)
        advanceUntilIdle()
        model.openCollection(1, "Shopping")
        advanceUntilIdle()
        model.pickSection("Docs")
        model.toggleTag("a")

        model.retryCollection()
        advanceUntilIdle()
        assertEquals(CollectionUiState.TimedOut, model.open.value?.state)
        assertEquals(CollectionFilters("Docs", listOf("a")), model.open.value?.filters)

        model.retryCollection()
        advanceUntilIdle()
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
