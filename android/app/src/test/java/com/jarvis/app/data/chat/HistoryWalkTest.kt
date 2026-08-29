package com.jarvis.app.data.chat

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The walk back to a searched message.
 *
 * Run against the **real** [RoomMessageCache], not a fake with a settable cursor: the whole
 * question is what the back cursor does after a merge, and a fake that answers that from a
 * field would be pinning the fake instead of the cache.
 *
 * What is pinned above all is the **single stop condition** — the back cursor must move —
 * because the obvious alternative, "stop when the page comes back empty", passes the easy test
 * and loops forever on the hard one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HistoryWalkTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            ChatDatabase::class.java,
        ).allowMainThreadQueries().build()
        cache = RoomMessageCache(db, cacheDir = { error("no discard in this file's fixtures") })
    }

    @After
    fun tearDown() = db.close()

    private fun message(id: Int) =
        Message(id = id, role = Role.USER, createdAt = "2026-08-06T10:00:00+00:00", text = "m$id")

    private fun page(vararg ids: Int, hasMore: Boolean = true) =
        NetworkOutcome.Success(HistoryPage(ids.map(::message), hasMore))

    /** Seeds the cache so its back cursor sits at [oldest]. */
    private suspend fun cachedDownTo(oldest: Int, newest: Int = oldest + 5) {
        cache.merge((oldest..newest).map(::message))
        assertEquals(oldest, cache.backCursor())
    }

    // ── reaching it ──────────────────────────────────────────────────────

    @Test
    fun `a target already cached needs no trip at all`() = runTest {
        cachedDownTo(40)
        val api = FakeHistoryApi()

        assertEquals(
            WalkOutcome.Reached,
            HistoryWalk(cache, api).ensureCached("u", "t", targetId = 42),
        )
        assertTrue(api.beforeIds.isEmpty())
    }

    @Test
    fun `it pages back until the target comes into range, and stops there`() = runTest {
        cachedDownTo(100, newest = 110)
        val api = FakeHistoryApi(page(95, 96), page(85, 86), page(75, 76), page(65, 66))

        val outcome = HistoryWalk(cache, api).ensureCached("u", "t", targetId = 70)

        assertEquals(WalkOutcome.Reached, outcome)
        // Four trips: the cursor reaches 75, which is still newer than the target, so it
        // pages once more to 65 and stops there. It does not keep walking past it.
        assertEquals(listOf(100, 95, 85, 75), api.beforeIds)
        assertEquals(65, cache.backCursor())
    }

    @Test
    fun `each trip pages from the cursor the last one left behind`() = runTest {
        cachedDownTo(50)
        val api = FakeHistoryApi(page(40), page(30), page(20))

        HistoryWalk(cache, api).ensureCached("u", "t", targetId = 25)

        assertEquals(listOf(50, 40, 30), api.beforeIds)
    }

    @Test
    fun `landing exactly on the target counts as reached`() = runTest {
        cachedDownTo(50)
        val api = FakeHistoryApi(page(30))

        assertEquals(
            WalkOutcome.Reached,
            HistoryWalk(cache, api).ensureCached("u", "t", targetId = 30),
        )
    }

    // ── the one stop condition ───────────────────────────────────────────

    @Test
    fun `an empty page stops the walk`() = runTest {
        cachedDownTo(50)
        val api = FakeHistoryApi(page(hasMore = false))

        assertEquals(
            WalkOutcome.OutOfReach,
            HistoryWalk(cache, api).ensureCached("u", "t", targetId = 10),
        )
        assertEquals(listOf(50), api.beforeIds)
    }

    @Test
    fun `a page holding nothing older than the cursor stops the walk too`() = runTest {
        // The rule "stop when the page is empty" misses this entirely: the hub answers with
        // rows, they merge, and the cursor does not move — so that rule asks forever. The hub
        // has no obligation to honour before_id perfectly for this to happen; a page of rows
        // the cache already holds does it.
        cachedDownTo(50, newest = 70)
        val api = FakeHistoryApi(page(60, 61), page(60, 61), page(60, 61))

        assertEquals(
            WalkOutcome.OutOfReach,
            HistoryWalk(cache, api).ensureCached("u", "t", targetId = 10),
        )
        assertEquals(listOf(50), api.beforeIds)
    }

    @Test
    fun `nothing cached at all is out of reach, not a walk from nowhere`() = runTest {
        val api = FakeHistoryApi(page(10))

        assertEquals(
            WalkOutcome.OutOfReach,
            HistoryWalk(cache, api).ensureCached("u", "t", targetId = 5),
        )
        assertTrue(api.beforeIds.isEmpty())
    }

    // ── failures are not the same as out of reach ────────────────────────

    @Test
    fun `a network failure is a failure, never out of reach`() = runTest {
        // The difference matters to the screen: out of reach is final and retrying changes
        // nothing, where a failure is worth offering again.
        for (failure in listOf(
            NetworkOutcome.Offline,
            NetworkOutcome.Timeout,
            NetworkOutcome.Unreachable,
            NetworkOutcome.UnexpectedBody,
            NetworkOutcome.HttpFailure(500, ApiError(code = "boom", message = "Server error")),
        )) {
            db.clearAllTables()
            cachedDownTo(50)
            val outcome = HistoryWalk(cache, FakeHistoryApi(failure))
                .ensureCached("u", "t", targetId = 10)

            assertTrue("$failure became $outcome", outcome is WalkOutcome.Failed)
            assertTrue((outcome as WalkOutcome.Failed).message.isNotBlank())
        }
    }

    @Test
    fun `a failure part-way keeps every page that had already merged`() = runTest {
        cachedDownTo(50)
        val api = FakeHistoryApi(page(40), page(30), NetworkOutcome.Timeout)

        val outcome = HistoryWalk(cache, api).ensureCached("u", "t", targetId = 5)

        assertTrue(outcome is WalkOutcome.Failed)
        // The trip is not undone: what it managed to fetch stays, so a retry resumes from 30
        // rather than starting the walk again from 50.
        assertEquals(30, cache.backCursor())
    }

    // ── the walk touches nothing else ────────────────────────────────────

    @Test
    fun `it never moves the read cursor`() = runTest {
        cachedDownTo(50)
        cache.markRead(52)
        val before = cache.lastReadId()

        HistoryWalk(cache, FakeHistoryApi(page(40), page(30)))
            .ensureCached("u", "t", targetId = 35)

        assertEquals(before, cache.lastReadId())
    }

    @Test
    fun `it never moves the sync anchor, so catch-up is unaffected`() = runTest {
        cachedDownTo(50, newest = 60)
        val before = cache.syncAnchor()

        HistoryWalk(cache, FakeHistoryApi(page(40), page(30)))
            .ensureCached("u", "t", targetId = 35)

        assertEquals(before, cache.syncAnchor())
    }

    private class FakeHistoryApi(private vararg val outcomes: Any) : HistoryApi {
        val beforeIds = mutableListOf<Int?>()
        private var index = 0

        override suspend fun page(
            baseUrl: String,
            token: String,
            sinceId: Int?,
            beforeId: Int?,
            limit: Int,
        ): NetworkOutcome<HistoryPage> {
            beforeIds += beforeId
            @Suppress("UNCHECKED_CAST")
            return outcomes[minOf(index++, outcomes.lastIndex)] as NetworkOutcome<HistoryPage>
        }
    }
}
