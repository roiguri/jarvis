package com.jarvis.app.data.cache

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [MessageCache.indexOf] — a message's absolute position in the paged read's order, which is
 * what a pager is re-anchored on to open the thread on a message far back.
 *
 * **The whole risk here is disagreement**: the counting predicate and `pagingSource`'s
 * `ORDER BY` are one fact written in two places (`MessageDao`'s own header records the same
 * hazard for the two thread orders). Off by one row and the thread opens beside the message
 * that was asked for, silently — so these tests read the index back out of the real paged
 * query rather than asserting a number computed the same way twice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MessageIndexTest {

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

    /** The thread as the paged read orders it, read straight out of the DAO. */
    private suspend fun pagedOrder(): List<Int?> =
        db.messages().all().reversed().map { it.serverId }

    @Test
    fun `the newest message is index zero`() = runTest {
        cache.merge((1..10).map(::message))
        assertEquals(0, cache.indexOf(10))
    }

    @Test
    fun `the oldest message is the last index`() = runTest {
        cache.merge((1..10).map(::message))
        assertEquals(9, cache.indexOf(1))
    }

    @Test
    fun `every index agrees with the order the paged read actually returns`() = runTest {
        // The one assertion that would catch the predicate and the ORDER BY drifting apart.
        cache.merge((1..40).map(::message))
        val order = pagedOrder()

        for ((expected, serverId) in order.withIndex()) {
            if (serverId == null) continue
            assertEquals("id $serverId", expected, cache.indexOf(serverId))
        }
    }

    @Test
    fun `unsent rows count, because they sort ahead of every synced one`() = runTest {
        cache.merge((1..5).map(::message))
        cache.stageOutgoing("c-1", "queued one")
        cache.stageOutgoing("c-2", "queued two")

        // Two unsent rows at 0 and 1, so the newest synced message is pushed to 2.
        assertEquals(2, cache.indexOf(5))
        assertEquals(6, cache.indexOf(1))
        assertEquals(pagedOrder(), listOf<Int?>(null, null, 5, 4, 3, 2, 1))
    }

    @Test
    fun `a message that is not cached has no index at all`() = runTest {
        cache.merge((1..5).map(::message))
        // Not 0. Counting nothing ahead of a row that is not there is a true count and a false
        // answer, and re-anchoring on it opens the thread at the newest message as though the
        // landing had worked.
        assertNull(cache.indexOf(99))
    }

    @Test
    fun `an empty cache has no index for anything`() = runTest {
        assertNull(cache.indexOf(1))
    }

    @Test
    fun `a gap in the ids does not shift the count`() = runTest {
        // Ids are the hub's and need not be contiguous — a deleted message leaves a hole.
        cache.merge(listOf(1, 2, 50, 51, 900).map(::message))
        assertEquals(0, cache.indexOf(900))
        assertEquals(2, cache.indexOf(50))
        assertEquals(4, cache.indexOf(1))
    }
}
