package com.jarvis.app.ui.apps.memory

import com.jarvis.app.data.apps.AppQueryClient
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryViewModelTest {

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

    /** Answers with whatever was queued, and records what it was asked. */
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

    private fun listing(vararg entries: com.jarvis.app.data.apps.MemoryEntryDto) =
        NetworkOutcome.Success(
            com.jarvis.app.data.apps.MemoryListingDto(path = "", entries = entries.toList()),
        ) as NetworkOutcome<Any>

    private fun file(name: String) =
        com.jarvis.app.data.apps.MemoryEntryDto(name = name, kind = "file", size = 12)

    private fun vm(
        client: FakeQueryClient,
        path: String = "",
        repo: SessionRepository = FakeSession(session),
    ) = MemoryViewModel(repo, client, ns = "memory", path = path, now = { Instant.EPOCH })

    @Test
    fun `a listing loads into pinned and listed rows`() = runTest {
        val model = vm(FakeQueryClient(listing(file("MEMORY.md"), file("USER.md"))))
        advanceUntilIdle()

        val state = model.state.value as MemoryUiState.Loaded
        assertEquals(listOf("MEMORY.md"), state.pinned.map { it.name })
        assertEquals(listOf("USER.md"), state.rows.map { it.name })
    }

    @Test
    fun `the root asks with no path parameter at all`() = runTest {
        val client = FakeQueryClient(listing())
        vm(client)
        advanceUntilIdle()

        assertEquals("list" to emptyMap<String, String>(), client.calls.single())
    }

    @Test
    fun `a folder asks for that path`() = runTest {
        val client = FakeQueryClient(listing())
        vm(client, path = "daily")
        advanceUntilIdle()

        assertEquals("list" to mapOf("path" to "daily"), client.calls.single())
    }

    @Test
    fun `a silent agent reads as a timeout, never as an empty folder`() = runTest {
        val model = vm(FakeQueryClient(NetworkOutcome.Timeout))
        advanceUntilIdle()

        assertEquals(MemoryUiState.TimedOut, model.state.value)
    }

    @Test
    fun `the hub's own agent_timeout is the same news as a dead socket`() = runTest {
        val failure = NetworkOutcome.HttpFailure(
            status = 504,
            error = ApiError(code = "agent_timeout", message = "The agent did not answer in time."),
        ) as NetworkOutcome<Any>
        val model = vm(FakeQueryClient(failure))
        advanceUntilIdle()

        assertEquals(MemoryUiState.TimedOut, model.state.value)
    }

    @Test
    fun `an empty folder is loaded and empty, not an error`() = runTest {
        val model = vm(FakeQueryClient(listing()))
        advanceUntilIdle()

        val state = model.state.value as MemoryUiState.Loaded
        assertTrue(state.isEmpty)
    }

    @Test
    fun `a busy hub surfaces its own message`() = runTest {
        val failure = NetworkOutcome.HttpFailure(
            status = 503,
            error = ApiError(code = "busy", message = "Too many app queries are already waiting."),
        ) as NetworkOutcome<Any>
        val model = vm(FakeQueryClient(failure))
        advanceUntilIdle()

        assertEquals(
            MemoryUiState.Failed("Too many app queries are already waiting."),
            model.state.value,
        )
    }

    @Test
    fun `a body this app cannot read fails without pretending the folder is empty`() = runTest {
        val model = vm(FakeQueryClient(NetworkOutcome.UnexpectedBody))
        advanceUntilIdle()

        assertTrue(model.state.value is MemoryUiState.Failed)
    }

    @Test
    fun `no session fails rather than querying`() = runTest {
        val client = FakeQueryClient(listing())
        val model = vm(client, repo = FakeSession(null))
        advanceUntilIdle()

        assertTrue(model.state.value is MemoryUiState.Failed)
        assertTrue(client.calls.isEmpty())
    }

    @Test
    fun `retry asks again and can recover`() = runTest {
        val client = FakeQueryClient(NetworkOutcome.Timeout, listing(file("USER.md")))
        val model = vm(client)
        advanceUntilIdle()
        assertEquals(MemoryUiState.TimedOut, model.state.value)

        model.retry()
        advanceUntilIdle()

        assertEquals(2, client.calls.size)
        assertTrue(model.state.value is MemoryUiState.Loaded)
    }
}
