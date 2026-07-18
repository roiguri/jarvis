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
    // This app carries neither yet, so every message it holds has text; the type widens to
    // nullable when the first of them arrives.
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
)

enum class Role { USER, ASSISTANT }
