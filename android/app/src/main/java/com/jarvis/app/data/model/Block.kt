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
 * (architecture §5). [ConfirmationBlock] and [FormBlock] are the kinds this app decodes
 * structurally; everything else — `card`, `buttons`, and any kind a future hub adds — decodes
 * into [UnknownBlock] rather than failing. The hub rejects an unrecognised `kind` at the door;
 * the client never does (§5's stated asymmetry), and [BlockSerializer] is where that leniency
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

@Serializable
data class FormBlock(
    val payload: FormPayload,
    override val summary: String,
    override val state: String? = null,
    /**
     * What was actually submitted, stamped by the hub when the tap was validated — absent until
     * one is. **This is what makes a resolved form a record rather than an echo:** `payload`
     * carries the agent's proposed `default`s, and without this a `logged` card could only draw
     * those, which are right whenever nothing was edited and wrong the rest of the time.
     *
     * Carried as [JsonPrimitive] per field rather than a typed number, and that is deliberate: the
     * hub promises the agent a whole number stays whole, and only the raw literal survives this
     * app's own re-encode through the cache. A field left empty rides as `JsonNull`, never as a
     * missing key — the hub refuses a partial body precisely so *seen and left blank* stays
     * distinguishable from *dropped*.
     */
    val values: Map<String, JsonPrimitive>? = null,
    // Same reasoning as [ConfirmationBlock.kind] — written on encode so a cached block comes
    // back as itself rather than as an opaque unknown.
    @EncodeDefault(EncodeDefault.Mode.ALWAYS)
    val kind: String = "form",
) : Block

/**
 * A set of boxes filled in and submitted in one go. `title` is required and `subtitle` optional
 * — the reverse of a confirmation's title/body, because a form's own content *is* its rows, so
 * there is no prose field here at all: the sentence introducing it rides on the message's `text`.
 *
 * A form declares no actions. It has exactly one and its tap carries the reserved `"submit"`,
 * so [submitLabel] is the words on that single control and nothing more.
 */
@Serializable
data class FormPayload(
    @SerialName("callback_id") val callbackId: String,
    val title: String,
    val subtitle: String? = null,
    val rows: List<FormRow>,
    @SerialName("submit_label") val submitLabel: String = "Submit",
)

/**
 * One labelled thing being filled in, and the boxes it takes — *"Bench press"* with a reps box
 * and a kg box beside it. **The grouping is carried rather than inferred** because a resolved or
 * expired render collapses a whole *row* to one value, so it has to exist in the payload rather
 * than be re-derived at draw time.
 */
@Serializable
data class FormRow(val label: String, val fields: List<FormField>)

/**
 * One box. **A field carries no label of its own** — [unit] is what names it on screen. It does
 * *not* yet name it to a screen reader: nothing in the render layer composes an accessible name,
 * so a row's boxes are announced anonymously (architecture §10, `D52`). Which is why the hub
 * requires a `unit` on every field of a row that holds more than one; that rule constrains a
 * row's fields against each other, so it is the hub's and there is nothing for this type to say
 * about it.
 *
 * **`type` is the discriminator, and an unrecognised one is load-bearing leniency, not a gap.**
 * `kotlinx.serialization` has no subclass registered for a `select` or a `date`, so decoding one
 * throws — which [BlockSerializer] catches, degrading the whole block to [UnknownBlock] and its
 * honest chip. A phone a release behind a hub that has grown the type vocabulary therefore says
 * it cannot draw the form, rather than drawing it with a field silently missing.
 */
@Serializable
sealed interface FormField {
    val fieldId: String
    val unit: String?
}

/**
 * A free-text box. [default] is the *prepopulation*, not a hint: the box arrives holding the
 * agent's best guess, to be corrected or accepted rather than composed from nothing. There is no
 * placeholder, which renders only into an empty box — a state nothing draws.
 */
@Serializable
@SerialName("text")
data class TextFormField(
    @SerialName("field_id") override val fieldId: String,
    override val unit: String? = null,
    val default: String? = null,
) : FormField

/**
 * A numeric box. Two models rather than one with an untyped default is what makes a [default]
 * disagreeing with its own `type` unrepresentable instead of merely refused.
 *
 * **[default] is `Double` where the wire may carry a whole number, and that is a formatting
 * concern rather than a data one.** `60` decodes to `60.0` and re-encodes — through the cache —
 * as `60.0`, still a valid number default; nothing downstream reads the literal, because every
 * render goes through the formatter that drops a trailing `.0`.
 */
@Serializable
@SerialName("number")
data class NumberFormField(
    @SerialName("field_id") override val fieldId: String,
    override val unit: String? = null,
    val default: Double? = null,
) : FormField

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
            is FormBlock -> output.json.encodeToJsonElement(FormBlock.serializer(), value)
            is UnknownBlock -> output.json.encodeToJsonElement(UnknownBlock.serializer(), value)
        }
        output.encodeJsonElement(element)
    }

    private fun decodeKnown(input: JsonDecoder, element: JsonElement): Block = when (stringField(element, "kind")) {
        "confirmation" -> input.json.decodeFromJsonElement(ConfirmationBlock.serializer(), element)
        "form" -> input.json.decodeFromJsonElement(FormBlock.serializer(), element)
        else -> input.json.decodeFromJsonElement(UnknownBlock.serializer(), element)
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
