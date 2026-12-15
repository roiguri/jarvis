package com.jarvis.app.ui.apps.memory

import com.jarvis.app.data.apps.FakeAppQueryClient
import com.jarvis.app.data.apps.MemoryFileDto
import com.jarvis.app.data.apps.queryCached
import com.jarvis.app.data.apps.querySuccess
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
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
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

    private val fixedNow: Instant = Instant.parse("2026-08-06T12:00:00Z")

    private fun content(text: String) =
        querySuccess(MemoryFileDto(path = "MEMORY.md", content = text))

    private fun fileDto(text: String, path: String = "daily/note.md") =
        MemoryFileDto(path = path, content = text)

    private fun vm(
        client: FakeAppQueryClient,
        path: String = "daily/note.md",
        now: () -> Instant = { fixedNow },
    ) = MemoryReaderViewModel(FakeSession(), client, ns = "memory", path = path, now = now)

    @Test
    fun `a file loads its text and asks read with the path`() = runTest {
        val client = FakeAppQueryClient(content("# Hi"))
        val model = vm(client)
        advanceUntilIdle()

        assertEquals("read" to mapOf("path" to "daily/note.md"), client.calls.single())
        assertEquals("# Hi", (model.state.value as MemoryFileUiState.Loaded).content)
    }

    @Test
    fun `the title is the file's own name, not its whole path`() {
        assertEquals("note.md", vm(FakeAppQueryClient(content("x"))).fileName)
    }

    @Test
    fun `raw is a view of the same bytes, so toggling never re-asks the agent`() = runTest {
        val client = FakeAppQueryClient(content("# Hi"))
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
        val model = vm(FakeAppQueryClient(NetworkOutcome.Timeout))
        advanceUntilIdle()

        assertEquals(MemoryFileUiState.TimedOut, model.state.value)
    }

    @Test
    fun `a file the agent no longer has says so plainly`() = runTest {
        val failure = NetworkOutcome.HttpFailure(
            status = 404,
            error = ApiError(code = "not_found", message = "No such memory file: x"),
        )
        val model = vm(FakeAppQueryClient(failure))
        advanceUntilIdle()

        assertEquals(
            MemoryFileUiState.Failed("Jarvis no longer has this file."),
            model.state.value,
        )
    }

    @Test
    fun `retry asks again and can recover`() = runTest {
        val client = FakeAppQueryClient(NetworkOutcome.Timeout, content("# Back"))
        val model = vm(client)
        advanceUntilIdle()

        model.retry()
        advanceUntilIdle()

        assertEquals(2, client.calls.size)
        assertEquals("# Back", (model.state.value as MemoryFileUiState.Loaded).content)
    }

    @Test
    fun `sync memory hit starts Loaded with refreshing true then swaps fresh content`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val client = FakeAppQueryClient(content("# Fresh")).apply {
            defaultMemoryHit = queryCached(fileDto("# Cached"), fixedNow.minusSeconds(60).toEpochMilli())
            getGate = gate
        }

        val model = vm(client)

        assertTrue(model.refreshing.value)
        assertEquals("# Cached", (model.state.value as MemoryFileUiState.Loaded).content)

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.refreshing.value)
        assertEquals("# Fresh", (model.state.value as MemoryFileUiState.Loaded).content)
    }

    @Test
    fun `disk hit emits Loaded before network completes then swaps fresh content`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val client = FakeAppQueryClient(content("# Fresh")).apply {
            defaultDiskHit = queryCached(fileDto("# Disk"), fixedNow.minusSeconds(120).toEpochMilli())
            getGate = gate
        }

        val model = vm(client)
        assertEquals(MemoryFileUiState.Loading, model.state.value)
        assertFalse(model.refreshing.value)

        runCurrent()

        assertTrue(model.refreshing.value)
        assertEquals("# Disk", (model.state.value as MemoryFileUiState.Loaded).content)

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.refreshing.value)
        assertEquals("# Fresh", (model.state.value as MemoryFileUiState.Loaded).content)
    }

    @Test
    fun `not_found evicts cached file and surfaces missing state without emitting toast`() = runTest {
        val failure = NetworkOutcome.HttpFailure(
            status = 404,
            error = ApiError(code = "not_found", message = "No such memory file: daily/note.md"),
        )
        val client = FakeAppQueryClient(failure, content("# Restored")).apply {
            defaultMemoryHit = queryCached(fileDto("# Stale"), fixedNow.minusSeconds(60).toEpochMilli())
            defaultDiskHit = queryCached(fileDto("# Stale"), fixedNow.minusSeconds(60).toEpochMilli())
        }
        val model = vm(client)
        val errors = mutableListOf<String>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }

        advanceUntilIdle()
        collector.cancel()

        assertEquals(listOf("read" to mapOf("path" to "daily/note.md")), client.evicted)
        assertEquals(null, client.defaultMemoryHit)
        assertEquals(null, client.defaultDiskHit)
        assertEquals(
            MemoryFileUiState.Failed("Jarvis no longer has this file."),
            model.state.value,
        )
        assertFalse(model.refreshing.value)
        assertTrue(errors.isEmpty())

        model.retry()
        assertEquals(MemoryFileUiState.Loading, model.state.value)
        advanceUntilIdle()
        assertEquals("# Restored", (model.state.value as MemoryFileUiState.Loaded).content)
    }

    @Test
    fun `warm load offline keeps cached content preserves raw toggle and emits Offline error`() =
        runTest {
            val client = FakeAppQueryClient(NetworkOutcome.Offline).apply {
                defaultMemoryHit = queryCached(fileDto("# Cached"), fixedNow.minusSeconds(120).toEpochMilli())
            }
            val model = vm(client)
            val errors = mutableListOf<String>()
            val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
                model.refreshErrors.collect { errors += it }
            }
            model.toggleRaw()

            advanceUntilIdle()
            collector.cancel()

            assertEquals("# Cached", (model.state.value as MemoryFileUiState.Loaded).content)
            assertTrue(model.raw.value)
            assertFalse(model.refreshing.value)
            assertEquals(listOf("Offline · updated 2 min ago"), errors)
        }

    @Test
    fun `warm load timeout keeps cached content clears refreshing and emits refresh error`() =
        runTest {
            val client = FakeAppQueryClient(NetworkOutcome.Timeout).apply {
                defaultDiskHit = queryCached(fileDto("# Cached"), fixedNow.minusSeconds(180).toEpochMilli())
            }
            val model = vm(client)
            val errors = mutableListOf<String>()
            val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
                model.refreshErrors.collect { errors += it }
            }

            advanceUntilIdle()
            collector.cancel()

            assertEquals("# Cached", (model.state.value as MemoryFileUiState.Loaded).content)
            assertFalse(model.refreshing.value)
            assertEquals(listOf("Couldn't refresh · updated 3 min ago"), errors)
        }

    @Test
    fun `retry while showing cached content refreshes without blanking to Loading`() = runTest {
        val client = FakeAppQueryClient(NetworkOutcome.Offline, content("# Fresh")).apply {
            defaultDiskHit = queryCached(fileDto("# Cached"), fixedNow.minusSeconds(60).toEpochMilli())
        }
        val model = vm(client)
        advanceUntilIdle()

        assertEquals("# Cached", (model.state.value as MemoryFileUiState.Loaded).content)
        assertFalse(model.refreshing.value)

        val retryGate = CompletableDeferred<Unit>()
        client.getGate = retryGate
        model.retry()
        runCurrent()

        assertEquals("# Cached", (model.state.value as MemoryFileUiState.Loaded).content)
        assertTrue(model.refreshing.value)

        // Repeated retry while already refreshing is ignored.
        model.retry()
        runCurrent()
        assertEquals(2, client.calls.size)

        retryGate.complete(Unit)
        advanceUntilIdle()

        assertEquals("# Fresh", (model.state.value as MemoryFileUiState.Loaded).content)
        assertFalse(model.refreshing.value)
    }
}
