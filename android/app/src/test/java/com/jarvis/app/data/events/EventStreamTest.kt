package com.jarvis.app.data.events

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.chat.HistoryApi
import com.jarvis.app.data.chat.HistoryPage
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The refetch-then-attach catch-up ([EventStream.catchUp]) — the reconnect half that closes
 * the gap of events published while we were disconnected — plus [EventStream.reconnected]'s
 * silence guard through a sustained outage. Tested without a socket; the attach itself (the
 * blocking read loop, and so [EventStream.reconnected] actually firing) is integration and is
 * verified on-device.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EventStreamTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var history: FakeHistoryApi
    private lateinit var stream: EventStream

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatDatabase::class.java,
        ).allowMainThreadQueries()
            // Room's suspend DAO calls otherwise hop onto its own executor threads, invisible to
            // the silence test's `advanceTimeBy`/`runCurrent` below — see `ChatViewModelTest`'s
            // own note on the identical fix for the identical race.
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        cache = RoomMessageCache(db, cacheDir = { error("no discard in this file's fixtures") })
        history = FakeHistoryApi()
        stream = EventStream(cache, history, session(), ChatEventHandler(cache))
    }

    @After
    fun tearDown() = db.close()

    private fun serverMessage(id: Int, text: String = "m$id") =
        Message(id = id, role = Role.ASSISTANT, createdAt = "2026-07-11T12:00:00Z", text = text)

    private suspend fun texts() = db.messages().all().map { it.text }

    @Test
    fun `an empty cache catches up nothing — the initial load owns the first fetch`() = runTest {
        stream.catchUp("https://hub.example", "tok")

        assertEquals(0, db.messages().count())
        assertEquals("no cursor to fetch from", 0, history.calls.size)
    }

    @Test
    fun `catch-up fetches since the newest synced id and merges the gap`() = runTest {
        cache.merge(listOf(serverMessage(5)))
        history.enqueue(page(serverMessage(6), serverMessage(7)))

        stream.catchUp("https://hub.example", "tok")

        assertEquals(listOf("m5", "m6", "m7"), texts())
        assertEquals(listOf(5), history.calls)
    }

    @Test
    fun `catch-up walks forward while has_more`() = runTest {
        cache.merge(listOf(serverMessage(5)))
        history.enqueue(
            page(serverMessage(6), serverMessage(7), hasMore = true),
            page(serverMessage(8)),
        )

        stream.catchUp("https://hub.example", "tok")

        assertEquals(listOf("m5", "m6", "m7", "m8"), texts())
        assertEquals(listOf(5, 7), history.calls)
    }

    @Test
    fun `a fetch failure stops the catch-up rather than looping — the next reconnect retries`() = runTest {
        cache.merge(listOf(serverMessage(5)))
        history.enqueue(NetworkOutcome.Unreachable)

        stream.catchUp("https://hub.example", "tok")

        assertEquals("kept what it had; did not throw", listOf("m5"), texts())
    }

    // `run()`'s attach step is integration (see the class doc above) — a malformed base URL
    // makes `listen()` fail synchronously in URI parsing, before any socket is touched, which is
    // what lets this drive several rounds of `run()`'s own reconnect loop, under virtual time,
    // with nothing real to connect to. Every round runs `catchUp`/`reconcile` to completion (here
    // trivially — the cache is empty, so they short-circuit) and still emits nothing, because the
    // emit is gated on the attach `listen()` never reaches. That is the regression guard: neither
    // catch-up step can tell a real outage from a moment the hub is back, so the signal cannot
    // live on them — [EventStream.catchUp] and [EventStream.reconcileUnresolvedBlocks] return
    // normally on failure exactly as they do on success.
    @Test
    fun `reconnected stays silent through a sustained outage — only a real attach fires it`() = runTest {
        val flakyStream = EventStream(cache, history, session(baseUrl = "https://hub example"), ChatEventHandler(cache))
        val emissions = mutableListOf<Unit>()
        val collectJob = launch { flakyStream.reconnected.collect { emissions += it } }
        val runJob = launch { flakyStream.run() }

        advanceTimeBy(9_000) // several RECONNECT_DELAY_MS-spaced retries, all failing at listen()
        runCurrent()

        assertEquals("no attach ever succeeded", emptyList<Unit>(), emissions)
        runJob.cancel()
        collectJob.cancel()
    }
}

// -------------------------------------------------------------------------- fakes

private fun page(vararg messages: Message, hasMore: Boolean = false) =
    NetworkOutcome.Success(HistoryPage(messages.toList(), hasMore))

private class FakeHistoryApi : HistoryApi {
    val calls = mutableListOf<Int>() // the since_id of each page() call
    private val outcomes = ArrayDeque<NetworkOutcome<HistoryPage>>()

    fun enqueue(vararg os: NetworkOutcome<HistoryPage>) {
        os.forEach { outcomes.addLast(it) }
    }

    override suspend fun page(
        baseUrl: String,
        token: String,
        sinceId: Int?,
        beforeId: Int?,
        limit: Int,
    ): NetworkOutcome<HistoryPage> {
        sinceId?.let { calls += it }
        return outcomes.removeFirst()
    }
}

private fun session(baseUrl: String = "https://hub.example"): SessionRepository = object : SessionRepository {
    override suspend fun resolveStartup() = error("unused")
    override suspend fun currentSession() = ActiveSession(
        Connection(baseUrl = baseUrl, userId = "u", displayName = "U", deviceId = "d"),
        token = "tok",
    )
    override suspend fun signIn(baseUrl: String, username: String, password: String, deviceName: String): Nothing =
        error("unused")
    override suspend fun signOut() {}
}
