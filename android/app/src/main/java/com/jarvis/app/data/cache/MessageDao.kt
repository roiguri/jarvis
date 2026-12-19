package com.jarvis.app.data.cache

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * The cache's queries.
 *
 * ## Two orders, opposite directions, one rule: unsent rows are the newest thing in the thread
 *
 * Synced rows carry the hub's monotonic [CachedMessage.serverId] and sort by it; an unsent row
 * has no server id yet and is always the newest thing in the thread. [all] reads the thread
 * *oldest-first* for assertions (unsent last); [pagingSource] reads it *newest-first* for the
 * reverse-layout UI (unsent first, at index 0) — and each keys its `localId` tiebreak the same
 * direction as its `serverId`, so the unsent rows never stack backwards. The reason the paged
 * read is reversed, and why it matters to Paging's cold-start anchor, is on [pagingSource].
 *
 * The DAO is deliberately dumb: it holds no policy. Deduping and reconciling live in
 * [MessageCache], behind one lock, because those are the things that break when two
 * callers race.
 */
@Dao
interface MessageDao {

    /**
     * The whole thread in **logical order — oldest first** (`serverId ASC`, unsent rows last).
     * A plain read the cache's tests assert against; nothing in the app calls it. The UI scrolls
     * the paged read below, which is ordered the *opposite* way for the reasons stated there.
     */
    @Query("SELECT * FROM messages ORDER BY serverId IS NULL, serverId ASC, localId ASC")
    suspend fun all(): List<CachedMessage>

    /**
     * The thread as a Paging source, **newest first** (`serverId DESC`, unsent rows first) — the
     * reverse of [all]. That direction is load-bearing: Paging anchors a cold load at index 0,
     * and a reverse-layout chat opens at the *newest* message, so index 0 must be the newest row
     * or Paging backfills older pages relentlessly from the wrong end (see chat.md). Older history
     * then sits at higher indices — Paging's ordinary APPEND "load-more" edge.
     *
     * The tiebreak flips with it: `serverId IS NULL DESC` floats unsent (queued/failed) rows to
     * index 0 (the newest/bottom position), and `localId DESC` keeps the *latest*-queued of them
     * there — leave `localId` ascending and multiple unsent rows stack backwards.
     *
     * Room invalidates the source on every write, so the list re-queries itself as the cache
     * changes — an SSE reply, a reconciled send — without the UI re-subscribing.
     */
    @Query("SELECT * FROM messages ORDER BY serverId IS NULL DESC, serverId DESC, localId DESC")
    fun pagingSource(): PagingSource<Int, CachedMessage>

    /** Most recent synced rows, newest first — observed by Live Mode's unified element dock. */
    @Query("SELECT * FROM messages WHERE serverId IS NOT NULL ORDER BY serverId DESC LIMIT :limit")
    fun recentSyncedFlow(limit: Int = 20): Flow<List<CachedMessage>>

    /**
     * How many rows sort ahead of [serverId] — its absolute index in [pagingSource]'s order,
     * which is what a pager has to be re-anchored on to open on a message far back.
     *
     * **This predicate and [pagingSource]'s `ORDER BY` are one fact written twice**, the same
     * hazard this file's own header records for the two thread orders. `serverId IS NULL DESC`
     * puts every unsent row first, so they all count; `serverId DESC` puts the higher ids next,
     * so those count too. Disagree with that by one row and the thread opens on the message
     * beside the one asked for, quietly.
     */
    @Query("SELECT COUNT(*) FROM messages WHERE serverId IS NULL OR serverId > :serverId")
    suspend fun rowsAhead(serverId: Int): Int

    /** The cached row for a hub id, if it is held at all. */
    @Query("SELECT * FROM messages WHERE serverId = :serverId LIMIT 1")
    suspend fun messageByServerId(serverId: Int): CachedMessage?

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

    /**
     * Synced rows the hub may still change — [MessageCache.openMessageIds]'s own candidates: a
     * user row still at `SENT` (its ✓✓ not yet seen), or any row whose [CachedMessage.blocks]
     * column isn't the empty-list encoding. Whether a block inside is actually still live
     * (`state == null`) isn't a question SQL can answer: `blocks` rides as an opaque JSON blob
     * ([BlockListConverter]), so the block half stays a structural filter and the decode-then-check
     * happens once, in Kotlin, at the one caller that needs it. Ordered by [CachedMessage.serverId]
     * like every other multi-row read in this DAO ([all], [pagingSource]) — nothing here relies on
     * the order, but a caller iterating the result should not have to discover from a query-planner
     * change that it was never guaranteed.
     */
    @Query(
        "SELECT * FROM messages WHERE serverId IS NOT NULL " +
            "AND ((role = 'user' AND sendState = 'SENT') OR blocks != '[]') ORDER BY serverId ASC",
    )
    suspend fun openCandidates(): List<CachedMessage>

    // ------------------------------------------------------------------ lookups

    @Query("SELECT * FROM messages WHERE serverId = :serverId LIMIT 1")
    suspend fun findByServerId(serverId: Int): CachedMessage?

    @Query("SELECT * FROM messages WHERE clientMsgId = :clientMsgId LIMIT 1")
    suspend fun findByClientMsgId(clientMsgId: String): CachedMessage?

    /** [MessageCache.discard]'s own read: it needs the row's [CachedMessage.pendingAttachments]
     * before deleting it, to release whatever an already-uploaded part still owns. */
    @Query("SELECT * FROM messages WHERE localId = :localId LIMIT 1")
    suspend fun findByLocalId(localId: Long): CachedMessage?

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
     * Used when the hub's history epoch no longer matches the one this device last synced
     * against (the hub was rebuilt, ids reused from 1) and we must reload from scratch. A
     * missing `serverId` is exactly the "the hub never accepted this" signal —
     * so the rows with none, QUEUED (still trying) and FAILED (rejected) alike, are the
     * user's own unsent words and must survive. Keying on `sendState != 'FAILED'` would
     * spare the rejected row but silently drop the still-queued one, which is no less lost.
     */
    @Query("DELETE FROM messages WHERE serverId IS NOT NULL")
    suspend fun deleteSyncedHistory()

    /** Everything. Used on sign-out, where "the user's own words" belong to nobody here any more. */
    @Query("DELETE FROM messages")
    suspend fun deleteAll()

    /**
     * Removes exactly one row, but only if it is still FAILED — `'FAILED'` is written into the
     * query itself rather than taken as a parameter, so the guarantee is structural: no future
     * caller can reuse a method named `deleteFailed` against a different state by passing one
     * in, the way a parameter would silently allow. A [localId] that has since adopted a server
     * id, is still QUEUED, or was never FAILED at all, deletes nothing.
     */
    @Query("DELETE FROM messages WHERE localId = :localId AND sendState = 'FAILED'")
    suspend fun deleteFailed(localId: Long)

    // ------------------------------------------------------------------ read cursor
    //
    // `last_read_id` lives in one row, id 0. Every read COALESCEs a missing row to 0, so a fresh
    // or just-wiped cache needs no seed row — it reads "nothing read, everything unread" for free.
    // The write self-seeds (upsert), so there is nothing to create up front either; a test that
    // builds the DB directly, with no callback, works unchanged.

    /**
     * Advance the read cursor, monotonically. The upsert inserts the row on the first read and,
     * on every read after, keeps the LARGER of the stored and incoming id — so a stale mark tapped
     * an hour late cannot rewind read state (§6c). One atomic statement: no lock, no
     * read-modify-write race.
     */
    @Query(
        "INSERT INTO read_state (id, lastReadId) VALUES (0, :id) " +
            "ON CONFLICT(id) DO UPDATE SET lastReadId = MAX(lastReadId, :id)",
    )
    suspend fun markRead(id: Int)

    /** The current cursor; 0 (nothing read) when the row has never been written. */
    @Query("SELECT COALESCE((SELECT lastReadId FROM read_state WHERE id = 0), 0)")
    suspend fun lastReadId(): Int

    /**
     * How many messages received from the agent are newer than the cursor. `role != 'user'`
     * excludes the user's own words — including once the hub acks a send and stamps it with a
     * serverId, which would otherwise put a just-sent message on the wrong side of "unread".
     */
    @Query(
        "SELECT COUNT(*) FROM messages WHERE serverId IS NOT NULL AND role != 'user' AND " +
            "serverId > COALESCE((SELECT lastReadId FROM read_state WHERE id = 0), 0)",
    )
    suspend fun unreadCount(): Int

    /**
     * The same count, observed. Room re-runs it when `messages` OR `read_state` changes — a
     * message arriving, or the cursor advancing — which is what makes the jump-FAB's badge live.
     */
    @Query(
        "SELECT COUNT(*) FROM messages WHERE serverId IS NOT NULL AND role != 'user' AND " +
            "serverId > COALESCE((SELECT lastReadId FROM read_state WHERE id = 0), 0)",
    )
    fun unreadCountFlow(): Flow<Int>

    /**
     * The id of the oldest received message past [cursor] — the one that carries the unread band —
     * or null when nothing is unread. Cache-wide, not a loaded window: a run of unread longer
     * than a page still names its first message. The predicate is [unreadCount]'s own (unsent
     * rows have no id, the reader's own rows are not unread), so band and badge cannot disagree.
     */
    @Query(
        "SELECT MIN(serverId) FROM messages WHERE serverId IS NOT NULL AND role != 'user' AND " +
            "serverId > :cursor",
    )
    suspend fun firstUnreadId(cursor: Int): Int?

    /**
     * Whether any synced message at or below [cursor] is cached at all — the proof that a band
     * at the first unread is a real boundary rather than a guess over a cache that holds nothing
     * the reader has seen (a fresh or just-wiped one).
     */
    @Query("SELECT EXISTS(SELECT 1 FROM messages WHERE serverId IS NOT NULL AND serverId <= :cursor)")
    suspend fun hasReadAnchor(cursor: Int): Boolean

    /** Reset the cursor to nothing-read. A wipe costs `last_read_id` (§7c); both wipes call it. */
    @Query("DELETE FROM read_state")
    suspend fun clearReadState()

    /** Every pin, newest message first (thread order), live or lapsed — expiry is judged against a clock by the reader. */
    @Query("SELECT * FROM pins ORDER BY serverId DESC")
    fun pinsFlow(): Flow<List<Pin>>

    /** The cached rows for [serverIds], live: a pinned message edited or wiped re-emits. */
    @Query("SELECT * FROM messages WHERE serverId IN (:serverIds)")
    fun messagesByServerIdsFlow(serverIds: List<Int>): Flow<List<CachedMessage>>

    /**
     * The rows for [localIds], live and in thread order (newest first, unsent rows above the
     * synced). A selection resolves here, not against the pager's window, so it names the same rows
     * after a jump has evicted them from memory; an id with no row is simply absent.
     */
    @Query(
        "SELECT * FROM messages WHERE localId IN (:localIds) " +
            "ORDER BY serverId IS NULL DESC, serverId DESC, localId DESC",
    )
    fun messagesByLocalIdsFlow(localIds: List<Long>): Flow<List<CachedMessage>>

    /** Re-pinning a message replaces its row, so the latest duration choice wins. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPin(pin: Pin)

    @Query("DELETE FROM pins WHERE serverId = :serverId")
    suspend fun deletePin(serverId: Int)

    /** Pins are wiped with the history they point into; both wipes call it beside [clearReadState]. */
    @Query("DELETE FROM pins")
    suspend fun clearPins()

    /**
     * Unread rows for the conversation notification card, newest first — the exact same
     * "unread" [unreadCount] counts (`role != 'user'`, above the read cursor), so the card and
     * the jump-FAB badge can never disagree about how many messages are waiting. Capped wider
     * than [com.jarvis.app.messaging.Notifier] ever displays (`push.md` §14), so an ordinary run
     * of content-less rows does not starve the display. **The window is a margin, not a
     * guarantee** — enough content-less rows among the newest 32 still leaves fewer lines than
     * there are content-bearing unread, and widening the window is the fix if that ever stops
     * being hypothetical.
     */
    @Query(
        "SELECT * FROM messages WHERE serverId IS NOT NULL AND role != 'user' AND " +
            "serverId > COALESCE((SELECT lastReadId FROM read_state WHERE id = 0), 0) " +
            "ORDER BY serverId DESC LIMIT 32",
    )
    suspend fun unreadForNotification(): List<CachedMessage>
}
