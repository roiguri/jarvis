package com.jarvis.app.data.chat

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.Block
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.Role
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The wire shape of one message from `GET /v1/messages` (and, later, the SSE events).
 *
 * A `@Serializable` DTO decoded through `protocolJson` — deliberately, not a hand-rolled
 * reader. The old client hand-decoded the envelope to keep an unknown message `kind`
 * from throwing, and that reader turned a JSON `null` into the four-character *string*
 * "null" (from `JsonPrimitive.content`), so every assistant reply — all carrying a null
 * `client_msg_id` — shared one identity and merged into a single row. `protocolJson`
 * (`ignoreUnknownKeys`, `explicitNulls = false`) maps a JSON `null` to Kotlin `null`, so
 * the bug is not expressible here. The open-`kind` leniency the hand-rolled reader
 * existed for now lives at the *block* level, in [Block]'s own serializer — a `kind` this
 * app cannot render decodes rather than fails, and arrives with the block it protects.
 *
 * Only the fields this app reads are declared; `ignoreUnknownKeys` drops `client_ts` and
 * `updated_at`, and all of `meta` but its `reply_to`.
 */
@Serializable
data class MessageDto(
    val id: Int,
    val role: String,
    val text: String?,
    @SerialName("client_msg_id") val clientMsgId: String?,
    @SerialName("created_at") val createdAt: String,
    // Absent until the agent receives the message; the client reads leniently (§5), so a
    // missing key is the same as a null one here.
    @SerialName("delivered_at") val deliveredAt: String? = null,
    val attachments: List<Attachment> = emptyList(),
    val blocks: List<Block>? = null,
    val meta: MessageMetaDto? = null,
)

/** `reply_to` and `source` (e.g. `"live"`) read from `meta`. */
@Serializable
data class MessageMetaDto(
    @SerialName("reply_to") val replyTo: ReplyQuote? = null,
    val source: String? = null,
)

/**
 * A text-less message is now real (a bare inbound image) rather than the theoretical case
 * this coalesce used to guard: the composing rule (architecture §5) allows text/attachments/
 * blocks to be independently absent, and [attachments] is how a bare-media message actually
 * arrives. The empty-string floor stays — `MessageRow` skips rendering a blank text slot —
 * so this never widens `Message.text` to nullable; there is nothing a `null` would let the
 * renderer do that an empty string, skipped, does not already do.
 */
fun MessageDto.toMessage(): Message = Message(
    id = id,
    role = if (role == "user") Role.USER else Role.ASSISTANT,
    createdAt = createdAt,
    text = text ?: "",
    clientMsgId = clientMsgId,
    deliveredAt = deliveredAt,
    attachments = attachments,
    blocks = blocks ?: emptyList(),
    replyTo = meta?.replyTo,
    source = meta?.source,
)
