package com.jarvis.app.ui.chat

import android.content.Context
import android.os.Looper
import androidx.paging.Pager
import androidx.paging.PagingData
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.testing.TestPager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.ChatDatabase
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.cache.RoomMessageCache
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.coroutineContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The thread's pager, driven for real over Room: [threadPagingConfig] and the DAO's own source.
 * What is pinned is the two properties the absolute-position design leans on and nothing else can
 * show — a far jump loads the target's page and not every page between, and a reload after a
 * backfill write keeps the reader where they were. Position `p` holds the message with server id
 * `NEWEST - p`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ThreadPagingTest {

    private lateinit var db: ChatDatabase
    private lateinit var cache: MessageCache
    private val cacheRoot = File("build/tmp/thread-paging-test-cache").apply { mkdirs() }

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, ChatDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        cache = RoomMessageCache(db, cacheDir = { cacheRoot }, ioDispatcher = Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        db.close()
        cacheRoot.deleteRecursively()
    }

    private fun message(id: Int) =
        Message(id = id, role = Role.USER, createdAt = "2026-08-06T10:00:00+00:00", text = "m$id")

    /** Delegates to Room's source and records the key of every load, so a test can see which pages
     * were actually fetched. */
    private class RecordingSource(
        private val delegate: PagingSource<Int, CachedMessage>,
        private val loadKeys: MutableList<Int?>,
    ) : PagingSource<Int, CachedMessage>() {
        init {
            delegate.registerInvalidatedCallback { invalidate() }
        }

        override val jumpingSupported: Boolean get() = delegate.jumpingSupported

        override suspend fun load(params: LoadParams<Int>): LoadResult<Int, CachedMessage> {
            loadKeys += params.key
            // A real query takes time. Without it every page lands before the pager can notice the
            // reader is far beyond the loaded range, and a jump looks like a crawl.
            delay(20)
            return delegate.load(params)
        }

        override fun getRefreshKey(state: PagingState<Int, CachedMessage>): Int? =
            delegate.getRefreshKey(state)
    }

    private fun pager(loadKeys: MutableList<Int?> = mutableListOf()) = Pager(
        config = threadPagingConfig(),
        pagingSourceFactory = { RecordingSource(cache.pagingSource(), loadKeys) },
    ).flow

    /**
     * A reader of the pager standing in for the list: it collects the pager and exposes the
     * snapshot with its placeholders, and `read(position)` is the access the list makes when it
     * draws that position.
     */
    private class Reader(scope: CoroutineScope, flow: Flow<PagingData<CachedMessage>>) {
        val presenter = object : PagingDataPresenter<CachedMessage>(Dispatchers.Unconfined) {
            override suspend fun presentPagingDataEvent(event: PagingDataEvent<CachedMessage>) = Unit
        }

        init {
            scope.launch { flow.collectLatest { presenter.collectFrom(it) } }
        }

        val slots get() = presenter.snapshot()

        fun read(position: Int) = presenter[position]

        /** Real time, not virtual: the loads run on Room's and Paging's own threads. */
        suspend fun await(what: String, condition: () -> Boolean) = withTimeout(10_000) {
            while (!condition()) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(5)
            }
        }
    }

    @Test
    fun `a far jump loads the target's page without loading every page between`() = runBlocking {
        // Scoped, so that however the test ends nothing is left collecting after Main is reset.
        coroutineScope {
            cache.merge((1..2000).map(::message))
            val loadKeys = mutableListOf<Int?>()
            val reader = Reader(this, pager(loadKeys))
            reader.await("first page") { reader.slots.items.isNotEmpty() }
            // The count is known up front: every message already has a position.
            assertEquals(2000, reader.slots.size)

            reader.read(1500)
            reader.await("the target's page") { reader.slots[1500] != null }

            // Position 1500 is server id 500.
            assertEquals(500, reader.slots[1500]?.serverId)
            // Nothing between the start and the target was fetched: a crawl of 1500 rows would have
            // asked for every page on the way.
            val between = loadKeys.filterNotNull().filter { it in 400..1300 }
            assertTrue("loaded across the gap: $loadKeys", between.isEmpty())
            // And the slots in the gap are empty, not loaded.
            assertNull(reader.slots[900])
            assertEquals(2000, reader.slots.size)
            coroutineContext.cancelChildren()
        }
    }

    @Test
    fun `a refresh after a backfill write keeps the reader at the same absolute position`() = runBlocking {
        // Scoped, so that however the test ends nothing is left collecting after Main is reset.
        coroutineScope {
            cache.merge((1001..2000).map(::message))
            val reader = Reader(this, pager())
            reader.await("first page") { reader.slots.items.isNotEmpty() }
            reader.read(600) // server id 1400
            reader.await("the jump") { reader.slots[600] != null }
            assertEquals(1400, reader.slots[600]?.serverId)

            // The backfill: older history is written at the high-position end, so every message
            // keeps its position, and the write invalidates the source.
            cache.merge((901..1000).map(::message))
            reader.await("the reload") { reader.slots.size == 1100 }
            // No second read: the reload itself has to land on the reader's position.
            reader.await("the reloaded page") { reader.slots[600] != null }

            // The reader's position still holds the same message, and the newest end — where a reload
            // that lost the position would land — is not what got loaded.
            assertEquals(1400, reader.slots[600]?.serverId)
            assertNull(reader.slots[0])
            assertTrue(reader.slots.placeholdersBefore > 0)
            coroutineContext.cancelChildren()
        }
    }

    /**
     * The coordinates claim itself, at the source: Room's refresh key for a reader at absolute
     * position P is P less half an initial load, in the very numbers the list's indices are in —
     * so a reload opens around the reader and not at a window-relative offset.
     */
    @Test
    fun `Room's refresh key is in list coordinates`() = runBlocking {
        cache.merge((1..2000).map(::message))
        val config = threadPagingConfig()
        val source = cache.pagingSource()
        val pager = TestPager(config, source)

        // A jump: the page around position 1500, with 1500 placeholders before it.
        val page = pager.refresh(initialKey = 1500) as PagingSource.LoadResult.Page
        assertEquals(1500, page.itemsBefore)
        assertEquals(config.initialLoadSize, page.data.size)
        // Positions inside it carry their own server ids: position 1500 is id 500.
        assertEquals(500, page.data.first().serverId)

        val reading = 1500 + 20 // absolute, placeholders included
        val state = PagingState(
            pages = listOf(page),
            anchorPosition = reading,
            config = config,
            leadingPlaceholderCount = page.itemsBefore,
        )
        assertEquals(reading - config.initialLoadSize / 2, source.getRefreshKey(state))
    }
}
