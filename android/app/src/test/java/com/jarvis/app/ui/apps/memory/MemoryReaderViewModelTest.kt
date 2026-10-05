package com.jarvis.app.ui.apps.memory

import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.MemoryFileDto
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class MemoryReaderViewModelTest {

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class FakeSession : SessionRepository {
        override suspend fun resolveStartup(): StartupState = throw NotImplementedError()
        override suspend fun currentSession(): ActiveSession = ActiveSession(
            connection = Connection("https://h.example", "alex", "Alex", "d_1"),
            token = "tok",
        )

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

    private fun content(text: String) =
        NetworkOutcome.Success(MemoryFileDto(path = "MEMORY.md", content = text)) as NetworkOutcome<Any>

    private fun vm(client: FakeQueryClient, path: String = "daily/note.md") =
        MemoryReaderViewModel(FakeSession(), client, ns = "memory", path = path, now = { Instant.EPOCH })

    @Test
    fun `a file loads its text and asks read with the path`() = runTest {
        val client = FakeQueryClient(content("# Hi"))
        val model = vm(client)
        advanceUntilIdle()

        assertEquals("read" to mapOf("path" to "daily/note.md"), client.calls.single())
        assertEquals("# Hi", (model.state.value as MemoryFileUiState.Loaded).content)
    }

    @Test
    fun `the title is the file's own name, not its whole path`() {
        assertEquals("note.md", vm(FakeQueryClient(content("x"))).fileName)
    }

    @Test
    fun `raw is a view of the same bytes, so toggling never re-asks the agent`() = runTest {
        val client = FakeQueryClient(content("# Hi"))
        val model = vm(client)
        advanceUntilIdle()

        assertFalse(model.raw.value)
        model.toggleRaw()
        assertTrue(model.raw.value)
        model.toggleRaw()
        assertFalse(model.raw.value)

        assertEquals(1, client.calls.size)
    }

    @Test
    fun `a silent agent reads as a timeout`() = runTest {
        val model = vm(FakeQueryClient(NetworkOutcome.Timeout))
        advanceUntilIdle()

        assertEquals(MemoryFileUiState.TimedOut, model.state.value)
    }

    @Test
    fun `a file the agent no longer has says so plainly`() = runTest {
        val failure = NetworkOutcome.HttpFailure(
            status = 404,
            error = ApiError(code = "not_found", message = "No such memory file: x"),
        ) as NetworkOutcome<Any>
        val model = vm(FakeQueryClient(failure))
        advanceUntilIdle()

        assertEquals(
            MemoryFileUiState.Failed("Jarvis no longer has this file."),
            model.state.value,
        )
    }

    @Test
    fun `retry asks again and can recover`() = runTest {
        val client = FakeQueryClient(NetworkOutcome.Timeout, content("# Back"))
        val model = vm(client)
        advanceUntilIdle()

        model.retry()
        advanceUntilIdle()

        assertEquals(2, client.calls.size)
        assertEquals("# Back", (model.state.value as MemoryFileUiState.Loaded).content)
    }
}
