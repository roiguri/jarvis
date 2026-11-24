package com.jarvis.app.ui.apps.memory

import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.CachedQuery
import com.jarvis.app.data.apps.MemoryEntryDto
import com.jarvis.app.data.apps.MemoryListingDto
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
import kotlinx.serialization.DeserializationStrategy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        override suspend fun <T> post(
            baseUrl: String,
            token: String,
            ns: String,
            entryId: String,
            params: Map<String, String>,
            deserializer: DeserializationStrategy<T>,
        ): NetworkOutcome<T> = throw NotImplementedError()

        val memoryHits = mutableMapOf<Pair<String, Map<String, String>>, CachedQuery<Any>>()
        val diskHits = mutableMapOf<Pair<String, Map<String, String>>, CachedQuery<Any>>()
        val evicted = mutableListOf<Pair<String, Map<String, String>>>()
        var cacheMemoryOnSuccess = false
        var cacheTimestampMs: () -> Long = { 0L }
        var getGate: CompletableDeferred<Unit>? = null

        val calls = mutableListOf<Pair<String, Map<String, String>>>()
        private var index = 0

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

        override suspend fun evict(
            ns: String,
            entryId: String,
            params: Map<String, String>,
        ) {
            val key = entryId to params
            evicted += key
            memoryHits.remove(key)
            diskHits.remove(key)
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
            val key = entryId to params
            calls += key
            getGate?.await()
            val outcome = outcomes[minOf(index, outcomes.lastIndex)]
            index++
            if (cacheMemoryOnSuccess && outcome is NetworkOutcome.Success) {
                memoryHits[key] = CachedQuery(outcome.body, cacheTimestampMs())
            }
            return outcome as NetworkOutcome<T>
        }
    }

    private val fixedNow: Instant = Instant.parse("2026-08-06T12:00:00Z")

    private val session = ActiveSession(
        connection = Connection(
            baseUrl = "https://jarvis.example.com",
            userId = "alex",
            displayName = "Alex",
            deviceId = "d_1",
        ),
        token = "tok",
    )

    private fun listing(vararg entries: MemoryEntryDto) =
        NetworkOutcome.Success(
            MemoryListingDto(path = "", entries = entries.toList()),
        ) as NetworkOutcome<Any>

    private fun listingDto(vararg entries: MemoryEntryDto, path: String = "") =
        MemoryListingDto(path = path, entries = entries.toList())

    private fun file(name: String) =
        MemoryEntryDto(name = name, kind = "file", size = 12)

    private fun dir(name: String) =
        MemoryEntryDto(name = name, kind = MemoryEntryDto.KIND_DIR)

    private fun vm(
        client: FakeQueryClient,
        repo: SessionRepository = FakeSession(session),
        now: () -> Instant = { fixedNow },
    ) = MemoryViewModel(repo, client, ns = "memory", now = now)

    @Test
    fun `a listing loads into pinned and listed rows`() = runTest {
        val model = vm(FakeQueryClient(listing(file("MEMORY.md"), file("notes.md"))))
        advanceUntilIdle()

        assertEquals(listOf("MEMORY.md"), model.pinned.value.map { it.name })
        assertEquals(
            listOf("notes.md"),
            (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
        )
    }

    @Test
    fun `the root asks with no path parameter at all`() = runTest {
        val client = FakeQueryClient(listing())
        vm(client)
        advanceUntilIdle()

        assertEquals("list" to emptyMap<String, String>(), client.calls.single())
    }

    @Test
    fun `opening a folder asks for that path, and nesting appends to it`() = runTest {
        val client = FakeQueryClient(listing())
        val model = vm(client)
        advanceUntilIdle()

        model.open("daily")
        advanceUntilIdle()
        assertEquals("daily", model.path.value)
        assertEquals("list" to mapOf("path" to "daily"), client.calls[1])

        model.open("archive")
        advanceUntilIdle()
        assertEquals("daily/archive", model.path.value)
        assertEquals("list" to mapOf("path" to "daily/archive"), client.calls[2])
    }

    @Test
    fun `up walks out one level at a time and refuses at the root`() = runTest {
        val model = vm(FakeQueryClient(listing()))
        advanceUntilIdle()
        model.open("daily")
        advanceUntilIdle()
        model.open("archive")
        advanceUntilIdle()

        assertTrue(model.up())
        advanceUntilIdle()
        assertEquals("daily", model.path.value)

        assertTrue(model.up())
        advanceUntilIdle()
        assertEquals("", model.path.value)

        // At the root there is nothing to pop, and saying so is what lets the gesture
        // leave the app instead of being swallowed.
        assertFalse(model.up())
    }

    @Test
    fun `the pinned row survives descending into a folder`() = runTest {
        val client = FakeQueryClient(
            listing(file("MEMORY.md"), file("notes.md")),
            listing(file("inside.md")),
        )
        val model = vm(client)
        advanceUntilIdle()
        assertEquals(listOf("MEMORY.md"), model.pinned.value.map { it.name })

        model.open("daily")
        advanceUntilIdle()

        // The folder's own listing holds no pinned file, and the row must not empty out.
        assertEquals(listOf("MEMORY.md"), model.pinned.value.map { it.name })
        assertEquals(
            listOf("inside.md"),
            (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
        )
    }

    @Test
    fun `a pinned name deeper in the tree still lists, because it is another file`() = runTest {
        val client = FakeQueryClient(
            listing(file("MEMORY.md")),
            listing(file("MEMORY.md")),
        )
        val model = vm(client)
        advanceUntilIdle()
        model.open("daily")
        advanceUntilIdle()

        assertEquals(
            listOf("MEMORY.md"),
            (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
        )
    }

    @Test
    fun `goToRoot returns in one step from any depth`() = runTest {
        val model = vm(FakeQueryClient(listing()))
        advanceUntilIdle()
        model.open("daily")
        advanceUntilIdle()
        model.open("archive")
        advanceUntilIdle()

        model.goToRoot()
        advanceUntilIdle()

        assertEquals("", model.path.value)
    }

    @Test
    fun `restore re-enters a saved folder, and costs nothing when it names where we are`() =
        runTest {
            val client = FakeQueryClient(listing())
            val model = vm(client)
            advanceUntilIdle()
            val afterInit = client.calls.size

            model.restore("")
            advanceUntilIdle()
            assertEquals(afterInit, client.calls.size)

            model.restore("daily/archive")
            advanceUntilIdle()
            assertEquals("daily/archive", model.path.value)
            assertEquals(afterInit + 1, client.calls.size)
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

        assertTrue((model.state.value as MemoryUiState.Loaded).isEmpty)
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

    @Test
    fun `nothing is behind the wait until a listing has arrived`() = runTest {
        val model = vm(FakeQueryClient(listing(file("MEMORY.md"))))
        assertFalse(model.everLoaded.value)

        advanceUntilIdle()

        assertTrue(model.everLoaded.value)
    }

    @Test
    fun `a folder opened after a listing keeps the chrome behind it`() = runTest {
        val model = vm(FakeQueryClient(listing(file("MEMORY.md"))))
        advanceUntilIdle()

        model.open("daily")

        assertEquals(MemoryUiState.Loading, model.state.value)
        assertTrue(model.everLoaded.value)
    }

    @Test
    fun `a failure that has never succeeded still has nothing behind it`() = runTest {
        val model = vm(FakeQueryClient(NetworkOutcome.Timeout, listing(file("USER.md"))))
        advanceUntilIdle()

        // What decides is whether a listing ever arrived, not how many requests preceded
        // this one — a timeout on arrival has no chrome to sit under, and neither does the
        // retry after it.
        assertEquals(MemoryUiState.TimedOut, model.state.value)
        assertFalse(model.everLoaded.value)

        model.retry()
        assertFalse(model.everLoaded.value)

        advanceUntilIdle()
        assertTrue(model.everLoaded.value)
    }

    @Test
    fun `a folder that fails after a listing keeps what is behind it`() = runTest {
        val model = vm(FakeQueryClient(listing(file("MEMORY.md")), NetworkOutcome.Timeout))
        advanceUntilIdle()

        model.open("daily")
        advanceUntilIdle()

        // The listing is gone from the state, but the pinned row and folder header it left
        // on screen are still true, so the notice stays inside them.
        assertEquals(MemoryUiState.TimedOut, model.state.value)
        assertTrue(model.everLoaded.value)
    }

    @Test
    fun `sync memory hit starts Loaded with everLoaded pinned and refreshing true then swaps fresh data`() =
        runTest {
            val cached = listingDto(file("MEMORY.md"), file("notes.md"))
            val gate = CompletableDeferred<Unit>()
            val client = FakeQueryClient(
                listing(file("MEMORY.md"), file("SOUL.md"), file("fresh.md")),
            ).apply {
                memoryHits["list" to emptyMap()] = CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
                getGate = gate
            }

            val model = vm(client)

            assertTrue(model.everLoaded.value)
            assertTrue(model.refreshing.value)
            assertEquals(listOf("MEMORY.md"), model.pinned.value.map { it.name })
            assertEquals(
                listOf("notes.md"),
                (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
            )

            gate.complete(Unit)
            advanceUntilIdle()

            assertFalse(model.refreshing.value)
            assertEquals(listOf("MEMORY.md", "SOUL.md"), model.pinned.value.map { it.name })
            assertEquals(
                listOf("fresh.md"),
                (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
            )
        }

    @Test
    fun `disk hit emits Loaded before network completes then swaps fresh data`() = runTest {
        val cached = listingDto(file("MEMORY.md"), file("disk.md"))
        val gate = CompletableDeferred<Unit>()
        val client = FakeQueryClient(
            listing(file("MEMORY.md"), file("fresh.md")),
        ).apply {
            diskHits["list" to emptyMap()] = CachedQuery(cached, fixedNow.minusSeconds(120).toEpochMilli())
            getGate = gate
        }

        val model = vm(client)
        assertFalse(model.everLoaded.value)
        assertFalse(model.refreshing.value)

        runCurrent()

        assertTrue(model.everLoaded.value)
        assertTrue(model.refreshing.value)
        assertEquals(listOf("MEMORY.md"), model.pinned.value.map { it.name })
        assertEquals(
            listOf("disk.md"),
            (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
        )

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(model.refreshing.value)
        assertEquals(
            listOf("fresh.md"),
            (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
        )
    }

    @Test
    fun `opening uncached folder clears prior rows while up to cached root restores without blanking`() =
        runTest {
            val client = FakeQueryClient(
                listing(dir("daily"), file("MEMORY.md")),
                listing(file("2026.md")),
                listing(dir("daily"), file("MEMORY.md"), file("extra.md")),
            ).apply {
                cacheMemoryOnSuccess = true
            }
            val model = vm(client)
            advanceUntilIdle()

            model.open("daily")
            assertEquals("daily", model.path.value)
            assertEquals(MemoryUiState.Loading, model.state.value)
            assertTrue(model.everLoaded.value)
            assertFalse(model.refreshing.value)

            advanceUntilIdle()
            assertEquals(
                listOf("2026.md"),
                (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
            )

            val upGate = CompletableDeferred<Unit>()
            client.getGate = upGate

            assertTrue(model.up())
            assertEquals("", model.path.value)
            assertTrue(model.refreshing.value)
            assertEquals(listOf("MEMORY.md"), model.pinned.value.map { it.name })
            assertEquals(
                listOf("daily"),
                (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
            )

            upGate.complete(Unit)
            advanceUntilIdle()

            assertFalse(model.refreshing.value)
            assertEquals(
                listOf("daily", "extra.md"),
                (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
            )
        }

    @Test
    fun `restore into cached folder populates rows from disk without blanking and preserves pinned`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val client = FakeQueryClient(
                listing(dir("daily"), file("MEMORY.md")),
                listing(file("fresh-archive.md")),
            )
            val model = vm(client)
            advanceUntilIdle()

            client.diskHits["list" to mapOf("path" to "daily/archive")] = CachedQuery(
                listingDto(file("cached-archive.md"), path = "daily/archive"),
                fixedNow.minusSeconds(60).toEpochMilli(),
            )
            client.getGate = gate

            model.restore("daily/archive")
            runCurrent()

            assertEquals("daily/archive", model.path.value)
            assertTrue(model.refreshing.value)
            assertEquals(listOf("MEMORY.md"), model.pinned.value.map { it.name })
            assertEquals(
                listOf("cached-archive.md"),
                (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
            )

            gate.complete(Unit)
            advanceUntilIdle()

            assertFalse(model.refreshing.value)
            assertEquals(
                listOf("fresh-archive.md"),
                (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
            )
        }

    @Test
    fun `not_found evicts cached folder and surfaces missing state without emitting toast`() =
        runTest {
            val goneParams = mapOf("path" to "gone")
            val notFound = NetworkOutcome.HttpFailure(
                status = 404,
                error = ApiError(code = "not_found", message = "No such directory: gone"),
            ) as NetworkOutcome<Any>
            val client = FakeQueryClient(
                listing(dir("gone"), file("MEMORY.md")),
                notFound,
                listing(file("recreated.md")),
            ).apply {
                memoryHits["list" to goneParams] = CachedQuery(
                    listingDto(file("stale.md"), path = "gone"),
                    fixedNow.minusSeconds(60).toEpochMilli(),
                )
                diskHits["list" to goneParams] = CachedQuery(
                    listingDto(file("stale.md"), path = "gone"),
                    fixedNow.minusSeconds(60).toEpochMilli(),
                )
            }
            val model = vm(client)
            val errors = mutableListOf<String>()
            val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
                model.refreshErrors.collect { errors += it }
            }
            advanceUntilIdle()

            model.open("gone")
            advanceUntilIdle()
            collector.cancel()

            assertEquals(listOf("list" to goneParams), client.evicted)
            assertFalse(client.memoryHits.containsKey("list" to goneParams))
            assertFalse(client.diskHits.containsKey("list" to goneParams))
            assertEquals(MemoryUiState.Failed("No such directory: gone"), model.state.value)
            assertFalse(model.refreshing.value)
            assertTrue(errors.isEmpty())

            // Retrying after eviction does not resurrect stale rows and queries live again.
            model.retry()
            assertEquals(MemoryUiState.Loading, model.state.value)
            advanceUntilIdle()
            assertEquals(
                listOf("recreated.md"),
                (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
            )
        }

    @Test
    fun `warm load offline keeps cached rows clears refreshing and emits Offline error`() = runTest {
        val cached = listingDto(file("MEMORY.md"), file("cached.md"))
        val client = FakeQueryClient(NetworkOutcome.Offline).apply {
            memoryHits["list" to emptyMap()] = CachedQuery(cached, fixedNow.minusSeconds(120).toEpochMilli())
        }
        val model = vm(client)
        val errors = mutableListOf<String>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
            model.refreshErrors.collect { errors += it }
        }

        advanceUntilIdle()
        collector.cancel()

        assertEquals(
            listOf("cached.md"),
            (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
        )
        assertFalse(model.refreshing.value)
        assertEquals(listOf("Offline · updated 2 min ago"), errors)
    }

    @Test
    fun `warm load timeout in subfolder keeps cached rows clears refreshing and emits refresh error`() =
        runTest {
            val timeoutFailure = NetworkOutcome.HttpFailure(
                status = 504,
                error = ApiError(code = "agent_timeout", message = "Timed out"),
            ) as NetworkOutcome<Any>
            val client = FakeQueryClient(
                listing(dir("daily")),
                timeoutFailure,
            ).apply {
                diskHits["list" to mapOf("path" to "daily")] = CachedQuery(
                    listingDto(file("entry.md"), path = "daily"),
                    fixedNow.minusSeconds(180).toEpochMilli(),
                )
            }
            val model = vm(client)
            val errors = mutableListOf<String>()
            val collector = launch(UnconfinedTestDispatcher(testScheduler)) {
                model.refreshErrors.collect { errors += it }
            }
            advanceUntilIdle()

            model.open("daily")
            advanceUntilIdle()
            collector.cancel()

            assertEquals(
                listOf("entry.md"),
                (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
            )
            assertFalse(model.refreshing.value)
            assertEquals(listOf("Couldn't refresh · updated 3 min ago"), errors)
        }

    @Test
    fun `retry while showing cached listing refreshes without blanking to Loading`() = runTest {
        val cached = listingDto(file("cached.md"))
        val client = FakeQueryClient(
            NetworkOutcome.Offline,
            listing(file("fresh.md")),
        ).apply {
            diskHits["list" to emptyMap()] = CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
        }
        val model = vm(client)
        advanceUntilIdle()

        assertEquals(
            listOf("cached.md"),
            (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
        )
        assertFalse(model.refreshing.value)

        val retryGate = CompletableDeferred<Unit>()
        client.getGate = retryGate
        model.retry()
        runCurrent()

        assertEquals(
            listOf("cached.md"),
            (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
        )
        assertTrue(model.refreshing.value)

        // Repeated retry while already refreshing is ignored.
        model.retry()
        runCurrent()
        assertEquals(2, client.calls.size)

        retryGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            listOf("fresh.md"),
            (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
        )
        assertFalse(model.refreshing.value)
    }

    @Test
    fun `missing session while cached listing is loaded stops refreshing and keeps cached rows`() =
        runTest {
            val cached = listingDto(file("cached.md"))
            val client = FakeQueryClient(listing(file("unused.md"))).apply {
                memoryHits["list" to emptyMap()] = CachedQuery(cached, fixedNow.minusSeconds(60).toEpochMilli())
            }
            val model = vm(client, repo = FakeSession(null))
            advanceUntilIdle()

            assertEquals(
                listOf("cached.md"),
                (model.state.value as MemoryUiState.Loaded).rows.map { it.name },
            )
            assertFalse(model.refreshing.value)
            assertTrue(client.calls.isEmpty())
        }
}
