package com.jarvis.app.data.cache

import androidx.paging.PagingSource
import androidx.room.withTransaction
import com.jarvis.app.data.model.Block
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.Role
import com.jarvis.app.ui.chat.attachments.attachmentCacheFolder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant

/**
 * What the rest of the app may do to the cached thread.
 *
 * An interface for the same reason `AuthApi` and `ConnectionStore` are: every consumer
 * takes it by constructor, so a test builds one with a fake and never needs a database.
 * The Room implementation is [RoomMessageCache].
 */
interface MessageCache {
    suspend fun isEmpty(): Boolean

    /** The thread as a Paging source, for the scrolling list. Room invalidates it on every write. */
    fun pagingSource(): PagingSource<Int, CachedMessage>

    /** Most recent synced messages (newest first) — observed by Live Mode's element dock. */
    fun recentSyncedFlow(limit: Int = 20): Flow<List<CachedMessage>> = kotlinx.coroutines.flow.emptyFlow()

    /** The `since_id=` anchor: the newest message the hub knows we have. */
    suspend fun syncAnchor(): Int?

    /** The `before_id=` cursor: the oldest message we hold that the hub knows about. */
    suspend fun backCursor(): Int?

    /**
     * The absolute list position of [serverId] in the paged read's order — the number of rows
     * ahead of it — or null if it is not cached. What the thread scrolls to to land on a message
     * far back — see `chat.md`.
     */
    suspend fun indexOf(serverId: Int): Int?

    /**
     * Server ids of cached messages the hub can still change — still **open**: a user message at
     * [SendState.SENT] (the agent's ✓✓ not yet seen here), or one whose interactive block (at most
     * one per message, architecture §5) is still `state: null`. Both changes arrive as a
     * `message_updated` that bumps `updated_at`, never `id` — so `since_id` catch-up can never
     * surface either once the row that carries it has already synced down. Every other row is
     * final: nothing the hub does can change it again (architecture §5's invariant). Normally
     * empty, or the message just sent.
     */
    suspend fun openMessageIds(): List<Int>

    suspend fun stageOutgoing(
        clientMsgId: String,
        text: String,
        pendingAttachments: List<PendingAttachment> = emptyList(),
        replyTo: ReplyQuote? = null,
    ): CachedMessage
    suspend fun markFailed(clientMsgId: String)

    /**
     * The row staged for [clientMsgId] — what the outbox reads to resume a send: its pending
     * attachments, and which of them already carry a hub id. Null only if this id was never
     * staged at all; once [adopt] has reconciled the row, [CachedMessage.pendingAttachments] on
     * the row this still returns is already empty, so a caller finds nothing left to resume
     * either way.
     */
    suspend fun outgoingRow(clientMsgId: String): CachedMessage?

    /**
     * Record that one pending attachment's upload finished — the resume point a retried send
     * checks before re-uploading anything already on the hub. A no-op if the row or the named
     * part is gone (the send already finished and reconciled the row out from under a
     * straggling caller).
     */
    suspend fun recordAttachmentUploaded(clientMsgId: String, localId: String, uploadedId: String)

    /**
     * One part's live upload progress, for the queued bubble's ring. Same no-op guard as
     * [recordAttachmentUploaded] — a straggling progress callback from an attempt the send has
     * already moved past has nothing left to update.
     */
    suspend fun updateAttachmentProgress(clientMsgId: String, localId: String, progress: Float)

    /** A rejected send, put back in flight by a manual retry. FAILED → QUEUED. */
    suspend fun markQueued(clientMsgId: String)

    /**
     * Removes a rejected send outright — the only [SendState] this may act on. A FAILED row is
     * the one thing this cache holds that the hub does not (see [SendState.FAILED]), so deleting
     * it locally is the whole story: there is no server copy for a sync to bring back. Anything
     * else — QUEUED (still in flight; a WorkManager job still owns it) or a row that has since
     * adopted a server id — is left untouched, which is why the guard lives in the DAO query
     * itself rather than a check made here and then trusted.
     *
     * **Two different kinds of local file, two different answers.** A [CachedMessage.pendingAttachments]
     * entry's own picked-file URI (a staged document, a recorded voice note not yet uploaded) is
     * left exactly where it lies: a *successful* send never deletes that source either, so doing
     * it only on discard would make discard the one path that behaves differently for a condition
     * this app already tolerates uniformly. But a part whose upload already **succeeded** before
     * the send itself was refused is a different case: its bytes have already been moved or copied
     * into the same cache a downloaded attachment's bytes live in
     * (`RecordedAudioCache.promote`/`SentFileCache.promote`), and this row's own
     * [CachedMessage.pendingAttachments] is the only remaining pointer to that attachment id —
     * once the row is gone, nothing in the app can ever name it again. Those files ARE released
     * here, before the row itself is deleted, because this is the last moment that is possible.
     */
    suspend fun discard(localId: Long)

    /** Take one live message from the hub: adopt it into a row we already have, or insert it. */
    suspend fun adopt(message: Message)

    /** Apply a `message_updated`: update the row it names (delivered → ✓✓), or insert if unseen. */
    suspend fun applyUpdate(message: Message)

    /** Merge a page: adopt each message into the row it belongs to, or insert it, in one transaction. */
    suspend fun merge(messages: List<Message>)

    /** Drop the history, KEEP the unsent rows. See [RoomMessageCache.resetHistory]. */
    suspend fun resetHistory()

    /** Everything, including the unsent rows. Sign-out only. */
    suspend fun clear()

    // ------------------------------------------------------------------ read cursor

    /** Advance the read cursor to [id], monotonically — a stale id never rewinds it (§6c). */
    suspend fun markRead(id: Int)

    /** The read cursor now — the entry snapshot the unread divider is drawn from. 0 = nothing read. */
    suspend fun lastReadId(): Int

    /** How many synced messages are newer than the read cursor, right now. */
    suspend fun unreadCount(): Int

    /** The id of the oldest received message past [cursor], or null when nothing is unread —
     * see [MessageDao.firstUnreadId]. Pair with [indexOf] for its absolute position. */
    suspend fun firstUnreadId(cursor: Int): Int?

    /** Whether any synced message at or below [cursor] is cached — see [MessageDao.hasReadAnchor]. */
    suspend fun hasReadAnchor(cursor: Int): Boolean

    /** The unread count as a live stream — re-emits as messages arrive and as the cursor advances. */
    fun unreadCountFlow(): Flow<Int>

    /** Unread rows for the conversation notification card — [MessageDao.unreadForNotification]'s
     * own doc has the cap and why it matches [unreadCount]'s definition of unread. */
    suspend fun unreadForNotification(): List<Message>

    /** Every pin, newest first, lapsed ones included — [Pin.isActive] judges expiry. */
    fun pinsFlow(): Flow<List<Pin>>

    /** The cached rows for [serverIds] (hub ids), in no particular order; ids not cached are absent. */
    fun messagesByServerIdsFlow(serverIds: List<Int>): Flow<List<CachedMessage>>

    /** The cached rows for [localIds] in thread order, newest first; ids with no row are absent. */
    fun messagesByLocalIdsFlow(localIds: List<Long>): Flow<List<CachedMessage>>

    /** Pin the synced message [serverId]; a null [expiresAt] means until unpinned. */
    suspend fun pin(serverId: Int, expiresAt: Long?)

    suspend fun unpin(serverId: Int)
}

/**
 * The cached thread, and the only thing allowed to write to it.
 *
 * ## Everything goes through one lock, and that is the whole design
 *
 * A user scrolling up (a before= page) while a reply arrives over SSE is not an exotic
 * interleaving — it is Tuesday. Two writers reconciling the same thread at the same
 * instant is exactly the race the Matrix iOS SDK shipped as a store-corruption bug, and
 * the fix they landed was brute-force serialisation. So: **one [Mutex], and no public
 * method that writes without holding it.** The invariant is enforced, not assumed.
 *
 * ## Dedupe by identity, never by content
 *
 * A message can legitimately arrive twice — once live over SSE, once in the since= page
 * fetched by a staleness check that fired at the same moment. Both are matched and
 * merged, never appended twice:
 *
 * - a **hub** message by its [CachedMessage.serverId];
 * - **our own** message by its [CachedMessage.clientMsgId], which is how a row we are
 *   already showing recognises itself when the hub hands it back wearing its canonical
 *   name.
 *
 * The unique indices on both columns are the backstop: if a code path ever slips past
 * this class, the insert fails loudly instead of silently doubling a message.
 */
class RoomMessageCache(
    private val db: ChatDatabase,
    /**
     * Where an already-uploaded attachment's cached bytes live, for [discard] to release —
     * a supplier, not a resolved [File], the same deferral every other attachment-cache class
     * in this app takes: resolving it can touch disk on first use, and a caller decides what
     * thread that runs on ([discard] is the one method here that does).
     */
    private val cacheDir: () -> File,
    /**
     * Where [discard] runs the file release — [Dispatchers.IO] in production, the one default
     * every other disk-touching call in this app already takes. Overridable only so a test can
     * collapse it onto the calling coroutine: a real dispatcher hop inside a fire-and-forget
     * `viewModelScope.launch` is invisible to `advanceUntilIdle()`, the same class of problem
     * `ChatViewModelTest` already worked around for Room's own executors.
     */
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : MessageCache {

    private val dao = db.messages()
    private val writeLock = Mutex()

    override suspend fun isEmpty(): Boolean = dao.count() == 0

    override fun pagingSource(): PagingSource<Int, CachedMessage> = dao.pagingSource()

    override fun recentSyncedFlow(limit: Int): Flow<List<CachedMessage>> = dao.recentSyncedFlow(limit)

    // ------------------------------------------------------------------ cursors

    override suspend fun syncAnchor(): Int? = dao.newestSynced()?.serverId

    override suspend fun backCursor(): Int? = dao.oldestSynced()?.serverId

    override suspend fun indexOf(serverId: Int): Int? =
        // Absent rather than 0: nothing sorting ahead of a row that is not there is a true
        // count and a false answer, and re-anchoring on it would open the thread at the newest
        // message as though the landing had worked.
        if (dao.messageByServerId(serverId) == null) null else dao.rowsAhead(serverId)

    // A plain read, lockless like the cursor reads above — the Mutex serialises writers, not
    // readers. `mapNotNull` rather than `map { it.serverId!! }`: the DAO's own WHERE already
    // restricts to rows that have one, but this reads honestly against the column's own nullable
    // type rather than asserting past it.
    override suspend fun openMessageIds(): List<Int> =
        dao.openCandidates()
            .filter { row ->
                (row.role == "user" && row.sendState == SendState.SENT.name) || row.blocks.any { it.state == null }
            }
            .mapNotNull { it.serverId }

    // ------------------------------------------------------------------ sending

    /**
     * Stage a message the user just sent, before the hub has seen it.
     *
     * It has no [CachedMessage.serverId] yet, so the thread ordering keeps it at the
     * bottom; it adopts a canonical id the moment the hub echoes it back (see [adopt]).
     */
    override suspend fun stageOutgoing(
        clientMsgId: String,
        text: String,
        pendingAttachments: List<PendingAttachment>,
        replyTo: ReplyQuote?,
    ): CachedMessage =
        writeLock.withLock {
            val row = CachedMessage(
                serverId = null,
                clientMsgId = clientMsgId,
                role = "user",
                text = text,
                // The PHONE's clock, and provisional — [adoptLocked] overwrites it with the
                // hub's canonical created_at the moment the message is echoed back, so the
                // phone's clock never becomes the record of when anything happened. A row that
                // FAILS to send keeps this value for as long as the user leaves it there, so it
                // cannot be left blank.
                createdAt = Instant.now().toString(),
                sendState = SendState.QUEUED.name,
                pendingAttachments = pendingAttachments,
                replyTo = replyTo,
            )
            row.copy(localId = dao.insert(row))
        }

    // A plain read, lockless like the cursor reads above — the Mutex serialises writers, not
    // readers.
    override suspend fun outgoingRow(clientMsgId: String): CachedMessage? = dao.findByClientMsgId(clientMsgId)

    override suspend fun recordAttachmentUploaded(clientMsgId: String, localId: String, uploadedId: String) =
        writeLock.withLock {
            val row = dao.findByClientMsgId(clientMsgId) ?: return@withLock
            val updated = row.pendingAttachments.map {
                if (it.localId == localId) it.copy(uploadedId = uploadedId, progress = null) else it
            }
            dao.update(row.copy(pendingAttachments = updated))
        }

    override suspend fun updateAttachmentProgress(clientMsgId: String, localId: String, progress: Float) =
        writeLock.withLock {
            val row = dao.findByClientMsgId(clientMsgId) ?: return@withLock
            val updated = row.pendingAttachments.map {
                if (it.localId == localId) it.copy(progress = progress) else it
            }
            dao.update(row.copy(pendingAttachments = updated))
        }

    /**
     * The send did not get through.
     *
     * A no-op if the message has already been adopted, which is not a defensive nicety:
     * the stream can die *after* the hub echoed the message back, and a message already
     * in the hub's history must not be relabelled as undelivered just because its reply
     * was lost.
     */
    override suspend fun markFailed(clientMsgId: String) = writeLock.withLock {
        val row = dao.findByClientMsgId(clientMsgId) ?: return@withLock
        if (row.serverId != null) return@withLock
        dao.update(row.copy(sendState = SendState.FAILED.name))
    }

    override suspend fun markQueued(clientMsgId: String) = writeLock.withLock {
        val row = dao.findByClientMsgId(clientMsgId) ?: return@withLock
        // Nothing to re-queue once the hub has it — a retry raced the send that got through.
        if (row.serverId != null) return@withLock
        dao.update(row.copy(sendState = SendState.QUEUED.name))
    }

    override suspend fun discard(localId: Long) = writeLock.withLock {
        // Read first: the row's own pendingAttachments name what an already-uploaded part still
        // owns, and that has to be known before the row naming it is gone. Checked against
        // FAILED here too, ahead of the file release below — [MessageDao.deleteFailed]'s own SQL
        // guard protects the ROW from ever being deleted at the wrong state, but only this check
        // stops a QUEUED row's still-in-flight upload from having its bytes released early.
        val row = dao.findByLocalId(localId) ?: return@withLock
        if (row.sendState != SendState.FAILED.name) return@withLock
        withContext(ioDispatcher) { releaseUploadedAttachmentFiles(cacheDir(), row.pendingAttachments) }
        dao.deleteFailed(localId)
    }

    // ------------------------------------------------------------------ receiving

    override suspend fun adopt(message: Message) = writeLock.withLock { adoptLocked(message) }

    override suspend fun applyUpdate(message: Message) = writeLock.withLock {
        // adoptLocked would *skip* a row it already has (it dedupes); an update must change
        // it. Both kinds of update are monotonic, and both guards below are what make that true
        // here rather than only on the hub: an update can arrive older than what we hold — the
        // open-message reconcile's refetch races the live stream — so a ✓✓ is never dragged
        // back to ✓, and a resolved block is never reopened by a copy read before it resolved.
        val row = dao.findByServerId(message.id) ?: return@withLock adoptLocked(message)
        dao.update(
            row.copy(
                text = message.text,
                attachments = message.attachments,
                blocks = keepResolved(held = row.blocks, incoming = message.blocks),
                sendState = if (message.deliveredAt != null) SendState.DELIVERED.name else row.sendState,
            ),
        )
    }

    /**
     * Merge a page of hub messages in ONE transaction, and that is a UI decision as much
     * as a correctness one. Room's invalidation tracker fires when a transaction
     * *commits*, so a page written row-by-row emits once PER ROW — and the screen renders
     * the list growing one message at a time, each arrival shoving the previous one
     * upward. On a cold load of fifty that is fifty emissions and a visible flood. One
     * transaction, one emission, fifty messages already there.
     */
    override suspend fun merge(messages: List<Message>) = writeLock.withLock {
        db.withTransaction { messages.forEach { adoptLocked(it) } }
    }

    // ------------------------------------------------------------------ wiping

    /**
     * The synced cache no longer belongs to this hub: drop it and reload from scratch.
     *
     * Happens when the connect-edge health check finds the hub's history epoch has changed
     * since this device last synced — a rebuild reuses ids from 1, so a stale anchor usually
     * still resolves against the rebuilt hub (a silent ghost merge) rather than failing
     * outright, which is why this is caught by comparing the hub's identity once per connect
     * instead of by any per-page error. The client treats a changed epoch as *"this cache may
     * not be from this hub"* and silently reloads — not as an error to show the user, who has
     * nothing to do about it and whose history is intact on the (real) hub.
     *
     * **The unsent rows survive.** They are the one thing this cache holds that the hub
     * does not, and dropping them would destroy words the user wrote and no hub ever saw.
     * That carve-out is easy to forget precisely because "the cache holds nothing unique"
     * is otherwise exactly true.
     *
     * The read cursor goes, though: the ids it named may no longer mean the same messages
     * once history reloads (a rebuilt hub reuses ids from 1), so it resets to nothing-read
     * and the reloaded thread reads unread once — a wipe costs `last_read_id` (§6c, §7c). The
     * two deletes ride one transaction, so the live unread count never flashes a between-state.
     * Pins go for the same reason, in the same transaction.
     */
    override suspend fun resetHistory() = writeLock.withLock {
        db.withTransaction {
            dao.deleteSyncedHistory()
            dao.clearReadState()
            dao.clearPins()
        }
    }

    /** Sign-out. Everything goes — the next person to use this phone is not this user. */
    override suspend fun clear() = writeLock.withLock {
        db.withTransaction {
            dao.deleteAll()
            dao.clearReadState()
            dao.clearPins()
        }
    }

    // ------------------------------------------------------------------ read cursor
    //
    // The WRITE holds `writeLock`, like every other write here: chat.md's "one lock, and no write
    // path that skips it" is the whole design, and a cursor write earns no exception — even though
    // its monotonic upsert is atomic on its own. The reads stay lockless, exactly as the other
    // cursor reads (syncAnchor/backCursor) are: the Mutex serialises writers, not readers.

    override suspend fun markRead(id: Int) = writeLock.withLock { dao.markRead(id) }

    override suspend fun lastReadId(): Int = dao.lastReadId()

    override suspend fun unreadCount(): Int = dao.unreadCount()

    override fun unreadCountFlow(): Flow<Int> = dao.unreadCountFlow()

    override suspend fun firstUnreadId(cursor: Int): Int? = dao.firstUnreadId(cursor)

    override suspend fun hasReadAnchor(cursor: Int): Boolean = dao.hasReadAnchor(cursor)

    // A plain read, lockless like the cursor reads above — the Mutex serialises writers, not
    // readers.
    override suspend fun unreadForNotification(): List<Message> =
        dao.unreadForNotification().mapNotNull { it.toMessage() }

    // ------------------------------------------------------------------ pins
    //
    // Writes hold `writeLock` like every other write; the read is a lockless stream.

    override fun pinsFlow(): Flow<List<Pin>> = dao.pinsFlow()

    override fun messagesByServerIdsFlow(serverIds: List<Int>): Flow<List<CachedMessage>> =
        dao.messagesByServerIdsFlow(serverIds)

    override fun messagesByLocalIdsFlow(localIds: List<Long>): Flow<List<CachedMessage>> =
        dao.messagesByLocalIdsFlow(localIds)

    override suspend fun pin(serverId: Int, expiresAt: Long?) = writeLock.withLock {
        dao.upsertPin(Pin(serverId, expiresAt))
    }

    override suspend fun unpin(serverId: Int) = writeLock.withLock { dao.deletePin(serverId) }

    // ------------------------------------------------------------------ internals

    private suspend fun adoptLocked(message: Message) {
        // Already have it under its canonical id (a since= page racing the SSE stream
        // that is already delivering it — ordinary foreground timing, not a corner).
        dao.findByServerId(message.id)?.let { return }

        // Only a message WE sent can be adopted into a row we are already showing. The
        // role check is belt and braces on top of the null check, and it is here because
        // the braces were needed: a decode bug once gave every assistant message the
        // clientMsgId "null" — the four-character string, from a JSON null read as text —
        // so every reply shared one identity and each new one adopted the previous one's
        // row, overwriting its id and swallowing the answer. Nothing about "an assistant
        // message may adopt a queued row" was ever true, so it is no longer expressible here.
        val staged = message.clientMsgId
            ?.takeIf { message.role == Role.USER }
            ?.let { dao.findByClientMsgId(it) }
        if (staged != null) {
            dao.update(
                staged.copy(
                    serverId = message.id,
                    createdAt = message.createdAt,
                    sendState = message.deliveredState(),
                    // The hub's own attachments (real ids, in the order it linked them) replace
                    // the local picks now that the send is confirmed — pendingAttachments has
                    // done its one job (rendering the queued bubble, resuming an interrupted
                    // upload) and a stale local URI must not outlive it.
                    attachments = message.attachments,
                    blocks = message.blocks,
                    pendingAttachments = emptyList(),
                    // The hub's snapshot is the record; the one staged here only drew the queued bubble.
                    replyTo = message.replyTo,
                ),
            )
            return
        }

        dao.insert(message.toRow())
    }

    private fun Message.toRow() = CachedMessage(
        serverId = id,
        clientMsgId = clientMsgId,
        role = if (role == Role.USER) "user" else "assistant",
        text = text,
        createdAt = createdAt,
        sendState = deliveredState(),
        attachments = attachments,
        blocks = blocks,
        replyTo = replyTo,
        source = source,
    )

    // A message the hub already stamped delivered arrives at ✓✓, not ✓ — true for a live
    // event and for history fetched after the fact.
    private fun Message.deliveredState() =
        if (deliveredAt != null) SendState.DELIVERED.name else SendState.SENT.name
}

/**
 * [incoming], except that a block [held] already resolved stays resolved — a resolution is
 * terminal (architecture §5), so an incoming `state: null` for it can only be a stale read.
 * Matched by position: a message's blocks never change shape, only state, so a list of a
 * different length is not the same blocks and is taken as it comes.
 */
private fun keepResolved(held: List<Block>, incoming: List<Block>): List<Block> =
    if (held.size != incoming.size) {
        incoming
    } else {
        incoming.mapIndexed { i, block -> if (block.state == null && held[i].state != null) held[i] else block }
    }

/**
 * Deletes the attachment-cache folder an already-uploaded `audio`/`file` part owns — the same
 * folder `RecordedAudioCache.promote`/`SentFileCache.promote` wrote it into the moment its own
 * upload succeeded. [discard]'s own doc has the full reasoning for why this runs at all; here,
 * only the "which parts, which folder" question.
 *
 * A part with no [PendingAttachment.uploadedId] never finished uploading — nothing was moved or
 * copied anywhere yet, so there is no folder to release. `image` parts are skipped even when
 * uploaded: `MessageSender`'s own doc is explicit that an image needs no promotion (Coil already
 * cached it off the picker's own local URI), so there is no attachment-keyed folder here for one
 * to own.
 *
 * Best-effort, like the two callers whose work this undoes: nothing downstream depends on this
 * succeeding, a missing folder is simply skipped, and a failed delete only leaves the same kind
 * of orphan an interrupted promote/copy could already leave.
 */
private fun releaseUploadedAttachmentFiles(cacheDir: File, pendingAttachments: List<PendingAttachment>) {
    for (part in pendingAttachments) {
        val uploadedId = part.uploadedId ?: continue
        if (part.kind != "audio" && part.kind != "file") continue
        runCatching { attachmentCacheFolder(cacheDir, uploadedId).deleteRecursively() }
    }
}
