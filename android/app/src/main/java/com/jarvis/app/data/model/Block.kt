package com.jarvis.app.data.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

/**
 * One interactive element on a message — the base envelope `{kind, summary, state, payload}`
 * (architecture §5). [ConfirmationBlock] is the only kind this app decodes structurally;
 * everything else — `card`, `buttons`, `form`, and any kind a future hub adds — decodes into
 * [UnknownBlock] rather than failing. The hub rejects an unrecognised `kind` at the door; the
 * client never does (§5's stated asymmetry), and [BlockSerializer] is where that leniency
 * actually lives.
 */
@Serializable(with = BlockSerializer::class)
sealed interface Block {
    val state: String?
    val summary: String?
}

@Serializable
data class ConfirmationBlock(
    val payload: ConfirmationPayload,
    override val summary: String,
    override val state: String? = null,
    // Never read to decide anything — [BlockSerializer] already committed to this class before
    // decoding it — but it must still be WRITTEN on encode, or a block this app re-encodes (the
    // cache does, storing it back as a JSON blob) loses the tag [BlockSerializer] dispatches on
    // and comes back as an opaque unknown instead of itself. `@EncodeDefault` is load-bearing:
    // `protocolJson` leaves `encodeDefaults` at its library default (off), which would otherwise
    // omit a value that never varies from its own default — exactly this field, always.
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val kind: String = "confirmation",
) : Block

/**
 * `body` carries the question this block asks — required, since nothing else on the block
 * carries it. `title` is optional and renders no row at all when absent; it exists for the
 * rarer confirmation whose question needs a heading above detail. The two labels are what
 * vary the button wording between one confirmation and another; a `null` label means the
 * renderer's own default wording.
 */
@Serializable
data class ConfirmationPayload(
    @SerialName("callback_id") val callbackId: String,
    val body: String,
    val title: String? = null,
    @SerialName("confirm_label") val confirmLabel: String? = null,
    @SerialName("cancel_label") val cancelLabel: String? = null,
)

/**
 * A block whose `kind` this app has no renderer for, or one it could not decode at all.
 * [payload] rides opaque and is never inspected — the only use this app has for it is to hand
 * it back unchanged if the block is ever re-encoded (the cache does exactly that). A block
 * that failed decode outright (not merely an unrecognised `kind`) lands here too, with [kind]
 * best-effort and [payload] the whole raw element — see [BlockSerializer].
 */
@Serializable
data class UnknownBlock(
    val kind: String,
    override val state: String? = null,
    override val summary: String? = null,
    val payload: JsonElement = JsonNull,
) : Block

/**
 * Peeks `kind` off the raw tree and dispatches — and never throws. `blocks` rides inside
 * every history page, and a page is decoded in one call with no per-item granularity
 * (`JsonHttp.send`'s catch is page-wide), so one element this app cannot make sense of — an
 * unrecognised `kind`, a `confirmation` missing its `callback_id`, or not even a JSON object —
 * must degrade to an opaque [UnknownBlock] rather than sinking the message, or the page, that
 * carries it.
 */
object BlockSerializer : KSerializer<Block> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("Block")

    override fun deserialize(decoder: Decoder): Block {
        val input = decoder as JsonDecoder
        val element = input.decodeJsonElement()
        return runCatching { decodeKnown(input, element) }.getOrElse { toUnknownBlock(element) }
    }

    override fun serialize(encoder: Encoder, value: Block) {
        val output = encoder as JsonEncoder
        val element = when (value) {
            is ConfirmationBlock -> output.json.encodeToJsonElement(ConfirmationBlock.serializer(), value)
            is UnknownBlock -> output.json.encodeToJsonElement(UnknownBlock.serializer(), value)
        }
        output.encodeJsonElement(element)
    }

    private fun decodeKnown(input: JsonDecoder, element: JsonElement): Block {
        val kind = stringField(element, "kind")
        return if (kind == "confirmation") {
            input.json.decodeFromJsonElement(ConfirmationBlock.serializer(), element)
        } else {
            input.json.decodeFromJsonElement(UnknownBlock.serializer(), element)
        }
    }

    /**
     * The last resort: only ever safe casts, so this itself cannot be what throws. [state]
     * is peeked the same way [kind] is — a decode that failed for some other reason (a
     * `confirmation` missing its `callback_id`, say) may still carry a real, already-resolved
     * `state`, and reporting that as `null` would tell the one lie `state is not None` as a
     * staleness test can never afford: a resolved block rendered as if it were still live.
     * `summary` is peeked the same way — a block this app has no renderer for is exactly what
     * lets it fall back to a chip quoting the block's own words instead of a bare announcement
     * that something is hidden.
     */
    private fun toUnknownBlock(element: JsonElement) = UnknownBlock(
        kind = stringField(element, "kind") ?: "unknown",
        state = stringField(element, "state"),
        summary = stringField(element, "summary"),
        payload = element,
    )

    private fun stringField(element: JsonElement, name: String): String? =
        ((element as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull
}
