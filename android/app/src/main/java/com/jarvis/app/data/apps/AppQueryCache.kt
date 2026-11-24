package com.jarvis.app.data.apps

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * One cached app query payload, persisted as raw JSON so the cache stays app-agnostic.
 *
 * Keyed by [appQueryCacheKey], storing the raw response body alongside when it was fetched
 * and when it was last touched for bounded LRU pruning.
 */
@Entity(tableName = "app_query_cache")
data class CachedAppQueryEntity(
    @PrimaryKey val cacheKey: String,
    val bodyJson: String,
    val fetchedAtMs: Long,
    val lastAccessedMs: Long,
)

@Dao
interface AppQueryCacheDao {
    @Query("SELECT * FROM app_query_cache WHERE cacheKey = :key")
    suspend fun get(key: String): CachedAppQueryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: CachedAppQueryEntity)

    @Query("UPDATE app_query_cache SET lastAccessedMs = :accessedAtMs WHERE cacheKey = :key")
    suspend fun touch(key: String, accessedAtMs: Long)

    @Query("DELETE FROM app_query_cache WHERE cacheKey = :key")
    suspend fun evict(key: String)

    @Query(
        "DELETE FROM app_query_cache WHERE cacheKey NOT IN " +
            "(SELECT cacheKey FROM app_query_cache ORDER BY lastAccessedMs DESC LIMIT :limit)",
    )
    suspend fun pruneTo(limit: Int)

    @Query("DELETE FROM app_query_cache")
    suspend fun clear()
}

/**
 * Dedicated SQLite database for app query responses, isolated from [com.jarvis.app.data.cache.ChatDatabase]
 * so schema changes never force a chat cache wipe, and vice versa.
 */
@Database(entities = [CachedAppQueryEntity::class], version = 1, exportSchema = false)
abstract class AppQueryCacheDatabase : RoomDatabase() {
    abstract fun queries(): AppQueryCacheDao

    companion object {
        fun open(context: Context): AppQueryCacheDatabase =
            Room.databaseBuilder(context, AppQueryCacheDatabase::class.java, "app-query-cache.db")
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}

/** A raw cached response paired with the epoch timestamp when it was fetched. */
data class CachedQueryEntry(
    val bodyJson: String,
    val fetchedAtMs: Long,
)

/**
 * App-agnostic stale-while-revalidate cache for relayed app `GET` responses.
 *
 * [getMemory] is strictly synchronous and in-memory so ViewModels can seed cached data on
 * frame 0 without blocking the main thread on disk I/O.
 */
interface AppQueryCache {
    fun getMemory(key: String): CachedQueryEntry?
    fun evictMemory(key: String) {}
    suspend fun get(key: String): CachedQueryEntry?
    suspend fun put(key: String, bodyJson: String, fetchedAtMs: Long)
    suspend fun evict(key: String)
    suspend fun clear()
}

/**
 * Two-tier query cache: a bounded synchronized in-memory LRU in front of Room.
 *
 * Disk read/write failures (other than [CancellationException]) degrade to a cache miss rather
 * than failing an online query or crashing the screen.
 */
class RoomAppQueryCache(
    private val dao: AppQueryCacheDao,
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clock: () -> Long = System::currentTimeMillis,
) : AppQueryCache {

    private class ReadState(
        val key: String,
        var invalidated: Boolean = false,
    )

    private val boundedEntries = maxEntries.coerceAtLeast(0)
    private val memoryLock = Any()
    private val writeMutex = Mutex()
    private var clearEpoch = 0L
    private val pendingReads = mutableSetOf<ReadState>()
    private val memory = object : LinkedHashMap<String, CachedQueryEntry>(
        boundedEntries.coerceAtLeast(1),
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedQueryEntry>?): Boolean =
            size > boundedEntries
    }

    override fun getMemory(key: String): CachedQueryEntry? = synchronized(memoryLock) { memory[key] }

    override fun evictMemory(key: String) {
        synchronized(memoryLock) {
            memory.remove(key)
            invalidateReadsLocked(key)
        }
    }

    override suspend fun get(key: String): CachedQueryEntry? {
        synchronized(memoryLock) { memory[key] }?.let { return it }
        val read = ReadState(key)
        synchronized(memoryLock) { pendingReads.add(read) }
        val entity = try {
            runCatchingIgnoreFailure { dao.get(key) }
        } catch (t: Throwable) {
            synchronized(memoryLock) { pendingReads.remove(read) }
            throw t
        }
        if (entity == null) {
            synchronized(memoryLock) { pendingReads.remove(read) }
            return null
        }
        val entry = CachedQueryEntry(bodyJson = entity.bodyJson, fetchedAtMs = entity.fetchedAtMs)
        var populated = false
        val result = synchronized(memoryLock) {
            pendingReads.remove(read)
            if (read.invalidated) {
                memory[key]
            } else {
                memory[key] = entry
                populated = true
                entry
            }
        }
        if (populated) {
            runCatchingIgnoreFailure { dao.touch(key, clock()) }
        }
        return result
    }

    override suspend fun put(key: String, bodyJson: String, fetchedAtMs: Long) {
        val startClearEpoch = synchronized(memoryLock) { clearEpoch }
        writeMutex.withLock {
            if (synchronized(memoryLock) { clearEpoch != startClearEpoch }) return@withLock
            val entry = CachedQueryEntry(bodyJson, fetchedAtMs)
            runCatchingIgnoreFailure {
                dao.put(
                    CachedAppQueryEntity(
                        cacheKey = key,
                        bodyJson = bodyJson,
                        fetchedAtMs = fetchedAtMs,
                        lastAccessedMs = clock(),
                    ),
                )
                dao.pruneTo(boundedEntries)
            }
            synchronized(memoryLock) {
                if (clearEpoch != startClearEpoch) return@synchronized
                memory[key] = entry
                invalidateReadsLocked(key)
            }
        }
    }

    override suspend fun evict(key: String) {
        synchronized(memoryLock) {
            memory.remove(key)
            invalidateReadsLocked(key)
        }
        writeMutex.withLock {
            runCatchingIgnoreFailure { dao.evict(key) }
            synchronized(memoryLock) {
                memory.remove(key)
                invalidateReadsLocked(key)
            }
        }
    }

    override suspend fun clear() {
        synchronized(memoryLock) {
            clearEpoch++
            memory.clear()
            invalidateAllReadsLocked()
        }
        writeMutex.withLock {
            runCatchingIgnoreFailure { dao.clear() }
            synchronized(memoryLock) {
                memory.clear()
                invalidateAllReadsLocked()
            }
        }
    }

    private fun invalidateReadsLocked(key: String) {
        pendingReads.forEach { if (it.key == key) it.invalidated = true }
    }

    private fun invalidateAllReadsLocked() {
        pendingReads.forEach { it.invalidated = true }
    }

    private inline fun <T> runCatchingIgnoreFailure(block: () -> T): T? =
        runCatching(block)
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()

    companion object {
        const val DEFAULT_MAX_ENTRIES = 200
    }
}

/** Bounded in-memory [AppQueryCache] suitable for unit tests without SQLite. */
class InMemoryAppQueryCache(
    maxEntries: Int = RoomAppQueryCache.DEFAULT_MAX_ENTRIES,
) : AppQueryCache {
    private val boundedEntries = maxEntries.coerceAtLeast(0)
    private val lock = Any()
    private val entries = object : LinkedHashMap<String, CachedQueryEntry>(
        boundedEntries.coerceAtLeast(1),
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedQueryEntry>?): Boolean =
            size > boundedEntries
    }

    override fun getMemory(key: String): CachedQueryEntry? = synchronized(lock) { entries[key] }

    override fun evictMemory(key: String) {
        synchronized(lock) { entries.remove(key) }
    }

    override suspend fun get(key: String): CachedQueryEntry? = synchronized(lock) { entries[key] }

    override suspend fun put(key: String, bodyJson: String, fetchedAtMs: Long) {
        synchronized(lock) { entries[key] = CachedQueryEntry(bodyJson, fetchedAtMs) }
    }

    override suspend fun evict(key: String) {
        synchronized(lock) { entries.remove(key) }
    }

    override suspend fun clear() {
        synchronized(lock) { entries.clear() }
    }
}

/**
 * Canonical, collision-free cache key for an app query.
 *
 * Encodes `[ns, entryId, [k, v], ...]` as a JSON array with sorted parameter entries so
 * parameter ordering never matters and values containing `=`, `&`, or `:` cannot collide.
 */
fun appQueryCacheKey(
    ns: String,
    entryId: String,
    params: Map<String, String>,
): String = JsonArray(
    buildList {
        add(JsonPrimitive(ns))
        add(JsonPrimitive(entryId))
        for ((key, value) in params.entries.sortedWith(compareBy({ it.key }, { it.value }))) {
            add(JsonArray(listOf(JsonPrimitive(key), JsonPrimitive(value))))
        }
    },
).toString()
