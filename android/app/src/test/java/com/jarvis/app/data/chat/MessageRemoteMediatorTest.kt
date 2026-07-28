package com.jarvis.app.data.chat

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadType
import androidx.paging.PagingConfig
import androidx.paging.PagingState
import androidx.paging.RemoteMediator
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.cache.SendState
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.Connection
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The mediator's REFRESH — the ported sync/catch-up/recover, which is the highest-value
 * behaviour in the slice and the easiest to get subtly wrong.
 *
 * Robolectric with the real cache, because the thing under test is what REFRESH does *to
 * the cache* — a fake cache would let a wrong merge or a wrong wipe pass unseen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalPagingApi::class)
class MessageRemoteMediatorTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private lateinit var history: FakeHistoryApi
    private lateinit var mediator: MessageRemoteMediator

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
        cache = RoomMessageCache(db, cacheDir = { error("no discard in this file's fixtures") })
        history = FakeHistoryApi()
        mediator = MessageRemoteMediator(cache, history, signedInSession())
    }

    @After
    fun tearDown() = db.close()

    // ------------------------------------------------------------------ helpers

    private fun serverMessage(id: Int, text: String = "m$id") =
        Message(id = id, role = Role.ASSISTANT, createdAt = "2026-07-11T12:00:00Z", text = text)

    private suspend fun refresh() = mediator.load(LoadType.REFRESH, emptyState())

    private suspend fun append() = mediator.load(LoadType.APPEND, emptyState())

    private suspend fun texts() = db.messages().all().map { it.text }

    // ------------------------------------------------------------------ REFRESH

    @Test
    fun `an empty cache loads the newest page with no cursor`() = runTest {
        history.enqueue(page(serverMessage(1), serverMessage(2)))

        val result = refresh()

        assertTrue(result is RemoteMediator.MediatorResult.Success)
        assertEquals(listOf("m1", "m2"), texts())
        assertEquals("the cold-start fetch carries no cursor", Call(null, null), history.calls.single())
    }

    @Test
    fun `a populated cache catches up from its newest synced id`() = runTest {
        cache.merge(listOf(serverMessage(5)))
        history.enqueue(page(serverMessage(6), serverMessage(7)))

        refresh()

        assertEquals(listOf("m5", "m6", "m7"), texts())
        assertEquals("catch-up anchors on the newest synced id", Call(sinceId = 5, beforeId = null), history.calls.single())
    }

    @Test
    fun `catch-up walks forward while has_more`() = runTest {
        cache.merge(listOf(serverMessage(5)))
        history.enqueue(
            page(serverMessage(6), serverMessage(7), hasMore = true),
            page(serverMessage(8)),
        )

        refresh()

        assertEquals(listOf("m5", "m6", "m7", "m8"), texts())
        // has_more means "still behind": ask again from the last id we received.
        assertEquals(listOf(Call(5, null), Call(7, null)), history.calls)
    }

    @Test
    fun `a 400 on the anchor rebuilds from the newest page, keeping unsent rows`() = runTest {
        cache.merge(listOf(serverMessage(5)))
        cache.stageOutgoing("req-1", "never sent")
        cache.markFailed("req-1")

        // The anchor names a message the hub no longer has (a rebuilt box), then the reload.
        history.enqueue(
            NetworkOutcome.HttpFailure(400, null),
            page(serverMessage(9), serverMessage(10)),
        )

        val result = refresh()

        assertTrue(result is RemoteMediator.MediatorResult.Success)
        // The stale synced row (m5) is gone; the unsent row and the fresh page remain.
        assertEquals(listOf("m9", "m10", "never sent"), texts())
        assertTrue(db.messages().all().any { it.sendState == SendState.FAILED.name })
        assertNull("the reload fetches the newest page, no cursor", history.calls.last().sinceId)
    }

    @Test
    fun `a non-400 failure surfaces as an error`() = runTest {
        history.enqueue(NetworkOutcome.HttpFailure(500, null))

        assertTrue(refresh() is RemoteMediator.MediatorResult.Error)
    }

    // ------------------------------------------------------------------ APPEND (backfill)

    @Test
    fun `APPEND pages older history via before_id, anchored on the oldest synced id`() = runTest {
        cache.merge(listOf(serverMessage(5), serverMessage(6)))
        history.enqueue(page(serverMessage(3), serverMessage(4)))

        val result = append()

        assertTrue(result is RemoteMediator.MediatorResult.Success)
        assertEquals(listOf("m3", "m4", "m5", "m6"), texts())
        assertEquals("scroll-back anchors on the oldest synced id", Call(sinceId = null, beforeId = 5), history.calls.single())
    }

    @Test
    fun `has_more on a backfill page leaves pagination open`() = runTest {
        cache.merge(listOf(serverMessage(5)))
        history.enqueue(page(serverMessage(3), serverMessage(4), hasMore = true))

        val success = append() as RemoteMediator.MediatorResult.Success

        assertFalse("more history remains older than this page", success.endOfPaginationReached)
    }

    @Test
    fun `each APPEND anchors further back, walking the thread a page at a time`() = runTest {
        cache.merge(listOf(serverMessage(5)))
        history.enqueue(
            page(serverMessage(3), serverMessage(4), hasMore = true),
            page(serverMessage(1), serverMessage(2)),
        )

        val first = append() as RemoteMediator.MediatorResult.Success
        val second = append() as RemoteMediator.MediatorResult.Success

        assertFalse("the first page is not the top", first.endOfPaginationReached)
        assertTrue("the second page is the top", second.endOfPaginationReached)
        // The second call anchors on the OLDEST of what the first page merged (3), not the
        // original cursor — this is the cursor advancing on its own, page by page.
        assertEquals(listOf(Call(null, 5), Call(null, 3)), history.calls)
        assertEquals(listOf("m1", "m2", "m3", "m4", "m5"), texts())
    }

    @Test
    fun `a backfill page with no has_more reaches the top of history`() = runTest {
        cache.merge(listOf(serverMessage(5)))
        history.enqueue(page(serverMessage(4)))

        val success = append() as RemoteMediator.MediatorResult.Success

        assertTrue(success.endOfPaginationReached)
        assertEquals(listOf("m4", "m5"), texts())
    }

    @Test
    fun `an empty backfill page reaches the top and adds nothing`() = runTest {
        cache.merge(listOf(serverMessage(5)))
        history.enqueue(page())

        val success = append() as RemoteMediator.MediatorResult.Success

        assertTrue(success.endOfPaginationReached)
        assertEquals(listOf("m5"), texts())
    }

    @Test
    fun `an empty cache reports end of pagination and hits no network`() = runTest {
        val success = append() as RemoteMediator.MediatorResult.Success

        assertTrue(success.endOfPaginationReached)
        assertTrue("nothing to page back from, so no fetch", history.calls.isEmpty())
    }

    @Test
    fun `a 400 on before_id rebuilds from the newest page, keeping unsent rows`() = runTest {
        cache.merge(listOf(serverMessage(5)))
        cache.stageOutgoing("req-1", "never sent")
        cache.markFailed("req-1")

        // The before_id names a message the hub no longer has (a rebuilt box), then the reload.
        history.enqueue(
            NetworkOutcome.HttpFailure(400, null),
            page(serverMessage(9), serverMessage(10)),
        )

        val result = append()

        assertTrue(result is RemoteMediator.MediatorResult.Success)
        assertEquals(listOf("m9", "m10", "never sent"), texts())
        assertTrue(db.messages().all().any { it.sendState == SendState.FAILED.name })
        // The backfill carried before_id; the reload carries no cursor at all.
        assertEquals(listOf(Call(null, 5), Call(null, null)), history.calls)
    }

    @Test
    fun `a non-400 failure on backfill surfaces as an error`() = runTest {
        cache.merge(listOf(serverMessage(5)))
        history.enqueue(NetworkOutcome.HttpFailure(500, null))

        assertTrue(append() is RemoteMediator.MediatorResult.Error)
    }

    @Test
    fun `an unsent row does not become the backfill cursor`() = runTest {
        cache.merge(listOf(serverMessage(5), serverMessage(6)))
        cache.stageOutgoing("req-2", "queued")  // serverId null — the newest row, but the hub never saw it
        history.enqueue(page(serverMessage(3)))

        append()

        assertEquals("the cursor is the oldest SYNCED id, never a client-minted one", 5, history.calls.single().beforeId)
    }

    // ------------------------------------------------------------------ the other two edges

    @Test
    fun `PREPEND is a no-op — the live tail arrives over SSE, not by paging`() = runTest {
        cache.merge(listOf(serverMessage(5)))

        val success = mediator.load(LoadType.PREPEND, emptyState()) as RemoteMediator.MediatorResult.Success

        assertTrue(success.endOfPaginationReached)
        assertTrue("nothing newer than index 0 to fetch", history.calls.isEmpty())
    }

    @Test
    fun `REFRESH leaves pagination open so scroll-back can run`() = runTest {
        history.enqueue(page(serverMessage(1), serverMessage(2)))

        val result = refresh() as RemoteMediator.MediatorResult.Success

        // A REFRESH reporting endOfPaginationReached would mark BOTH edges ended, and Paging
        // would never call APPEND — backfill would silently never fire. APPEND detects the true
        // top of history instead.
        assertFalse(result.endOfPaginationReached)
    }
}

// -------------------------------------------------------------------------- fakes

private fun page(vararg messages: Message, hasMore: Boolean = false) =
    NetworkOutcome.Success(HistoryPage(messages.toList(), hasMore))

private data class Call(val sinceId: Int?, val beforeId: Int?)

private class FakeHistoryApi : HistoryApi {
    val calls = mutableListOf<Call>()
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
        calls += Call(sinceId, beforeId)
        return outcomes.removeFirst()
    }
}

private fun signedInSession(): SessionRepository = object : SessionRepository {
    private val session = ActiveSession(
        Connection(baseUrl = "https://hub.example", userId = "u", displayName = "U", deviceId = "d"),
        token = "tok",
    )

    override suspend fun resolveStartup() = error("unused")
    override suspend fun currentSession() = session
    override suspend fun signIn(baseUrl: String, username: String, password: String, deviceName: String): Nothing =
        error("unused")
    override suspend fun signOut() {}
}

@OptIn(ExperimentalPagingApi::class)
private fun emptyState() = PagingState<Int, CachedMessage>(
    pages = emptyList(),
    anchorPosition = null,
    config = PagingConfig(pageSize = 50),
    leadingPlaceholderCount = 0,
)
