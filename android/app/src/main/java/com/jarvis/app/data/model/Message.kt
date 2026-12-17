package com.jarvis.app.data.model

/**
 * One chat message, as the client holds it.
 *
 * [id] is the hub's cursor: a monotonic integer, assigned in the order the hub
 * persisted the message. Ordering the thread by it is correct — and the cache relies
 * on that, so nothing here needs a separately-recorded arrival order.
 */
data class Message(
    val id: Int,
    val role: Role,
    val createdAt: String, // ISO-8601 UTC; parsed at the UI edge
    // The contract allows text to be absent — a message may be only attachments or blocks.
    // This coalesces a wire `null` to "" instead: `MessageRow` skips rendering a blank text
    // slot, so an empty string, skipped, already gives a bare-attachment message nowhere to
    // put words it doesn't have — the same outcome a nullable `text` would, with no second
    // null to check at every call site.
    val text: String,
    /**
     * The id this app minted for the send this message came from, echoed back by the
     * hub on the row it persisted. Null on everything the app did not send — every
     * assistant message. It is how a locally-queued message recognises itself when the
     * hub hands it back under its canonical [id]: on the live stream, on a replayed
     * double-tap, or in a page synced down days later.
     */
    val clientMsgId: String? = null,
    /**
     * When the agent received the message — the ✓✓ signal (§4/§5). Non-null means the
     * agent has it (not that it answered), and it arrives on a `message_updated` a moment
     * after the send. Null until then, and null on the app's own inbound view of an
     * assistant message (nobody delivers Jarvis's words to Jarvis).
     */
    val deliveredAt: String? = null,
    /**
     * Rendered below [text], above [blocks] (architecture §5 — render order is layout, not
     * contract). On an outbound message this is the hub's own echo — the real ids it minted
     * for whatever this app uploaded ahead of the send — never the local picks queued before
     * that; see `CachedMessage.pendingAttachments` for those.
     */
    val attachments: List<Attachment> = emptyList(),
    /**
     * The message's interactive elements, decoded through [Block]'s own serializer — which is
     * where this app's leniency toward a `kind` it cannot render actually lives (§5's stated
     * asymmetry: the hub is strict, the client is not). Empty rather than absent on a message
     * that carries none.
     */
    val blocks: List<Block> = emptyList(),
    /** The message this one answers, as the hub froze it at send time; null on a message that is
     * not a reply. */
    val replyTo: ReplyQuote? = null,
    /** Origin source from `meta.source` (e.g. `"live"`, `"heartbeat"`, `"reminder"`). */
    val source: String? = null,
)

enum class Role { USER, ASSISTANT }
