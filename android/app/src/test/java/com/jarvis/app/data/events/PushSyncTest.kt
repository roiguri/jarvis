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
 * [EventStream.syncOnce] — the closed-app tickle's own entry point: no ViewModel, no live
 * socket, just the same refetch [EventStream.run] does before attaching, reached with only a
 * [SessionRepository]/[MessageCache]/[HistoryApi]. The database here is built WITHOUT
 * `allowMainThreadQueries()` — unlike [EventStreamTest]/[EventStreamReconcileTest], which use it
 * out of convenience for a foreground-only path. A blocking Room call that slipped onto
 * Robolectric's main-looper thread would fail this suite loudly, which is the whole point:
 * [syncOnce] runs from a background scope with no ViewModel to trust for that already.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushSyncTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var history: FakeSyncHistoryApi

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatDatabase::class.java,
        ).build() // no allowMainThreadQueries — see class doc
        cache = RoomMessageCache(db, cacheDir = { error("no discard in this file's fixtures") })
        history = FakeSyncHistoryApi()
    }

    @After
    fun tearDown() = db.close()

    private fun stream(hasSession: Boolean = true) =
        EventStream(cache, history, session(hasSession), ChatEventHandler(cache))

    private fun serverMessage(id: Int, role: Role = Role.ASSISTANT, text: String = "m$id") =
        Message(id = id, role = role, createdAt = "2026-07-11T12:00:00Z", text = text)

    @Test
    fun `pulls a since_id page off the main thread and merges it into the cache`() = runTest {
        cache.merge(listOf(serverMessage(5)))
        history.enqueue(page(serverMessage(6), serverMessage(7)))

        val merged = stream().syncOnce()

        assertEquals(listOf(6, 7), merged.map { it.id })
        assertEquals(listOf(5), history.sinceCalls)
    }

    @Test
    fun `also reconciles a resolution missed while the app was closed`() = runTest {
        val live = ConfirmationBlock(ConfirmationPayload("cb_1", body = "Delete the file?"), summary = "Delete the file?")
        val resolved = live.copy(state = "confirmed")
        cache.merge(listOf(Message(id = 5, role = Role.ASSISTANT, createdAt = "2026-07-11T12:00:00Z", text = "?", blocks = listOf(live))))
        history.enqueue(page()) // catchUp's own since_id fetch — nothing new to merge
        history.enqueueBefore(page(Message(id = 5, role = Role.ASSISTANT, createdAt = "2026-07-11T12:00:00Z", text = "?", blocks = listOf(resolved))))

        stream().syncOnce()

        val stored = db.messages().findByServerId(5)?.blocks?.single() as ConfirmationBlock
        assertEquals("confirmed", stored.state)
    }

    @Test
    fun `also heals a ✓✓ missed while the app was closed`() = runTest {
        // A shade reply or a queued offline send that flushed with the app closed: the 201 is
        // adopted at ✓, and the stamp's live event had no stream to reach.
        cache.stageOutgoing("c_1", "all good?")
        cache.adopt(Message(id = 5, role = Role.USER, createdAt = "2026-07-11T12:00:00Z", text = "all good?", clientMsgId = "c_1"))
        history.enqueue(page()) // catchUp's own since_id fetch — nothing new to merge
        history.enqueueBefore(
            page(
                Message(
                    id = 5, role = Role.USER, createdAt = "2026-07-11T12:00:00Z", text = "all good?",
                    clientMsgId = "c_1", deliveredAt = "2026-07-11T12:00:01Z",
                ),
            ),
        )

        stream().syncOnce()

        assertEquals(SendState.DELIVERED.name, db.messages().findByServerId(5)?.sendState)
    }

    @Test
    fun `no session means no fetch and nothing returned`() = runTest {
        cache.merge(listOf(serverMessage(5)))

        val merged = stream(hasSession = false).syncOnce()

        assertEquals(emptyList<Message>(), merged)
        assertEquals(emptyList<Int>(), history.sinceCalls)
    }

    @Test
    fun `an empty cache syncs nothing — the initial load owns the first fetch`() = runTest {
        val merged = stream().syncOnce()

        assertEquals(emptyList<Message>(), merged)
    }
}

// -------------------------------------------------------------------------- fakes

private fun page(vararg messages: Message, hasMore: Boolean = false) =
    NetworkOutcome.Success(HistoryPage(messages.toList(), hasMore))

private class FakeSyncHistoryApi : HistoryApi {
    val sinceCalls = mutableListOf<Int>()
    private val sinceOutcomes = ArrayDeque<NetworkOutcome<HistoryPage>>()
    private val beforeOutcomes = ArrayDeque<NetworkOutcome<HistoryPage>>()

    fun enqueue(vararg os: NetworkOutcome<HistoryPage>) {
        os.forEach { sinceOutcomes.addLast(it) }
    }

    fun enqueueBefore(vararg os: NetworkOutcome<HistoryPage>) {
        os.forEach { beforeOutcomes.addLast(it) }
    }

    override suspend fun page(
        baseUrl: String,
        token: String,
        sinceId: Int?,
        beforeId: Int?,
        limit: Int,
    ): NetworkOutcome<HistoryPage> {
        if (beforeId != null) return beforeOutcomes.removeFirst()
        sinceId?.let { sinceCalls += it }
        return sinceOutcomes.removeFirst()
    }
}

private fun session(hasSession: Boolean): SessionRepository = object : SessionRepository {
    override suspend fun resolveStartup() = error("unused")
    override suspend fun currentSession() = if (hasSession) {
        ActiveSession(
            Connection(baseUrl = "https://hub.example", userId = "u", displayName = "U", deviceId = "d"),
            token = "tok",
        )
    } else {
        null
    }
    override suspend fun signIn(baseUrl: String, username: String, password: String, deviceName: String): Nothing =
        error("unused")
    override suspend fun signOut() {}
}
