package com.jarvis.app.data.chat

import com.jarvis.app.data.model.Message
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
 * existed for now lives at the *block* level, and arrives with the blocks it protects.
 *
 * Only the fields this app reads are declared; `ignoreUnknownKeys` drops `blocks`,
 * `meta`, `client_ts`, and `updated_at` — none of which is rendered yet.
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
)

/**
 * A message with no `text` cannot occur yet — this app sends and shows nothing but prose,
 * so the hub has no other content to hand back. The empty-string fallback is a floor that
 * only matters the day attachments or blocks let a text-less message exist, at which point
 * the model's `text` widens to nullable and this coalesce goes away.
 */
fun MessageDto.toMessage(): Message = Message(
    id = id,
    role = if (role == "user") Role.USER else Role.ASSISTANT,
    createdAt = createdAt,
    text = text ?: "",
    clientMsgId = clientMsgId,
    deliveredAt = deliveredAt,
)
