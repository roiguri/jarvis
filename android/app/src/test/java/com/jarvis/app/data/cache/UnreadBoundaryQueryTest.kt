package com.jarvis.app.data.cache

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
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
 * [MessageCache.firstUnreadId] and [MessageCache.hasReadAnchor] — the two cache-wide facts the
 * unread band is drawn from, and, paired with [MessageCache.indexOf], its absolute position.
 * Cache-wide means the answer does not depend on how much of the thread is loaded.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UnreadBoundaryQueryTest {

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

    private fun message(id: Int, role: Role = Role.ASSISTANT) =
        Message(id = id, role = role, createdAt = "2026-08-06T10:00:00+00:00", text = "m$id")

    @Test
    fun `the first unread is the oldest received message past the cursor`() = runTest {
        cache.merge((1..10).map { message(it) })
        assertEquals(5, cache.firstUnreadId(4))
    }

    @Test
    fun `nothing past the cursor is no first unread`() = runTest {
        cache.merge((1..10).map { message(it) })
        assertNull(cache.firstUnreadId(10))
    }

    @Test
    fun `the reader's own messages are skipped`() = runTest {
        cache.merge(listOf(message(1), message(2, Role.USER), message(3, Role.USER), message(4)))
        assertEquals(4, cache.firstUnreadId(1))
    }

    @Test
    fun `an unsent row is never unread`() = runTest {
        cache.merge(listOf(message(1)))
        cache.stageOutgoing("c_1", "not yet sent")
        assertEquals(1, cache.firstUnreadId(0))
        assertNull(cache.firstUnreadId(1))
    }

    @Test
    fun `the position is the rows ahead of it, however long the run`() = runTest {
        cache.merge((1..400).map { message(it) })
        val first = cache.firstUnreadId(50)
        assertEquals(51, first)
        assertEquals(349, cache.indexOf(first!!))
    }

    @Test
    fun `an unsent row ahead of the first unread counts toward its position`() = runTest {
        cache.merge((1..5).map { message(it) })
        cache.stageOutgoing("c_1", "queued")
        // Unsent rows sort first in the paged read: 1 unsent + ids 5..4 ahead of id 3.
        assertEquals(1 + 2, cache.indexOf(cache.firstUnreadId(2)!!))
    }

    @Test
    fun `a read anchor is any cached synced message at or below the cursor`() = runTest {
        cache.merge((5..10).map { message(it) })
        assertTrue(cache.hasReadAnchor(5))
        assertTrue(cache.hasReadAnchor(9))
    }

    @Test
    fun `no cached message at or below the cursor is no read anchor`() = runTest {
        cache.merge((5..10).map { message(it) })
        assertFalse(cache.hasReadAnchor(4))
        assertFalse(cache.hasReadAnchor(0))
    }

    @Test
    fun `an empty cache has no read anchor and no unread`() = runTest {
        assertFalse(cache.hasReadAnchor(7))
        assertNull(cache.firstUnreadId(0))
    }
}
