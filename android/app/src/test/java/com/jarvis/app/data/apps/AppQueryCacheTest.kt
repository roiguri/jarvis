package com.jarvis.app.data.apps

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppQueryCacheTest {

    private lateinit var db: AppQueryCacheDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppQueryCacheDatabase::class.java,
        ).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `canonical key is order-insensitive for params`() {
        val k1 = appQueryCacheKey("fitness", "history", mapOf("a" to "1", "b" to "2"))
        val k2 = appQueryCacheKey("fitness", "history", mapOf("b" to "2", "a" to "1"))
        assertEquals(k1, k2)
    }

    @Test
    fun `canonical key prevents collisions across delimiters and namespaces`() {
        val separateParams = appQueryCacheKey("ns", "entry", mapOf("a" to "1", "b" to "2"))
        val embeddedAmpersand = appQueryCacheKey("ns", "entry", mapOf("a" to "1&b=2"))
        val embeddedEqualsInKey = appQueryCacheKey("ns", "entry", mapOf("a=1" to "2"))
        val embeddedEqualsInValue = appQueryCacheKey("ns", "entry", mapOf("a" to "1=2"))
        val colonInNs = appQueryCacheKey("a:b", "c", emptyMap())
        val colonInEntry = appQueryCacheKey("a", "b:c", emptyMap())

        assertNotEquals(separateParams, embeddedAmpersand)
        assertNotEquals(embeddedEqualsInKey, embeddedEqualsInValue)
        assertNotEquals(colonInNs, colonInEntry)
    }

    @Test
    fun `memory hit serves cached entry without reading from Room`() = runTest {
        var diskReads = 0
        val realDao = db.queries()
        val countingDao = object : AppQueryCacheDao by realDao {
            override suspend fun get(key: String): CachedAppQueryEntity? {
                diskReads++
                return realDao.get(key)
            }
        }
        val cache = RoomAppQueryCache(countingDao, maxEntries = 10, clock = { 100L })

        cache.put("k1", """{"ok":true}""", fetchedAtMs = 50L)

        assertEquals(CachedQueryEntry("""{"ok":true}""", 50L), cache.getMemory("k1"))
        assertEquals(CachedQueryEntry("""{"ok":true}""", 50L), cache.get("k1"))
        assertEquals(0, diskReads)
    }

    @Test
    fun `disk fallback warms memory and touches lastAccessedMs`() = runTest {
        val firstRun = RoomAppQueryCache(db.queries(), maxEntries = 10, clock = { 100L })
        firstRun.put("k1", """{"trip":"kyoto"}""", fetchedAtMs = 90L)

        // Fresh cache instance simulates process restart with empty in-memory LRU.
        var now = 500L
        val restarted = RoomAppQueryCache(db.queries(), maxEntries = 10, clock = { now })
        assertNull(restarted.getMemory("k1"))

        val loaded = restarted.get("k1")
        assertEquals(CachedQueryEntry("""{"trip":"kyoto"}""", 90L), loaded)
        assertEquals(CachedQueryEntry("""{"trip":"kyoto"}""", 90L), restarted.getMemory("k1"))
        assertEquals(500L, db.queries().get("k1")?.lastAccessedMs)
    }

    @Test
    fun `evict and clear remove entries from both memory and Room`() = runTest {
        val cache = RoomAppQueryCache(db.queries(), maxEntries = 10, clock = { 100L })
        cache.put("k1", "v1", 10L)
        cache.put("k2", "v2", 20L)

        cache.evict("k1")
        assertNull(cache.getMemory("k1"))
        assertNull(cache.get("k1"))
        assertNull(db.queries().get("k1"))
        assertEquals(CachedQueryEntry("v2", 20L), cache.get("k2"))

        cache.clear()
        assertNull(cache.getMemory("k2"))
        assertNull(cache.get("k2"))
        assertNull(db.queries().get("k2"))
    }

    @Test
    fun `pruneTo maxEntries evicts oldest accessed rows in Room`() = runTest {
        var now = 100L
        val firstRun = RoomAppQueryCache(db.queries(), maxEntries = 2, clock = { now })
        firstRun.put("k1", "v1", 10L)
        now = 200L
        firstRun.put("k2", "v2", 20L)

        // Simulate restart so reading k1 goes to disk and bumps k1's lastAccessedMs ahead of k2.
        val restarted = RoomAppQueryCache(db.queries(), maxEntries = 2, clock = { now })
        now = 300L
        assertEquals(CachedQueryEntry("v1", 10L), restarted.get("k1"))

        now = 400L
        restarted.put("k3", "v3", 30L)

        assertEquals("v1", db.queries().get("k1")?.bodyJson)
        assertNull(db.queries().get("k2"))
        assertEquals("v3", db.queries().get("k3")?.bodyJson)
    }

    @Test
    fun `disk failures degrade to cache miss while cancellation propagates`() = runTest {
        val failingDao = object : AppQueryCacheDao by db.queries() {
            override suspend fun get(key: String): CachedAppQueryEntity? {
                throw IllegalStateException("corrupt db")
            }
        }
        val cache = RoomAppQueryCache(failingDao)
        assertNull(cache.get("k1"))

        val cancellingDao = object : AppQueryCacheDao by db.queries() {
            override suspend fun get(key: String): CachedAppQueryEntity? {
                throw CancellationException("cancelled")
            }
        }
        val cancellingCache = RoomAppQueryCache(cancellingDao)
        val result = runCatching { cancellingCache.get("k1") }
        assertTrue(result.exceptionOrNull() is CancellationException)
    }

    @Test
    fun `concurrent clear during suspended get prevents memory resurrection and touch`() = runTest {
        val realDao = db.queries()
        realDao.put(CachedAppQueryEntity("k1", "v1", fetchedAtMs = 10L, lastAccessedMs = 10L))

        val getEntered = CompletableDeferred<Unit>()
        val releaseGet = CompletableDeferred<Unit>()
        var touchCalls = 0
        val gatedDao = object : AppQueryCacheDao by realDao {
            override suspend fun get(key: String): CachedAppQueryEntity? {
                val row = realDao.get(key)
                getEntered.complete(Unit)
                releaseGet.await()
                return row
            }

            override suspend fun touch(key: String, accessedAtMs: Long) {
                touchCalls++
                realDao.touch(key, accessedAtMs)
            }
        }
        val cache = RoomAppQueryCache(gatedDao, maxEntries = 10, clock = { 200L })

        val getter = async(start = CoroutineStart.UNDISPATCHED) { cache.get("k1") }
        getEntered.await()

        cache.clear()
        releaseGet.complete(Unit)

        assertNull(getter.await())
        assertNull(cache.getMemory("k1"))
        assertNull(realDao.get("k1"))
        assertEquals(0, touchCalls)
    }

    @Test
    fun `concurrent clear during suspended put does not leave row in memory or Room`() = runTest {
        val realDao = db.queries()
        val putEntered = CompletableDeferred<Unit>()
        val releasePut = CompletableDeferred<Unit>()
        val gatedDao = object : AppQueryCacheDao by realDao {
            override suspend fun put(entity: CachedAppQueryEntity) {
                putEntered.complete(Unit)
                releasePut.await()
                realDao.put(entity)
            }
        }
        val cache = RoomAppQueryCache(gatedDao, maxEntries = 10, clock = { 100L })

        val putter = async(start = CoroutineStart.UNDISPATCHED) { cache.put("k1", "v1", 50L) }
        putEntered.await()

        val clearer = async(start = CoroutineStart.UNDISPATCHED) { cache.clear() }
        releasePut.complete(Unit)

        putter.await()
        clearer.await()

        assertNull(cache.getMemory("k1"))
        assertNull(realDao.get("k1"))
    }

    @Test
    fun `clear before queued put enters write lock skips dao put`() = runTest {
        val realDao = db.queries()
        val evictEntered = CompletableDeferred<Unit>()
        val releaseEvict = CompletableDeferred<Unit>()
        var putCalls = 0
        val gatedDao = object : AppQueryCacheDao by realDao {
            override suspend fun evict(key: String) {
                evictEntered.complete(Unit)
                releaseEvict.await()
                realDao.evict(key)
            }

            override suspend fun put(entity: CachedAppQueryEntity) {
                putCalls++
                realDao.put(entity)
            }
        }
        val cache = RoomAppQueryCache(gatedDao, maxEntries = 10, clock = { 100L })

        val evictor = async(start = CoroutineStart.UNDISPATCHED) { cache.evict("other") }
        evictEntered.await()

        val putter = async(start = CoroutineStart.UNDISPATCHED) { cache.put("k1", "v1", 50L) }
        val clearer = async(start = CoroutineStart.UNDISPATCHED) { cache.clear() }
        releaseEvict.complete(Unit)

        evictor.await()
        putter.await()
        clearer.await()

        assertEquals(0, putCalls)
        assertNull(cache.getMemory("k1"))
        assertNull(realDao.get("k1"))
    }
}
