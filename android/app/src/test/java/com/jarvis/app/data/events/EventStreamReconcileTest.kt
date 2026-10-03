package com.jarvis.app.data.events

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.cache.SendState
import com.jarvis.app.data.chat.HistoryApi
import com.jarvis.app.data.chat.HistoryPage
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.ConfirmationPayload
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [EventStream.reconcileOpenMessages] — an update the app never saw (a block's resolution, a ✓✓
 * stamp), corrected on reconnect. `since_id` catch-up cannot find these on its own (an update
 * bumps `updated_at`, never `id`), which is exactly the gap this closes. Tested the same way [EventStreamTest] tests
 * [EventStream.catchUp]: no socket, `internal` visibility.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EventStreamReconcileTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var history: FakeReconcileHistoryApi
    private lateinit var stream: EventStream

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
        cache = RoomMessageCache(db, cacheDir = { error("no discard in this file's fixtures") })
        history = FakeReconcileHistoryApi()
        stream = EventStream(cache, history, session(), ChatEventHandler(cache))
    }

    @After
    fun tearDown() = db.close()

    private fun liveConfirmation(callbackId: String) =
        ConfirmationBlock(ConfirmationPayload(callbackId, body = "Delete the file?"), summary = "Delete the file?")

    private fun resolvedConfirmation(callbackId: String, state: String) =
        ConfirmationBlock(ConfirmationPayload(callbackId, body = "Delete the file?"), summary = "Delete the file?", state = state)

    private fun agentMessage(id: Int, block: ConfirmationBlock?) = Message(
        id = id,
        role = Role.ASSISTANT,
        createdAt = "2026-07-11T12:00:00Z",
        text = "Delete the file?",
        blocks = listOfNotNull(block),
    )

    private fun userMessage(id: Int, clientMsgId: String, deliveredAt: String? = null) = Message(
        id = id,
        role = Role.USER,
        createdAt = "2026-09-23T23:15:17Z",
        text = "all good?",
        clientMsgId = clientMsgId,
        deliveredAt = deliveredAt,
    )

    /** A send the hub accepted while no stream was attached: staged, then adopted off the 201 —
     * which never carries `delivered_at`, since the agent cannot have polled it yet. */
    private suspend fun sentWhileDetached(id: Int, clientMsgId: String) {
        cache.stageOutgoing(clientMsgId, "all good?")
        cache.adopt(userMessage(id, clientMsgId))
    }

    private suspend fun sendState(id: Int) = db.messages().findByServerId(id)?.sendState

    private suspend fun storedState(id: Int) =
        (db.messages().findByServerId(id)?.blocks?.single() as ConfirmationBlock).state

    @Test
    fun `a resolution missed while offline locks the block on reconnect`() = runTest {
        cache.merge(listOf(agentMessage(5, liveConfirmation("cb_1"))))
        history.enqueue(page(agentMessage(5, resolvedConfirmation("cb_1", "confirmed"))))

        stream.reconcileOpenMessages("https://hub.example", "tok")

        assertEquals("confirmed", storedState(5))
        assertEquals("before_id composes to id + 1, limit 1", listOf(6 to 1), history.calls)
    }

    @Test
    fun `an expiry PATCH missed offline arrives by the same route`() = runTest {
        // No second path exists for a missed TTL sweep — the confirmation card in the fixture
        // above stands for any block still `state: null`, expiry included.
        cache.merge(listOf(agentMessage(9, liveConfirmation("cb_2"))))
        history.enqueue(page(agentMessage(9, resolvedConfirmation("cb_2", "expired"))))

        stream.reconcileOpenMessages("https://hub.example", "tok")

        assertEquals("expired", storedState(9))
    }

    @Test
    fun `nothing unresolved means no fetch at all`() = runTest {
        cache.merge(listOf(agentMessage(1, resolvedConfirmation("cb_3", "cancelled"))))

        stream.reconcileOpenMessages("https://hub.example", "tok")

        assertEquals(emptyList<Pair<Int, Int>>(), history.calls)
    }

    @Test
    fun `a message with no block at all is never a candidate`() = runTest {
        cache.merge(listOf(agentMessage(2, block = null)))

        stream.reconcileOpenMessages("https://hub.example", "tok")

        assertEquals(emptyList<Pair<Int, Int>>(), history.calls)
    }

    @Test
    fun `a ✓✓ missed while detached heals on the next pass`() = runTest {
        sentWhileDetached(1724, "c_1")
        history.enqueue(page(userMessage(1724, "c_1", deliveredAt = "2026-09-23T23:15:17Z")))

        stream.reconcileOpenMessages("https://hub.example", "tok")

        assertEquals(SendState.DELIVERED.name, sendState(1724))
        assertEquals(listOf(1725 to 1), history.calls)
    }

    @Test
    fun `a send the agent has not taken yet stays at ✓ and stays open`() = runTest {
        sentWhileDetached(30, "c_2")
        history.enqueue(page(userMessage(30, "c_2")), page(userMessage(30, "c_2")))

        stream.reconcileOpenMessages("https://hub.example", "tok")
        stream.reconcileOpenMessages("https://hub.example", "tok")

        assertEquals("✓ is the truth until the hub stamps it", SendState.SENT.name, sendState(30))
        assertEquals("still asked again on the next pass", listOf(31 to 1, 31 to 1), history.calls)
    }

    @Test
    fun `a delivered send is final and never refetched`() = runTest {
        cache.merge(listOf(userMessage(40, "c_3", deliveredAt = "2026-09-23T23:15:17Z")))

        stream.reconcileOpenMessages("https://hub.example", "tok")

        assertEquals(emptyList<Pair<Int, Int>>(), history.calls)
    }

    @Test
    fun `a stuck ✓ and a live block are reconciled by the one pass, in id order`() = runTest {
        cache.merge(listOf(agentMessage(12, liveConfirmation("cb_9"))))
        sentWhileDetached(7, "c_4")
        history.enqueue(
            page(userMessage(7, "c_4", deliveredAt = "2026-09-23T23:15:17Z")),
            page(agentMessage(12, resolvedConfirmation("cb_9", "confirmed"))),
        )

        stream.reconcileOpenMessages("https://hub.example", "tok")

        assertEquals(SendState.DELIVERED.name, sendState(7))
        assertEquals("confirmed", storedState(12))
        assertEquals(listOf(8 to 1, 13 to 1), history.calls)
    }

    @Test
    fun `a failed refetch is skipped, not thrown — the next reconnect's pass retries`() = runTest {
        cache.merge(listOf(agentMessage(5, liveConfirmation("cb_1"))))
        history.enqueue(NetworkOutcome.Unreachable)

        stream.reconcileOpenMessages("https://hub.example", "tok")

        assertEquals("left exactly as it was", null, storedState(5))
    }

    @Test
    fun `two stale blocks are refetched independently, in id order`() = runTest {
        // Inserted HIGHEST serverId first, deliberately reversed from ascending — a plain rowid
        // table scan with no ORDER BY returns insertion order, so merging id-ascending first would
        // let this pass by coincidence even without MessageDao.openCandidates's own ORDER BY. Reversing
        // the insert is what makes the asserted call order below prove the DAO's ordering rather
        // than the insertion order underneath it.
        cache.merge(
            listOf(
                agentMessage(11, liveConfirmation("cb_2")),
                agentMessage(5, liveConfirmation("cb_1")),
            ),
        )
        history.enqueue(
            page(agentMessage(5, resolvedConfirmation("cb_1", "confirmed"))),
            page(agentMessage(11, resolvedConfirmation("cb_2", "cancelled"))),
        )

        stream.reconcileOpenMessages("https://hub.example", "tok")

        assertEquals("confirmed", storedState(5))
        assertEquals("cancelled", storedState(11))
        assertEquals(listOf(6 to 1, 12 to 1), history.calls)
    }
}

// -------------------------------------------------------------------------- fakes

private fun page(vararg messages: Message, hasMore: Boolean = false) =
    NetworkOutcome.Success(HistoryPage(messages.toList(), hasMore))

private class FakeReconcileHistoryApi : HistoryApi {
    val calls = mutableListOf<Pair<Int, Int>>() // (beforeId, limit) of each page() call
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
        beforeId?.let { calls += (it to limit) }
        return outcomes.removeFirst()
    }
}

private fun session(): SessionRepository = object : SessionRepository {
    override suspend fun resolveStartup() = error("unused")
    override suspend fun currentSession() = ActiveSession(
        Connection(baseUrl = "https://hub.example", userId = "u", displayName = "U", deviceId = "d"),
        token = "tok",
    )
    override suspend fun signIn(baseUrl: String, username: String, password: String, deviceName: String): Nothing =
        error("unused")
    override suspend fun signOut() {}
}
