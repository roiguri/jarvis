package com.jarvis.app.data.cache

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

/**
 * The cache's queries.
 *
 * ## The thread orders by (serverId, localId), and the null-serverId rows sort last
 *
 * Synced rows carry the hub's monotonic [CachedMessage.serverId] and sort by it —
 * that is the hub's own order, and it is now safe to render from directly. An unsent
 * row has no server id yet, and is always the newest thing in the thread, so it must
 * sort *after* every synced row and among its peers by [CachedMessage.localId]
 * (insertion order). `ORDER BY serverId IS NULL, serverId, localId` does exactly that:
 * the boolean sends null-serverId rows to the bottom, then each group orders within
 * itself.
 *
 * The DAO is deliberately dumb: it holds no policy. Deduping and reconciling live in
 * [MessageCache], behind one lock, because those are the things that break when two
 * callers race.
 */
@Dao
interface MessageDao {

    /**
     * The whole thread in render order. The plain ordered read the cache's tests assert
     * against; the UI scrolls the paged read below instead.
     */
    @Query("SELECT * FROM messages ORDER BY serverId IS NULL, serverId ASC, localId ASC")
    suspend fun all(): List<CachedMessage>

    /**
     * The thread as a Paging source, same order as [all]. Room generates the paged
     * `PagingSource` and invalidates it on every write, so the list re-queries itself as
     * the cache changes — an SSE reply, a reconciled send — without the UI re-subscribing.
     */
    @Query("SELECT * FROM messages ORDER BY serverId IS NULL, serverId ASC, localId ASC")
    fun pagingSource(): PagingSource<Int, CachedMessage>

    // ------------------------------------------------------------------ cursors
    //
    // Both cursors come from rows that have a serverId, and that is not a detail: a
    // locally-queued message's id is one WE invented, and the hub would answer a cursor
    // it has never heard of with a 400. The `WHERE serverId IS NOT NULL` is what keeps
    // the sync machinery from tripping over the app's own optimistic rows.

    /** The newest message the hub knows about. The `since_id=` anchor for catching up. */
    @Query("SELECT * FROM messages WHERE serverId IS NOT NULL ORDER BY serverId DESC LIMIT 1")
    suspend fun newestSynced(): CachedMessage?

    /** The oldest message the hub knows about. The `before_id=` cursor for scrolling back. */
    @Query("SELECT * FROM messages WHERE serverId IS NOT NULL ORDER BY serverId ASC LIMIT 1")
    suspend fun oldestSynced(): CachedMessage?

    // ------------------------------------------------------------------ lookups

    @Query("SELECT * FROM messages WHERE serverId = :serverId LIMIT 1")
    suspend fun findByServerId(serverId: Int): CachedMessage?

    @Query("SELECT * FROM messages WHERE clientMsgId = :clientMsgId LIMIT 1")
    suspend fun findByClientMsgId(clientMsgId: String): CachedMessage?

    @Query("SELECT COUNT(*) FROM messages")
    suspend fun count(): Int

    // ------------------------------------------------------------------ writes

    /** Returns the minted [CachedMessage.localId] — how a just-queued row learns its own key. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(message: CachedMessage): Long

    @Update
    suspend fun update(message: CachedMessage)

    /**
     * Wipe the history but KEEP what the hub has never seen.
     *
     * Used when a cursor turns out to be meaningless (the hub's history was rebuilt, so
     * our anchor names a message that no longer exists anywhere) and we must reload from
     * scratch. A missing `serverId` is exactly the "the hub never accepted this" signal —
     * so the rows with none, QUEUED (still trying) and FAILED (rejected) alike, are the
     * user's own unsent words and must survive. Keying on `sendState != 'FAILED'` would
     * spare the rejected row but silently drop the still-queued one, which is no less lost.
     */
    @Query("DELETE FROM messages WHERE serverId IS NOT NULL")
    suspend fun deleteSyncedHistory()

    /** Everything. Used on sign-out, where "the user's own words" belong to nobody here any more. */
    @Query("DELETE FROM messages")
    suspend fun deleteAll()
}
