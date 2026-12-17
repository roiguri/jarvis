package com.jarvis.app.data.cache

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.Block
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.PendingAttachment
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.Role

/**
 * One row of the cached thread.
 *
 * ## Three identities, and none of them is interchangeable
 *
 * - [localId] is the row. Room mints it on insert, it never changes, and it is what
 *   the UI keys on — so a message can be rendered, then adopt a server id, without the
 *   list seeing a different item and animating a swap. It also breaks ties between
 *   unsent rows, which have no server id to order by (see [MessageDao]).
 * - [serverId] is the hub's canonical cursor — a monotonic integer, **null until the
 *   hub has seen the message.** The only thing that may be used as a pagination cursor.
 * - [clientMsgId] is ours: the id we minted for the *send*. It is how a message we are
 *   already showing is recognised when the hub hands it back wearing its canonical
 *   [serverId] — on the live stream, on a replayed double-tap, or in a page synced down
 *   days later. Null on anything we did not send.
 *
 * ## The unique indices are load-bearing
 *
 * Both are unique, and SQLite treats every NULL as distinct, so the constraint applies
 * exactly to the rows that have the value and not at all to the rows that don't. They
 * are what stops the same message existing twice when a since= fetch races the SSE
 * stream that is already delivering it — which is not exotic, it is what a phone does
 * on every foreground.
 */
@Entity(
    tableName = "messages",
    indices = [
        Index(value = ["serverId"], unique = true),
        Index(value = ["clientMsgId"], unique = true),
    ],
)
data class CachedMessage(
    @PrimaryKey(autoGenerate = true) val localId: Long = 0,
    val serverId: Int?,
    val clientMsgId: String?,
    val role: String,
    val text: String,
    val createdAt: String,
    val sendState: String,
    /**
     * Stored as a JSON blob via [AttachmentListConverter] — Room has no column type for a
     * list, and there is exactly one caller of this column (the message row), so a child
     * table would be machinery with nothing to join against yet.
     */
    val attachments: List<Attachment> = emptyList(),
    /**
     * Stored as a JSON blob via [BlockListConverter], the same reason [attachments] is: no
     * Room column type for a list, and one caller of this column. Rides the row rather than a
     * child table for the same reason — no query joins against it yet, only [MessageDao]'s
     * whole-row reads and writes. What decoded a `kind` this app cannot render into an opaque
     * block on the way in ([Block]'s own serializer) is what hands it back unchanged here;
     * this column adds no leniency of its own.
     */
    val blocks: List<Block> = emptyList(),
    /**
     * The local picks a still-unsent user message carries — what the queued bubble renders
     * before the hub has minted real ids, and what the outbox re-reads to resume an upload a
     * WorkManager retry interrupted (each part's [PendingAttachment.uploadedId] is the resume
     * point). Emptied the moment [MessageCache.adopt] confirms the send: the hub's own
     * [attachments] is canonical from then on, and there is nothing left to resume.
     */
    val pendingAttachments: List<PendingAttachment> = emptyList(),
    /**
     * The quote this message carries, as a JSON blob ([ReplyQuoteConverter]). On a still-unsent
     * reply it is the quote built from the cached original, and it is also what the outbox reads
     * the target id from — so a reply queued offline keeps its link across a restart. The hub's
     * own snapshot replaces it when the send is confirmed.
     */
    val replyTo: ReplyQuote? = null,
    val source: String? = null,
)

/** Where a message is in its journey to the hub. Only [SENT] rows have a [CachedMessage.serverId]. */
enum class SendState {
    /** Composed on the device, not yet accepted by the hub — no server id. The clock. */
    QUEUED,

    /**
     * The hub has it: the row carries a [CachedMessage.serverId]. The single tick, and
     * the *only* state a pagination cursor may come from.
     */
    SENT,

    /**
     * The **agent** has it — the hub stamped `delivered_at` and told us over the stream.
     * The double tick, and it means received, not answered: it lands a moment after the
     * send, long before any reply.
     */
    DELIVERED,

    /**
     * The hub rejected it.
     *
     * **These rows are the one thing the cache holds that the hub does not.** A message
     * the hub rejected exists nowhere else in the world, so a history wipe (see
     * [MessageCache.resetHistory]) drops the *history* and keeps these. It is an easy
     * mistake to make precisely because "the cache holds nothing unique" is otherwise
     * true.
     */
    FAILED,
}

/**
 * A synced row read back out as the domain [Message] — `null` for a row the hub has not accepted,
 * since a [Message] without a real id would be a claim the hub never made. One copy, so a field
 * added to the row reaches every reader (the notification card and the pin drawer both build
 * their one-line text from this).
 */
internal fun CachedMessage.toMessage(): Message? {
    val id = serverId ?: return null
    return Message(
        id = id,
        role = if (role == "user") Role.USER else Role.ASSISTANT,
        createdAt = createdAt,
        text = text,
        attachments = attachments,
        blocks = blocks,
        replyTo = replyTo,
        source = source,
    )
}
