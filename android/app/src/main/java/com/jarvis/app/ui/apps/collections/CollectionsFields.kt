package com.jarvis.app.ui.apps.collections

import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.data.apps.CollectionSchemaDto
import com.jarvis.app.data.apps.SchemaStatusDto
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** A field's value once its raw JSON has been checked against the type the schema declared. */
sealed interface FieldValue {
    data class Text(val text: String) : FieldValue

    /** [url] is OkHttp's canonical form of the address, so what is opened is what was validated. */
    data class Url(val url: String) : FieldValue

    data class Number(val value: Double) : FieldValue

    data class Money(val amount: Double, val currency: String) : FieldValue

    data class Date(val date: LocalDate) : FieldValue

    data class Rating(val stars: Int) : FieldValue

    data class Choice(val label: String) : FieldValue

    data class Tags(val tags: List<String>) : FieldValue

    data class File(
        val id: String,
        val kind: String,
        val mimeType: String?,
        val filename: String?,
        val size: Long,
        val state: String,
    ) : FieldValue {
        val isAvailable: Boolean get() = state == "available" || state == "trash"
        val isImage: Boolean get() = kind == "image" || mimeType?.startsWith("image/") == true
        val isVideo: Boolean get() = kind == "video" || mimeType?.startsWith("video/") == true
        val isAudio: Boolean get() = kind == "audio" || mimeType?.startsWith("audio/") == true
        val isVisualMedia: Boolean get() = isAvailable && (isImage || isVideo)
    }
}

/**
 * Reads one field's raw JSON as the type the schema declared for it, or null when it cannot
 * be.
 *
 * **Null is the answer to every kind of unreadable, and it is never a failure.** An unknown
 * type, a value of the wrong shape, an empty string, an empty list and a `url` with any
 * scheme but `http` or `https` all come back null, and the row simply has no chip for that field. The values are
 * agent-relayed and nothing validates them on the way through, so one malformed value must
 * cost its chip and not the screen.
 *
 * **A URL is `http`, `https` or nothing.** It is a string the agent was handed and the app is
 * about to hand to the system, and any other scheme (`javascript:`, `intent:`, `file:`, a bare
 * host with none) is a way to open something other than a web page, so it is never drawn. What
 * is kept is the parsed address in OkHttp's canonical form, not the original text: the parser is
 * more forgiving than the system's hand-off (padding, `http:example.com`, backslashes), and the
 * chip must open exactly what was validated.
 */
fun decodeFieldValue(type: String, element: JsonElement?): FieldValue? = when (type) {
    "text" -> element.nonBlankString()?.let(FieldValue::Text)
    "url" -> element.nonBlankString()?.toHttpUrlOrNull()?.let { FieldValue.Url(it.toString()) }
    "choice" -> element.nonBlankString()?.let(FieldValue::Choice)
    "number" -> (element as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        ?.takeIf { it.isFinite() }?.let(FieldValue::Number)
    "money" -> decodeMoney(element)
    "date" -> element.nonBlankString()?.let(::parseDate)?.let(FieldValue::Date)
    "rating" -> (element as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        ?.takeIf { it in 1..MAX_STARS }?.let(FieldValue::Rating)
    "tags" -> decodeTags(element)
    "file" -> decodeFile(element)
    else -> null
}

private const val MAX_STARS = 5

private fun JsonElement?.nonBlankString(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

private fun decodeMoney(element: JsonElement?): FieldValue.Money? {
    val obj = element as? JsonObject ?: return null
    val amount = (obj["amount"] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        ?.takeIf { it.isFinite() } ?: return null
    val currency = obj["currency"].nonBlankString() ?: return null
    return FieldValue.Money(amount, currency)
}

private fun decodeTags(element: JsonElement?): FieldValue.Tags? {
    val tags = (element as? JsonArray)?.mapNotNull { it.nonBlankString() }.orEmpty()
    return if (tags.isEmpty()) null else FieldValue.Tags(tags)
}

private fun decodeFile(element: JsonElement?): FieldValue.File? {
    val obj = element as? JsonObject ?: return null
    val id = obj["id"].nonBlankString() ?: return null
    val kind = obj["kind"].nonBlankString() ?: "file"
    val mimeType = obj["mime_type"].nonBlankString()
    val filename = obj["filename"].nonBlankString()
    val size = (obj["size"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        ?.coerceAtLeast(0L) ?: 0L
    val state = obj["state"].nonBlankString() ?: "available"
    return FieldValue.File(
        id = id,
        kind = kind,
        mimeType = mimeType,
        filename = filename,
        size = size,
        state = state,
    )
}

private fun parseDate(text: String): LocalDate? = try {
    LocalDate.parse(text)
} catch (_: DateTimeParseException) {
    null
}

/**
 * `₪3,400`, `$45`, `€19.90` — the symbol for the currencies people here actually hold, the
 * code in front for any other. Decimals only when the amount has them.
 */
fun formatMoney(amount: Double, currency: String): String {
    val digits = if (amount % 1.0 == 0.0) "#,##0" else "#,##0.00"
    val grouped = DecimalFormat(digits, DecimalFormatSymbols(Locale.US)).format(kotlin.math.abs(amount))
    val sign = if (amount < 0) "-" else ""
    val symbol = when (currency.uppercase(Locale.ROOT)) {
        "ILS" -> "₪"
        "USD" -> "$"
        "EUR" -> "€"
        "GBP" -> "£"
        else -> null
    }
    return if (symbol != null) "$sign$symbol$grouped" else "$sign$currency $grouped"
}

/** A number with thousands grouped and no trailing zeros: `12`, `1,200`, `2.5`. */
fun formatNumber(value: Double): String =
    DecimalFormat("#,##0.###", DecimalFormatSymbols(Locale.US)).format(value)

/** `★★★★☆`: [stars] filled out of five. */
fun formatRating(stars: Int): String {
    val filled = stars.coerceIn(0, MAX_STARS)
    return "★".repeat(filled) + "☆".repeat(MAX_STARS - filled)
}

/** `1 Oct`, with the year only when it is not [today]'s. */
fun formatFieldDate(date: LocalDate, today: LocalDate): String {
    val pattern = if (date.year == today.year) "d MMM" else "d MMM yyyy"
    return date.format(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH))
}

/** `14 August 2026` — always with the year, for the sheet where the date has room to say it. */
fun formatLongDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH))

/** What a link chip says when no host can be read. Never the raw address. */
const val LINK_FALLBACK = "Link"

/**
 * The host a link points at, without `www.`, or [LINK_FALLBACK].
 *
 * Read by OkHttp rather than `java.net.URI`: agent-supplied addresses carry spaces and
 * unescaped characters that URI rejects and a browser opens without complaint. A chip showing
 * the whole address because it could not be parsed is the worse failure, so there is no
 * fallback to the raw string.
 */
fun linkDomain(url: String): String =
    url.toHttpUrlOrNull()?.host?.removePrefix("www.")?.takeIf { it.isNotEmpty() } ?: LINK_FALLBACK

/** `tasted_on` -> `Tasted on`. */
fun humanize(name: String): String =
    name.replace('_', ' ').replaceFirstChar { it.uppercase() }

/** One visual image/video field on a row, paired with its humanized schema field name. */
data class RowMediaItem(val fieldName: String, val file: FieldValue.File)

/** Whether a collection's schema declares any `file` field. */
fun schemaHasFileFields(schema: CollectionSchemaDto): Boolean =
    schema.fields.any { it.type == "file" }

/** One chip on a row, past the state label and the money figure. */
sealed interface RowChip {
    data class Plain(val text: String) : RowChip

    /** [domain] is what is drawn, with an arrow after it; [url] is what it opens. */
    data class Link(val domain: String, val url: String) : RowChip

    data class Tag(val text: String, val active: Boolean) : RowChip

    data class Choice(val text: String) : RowChip

    data class Rating(val text: String) : RowChip

    /** Non-visual file (PDF, audio, doc) or unavailable/expired file shown as a quiet row token. */
    data class File(val label: String, val file: FieldValue.File) : RowChip
}

/** How a state label reads: where it is on the way to closed. */
enum class StateTone { Neutral, Positive, Caution }

/** A custom state's label and the tone it is drawn in. */
data class StateLabel(val text: String, val tone: StateTone)

/**
 * What a row draws beyond its title: the state label, the right-aligned money figure, the
 * field chips, and any available visual media fields (images/videos) in schema order.
 */
data class RowExtras(
    val state: StateLabel?,
    val money: String?,
    val chips: List<RowChip>,
    val media: List<RowMediaItem> = emptyList(),
)

/**
 * A status with exactly two states, one open and one closed — open/done, unread/read, todo/done.
 * Such a list is ticked from its rows and its closed rows are struck through; its rows carry no
 * state label, since the check says it. Anything else (several open or several closed states,
 * or none closed) is told apart by a label and changed from the sheet.
 */
fun isTwoState(status: SchemaStatusDto?): Boolean =
    status != null && status.states.size == 2 && status.closed.size == 1 && status.closed.single() in status.states

/** The state a two-state list's rows start in. */
fun openState(status: SchemaStatusDto): String = status.states.first { it !in status.closed }

/** The state a tick writes in a two-state list. */
fun closedState(status: SchemaStatusDto): String = status.closed.single()

/**
 * Where [name] sits on the way to closed: a closed state is positive; the first state is where
 * everything starts and is neutral; with nothing closed the last state is the end of the line
 * and reads as positive; anything between is in progress.
 */
fun stateTone(status: SchemaStatusDto, name: String): StateTone = when {
    name in status.closed -> StateTone.Positive
    status.states.indexOf(name) == 0 -> StateTone.Neutral
    status.closed.isEmpty() && status.states.indexOf(name) == status.states.lastIndex -> StateTone.Positive
    else -> StateTone.Caution
}

/**
 * Everything a row shows besides its title, in the schema's own field order and only for
 * fields that have a readable value. The first money field is the right-aligned figure;
 * further ones are chips naming themselves, so no amount loses its label.
 */
fun rowExtras(
    schema: CollectionSchemaDto,
    item: CollectionItemDto,
    today: LocalDate,
    activeTags: Set<String>,
): RowExtras {
    val status = schema.status
    val state = if (status != null && !isTwoState(status) && item.status != null) {
        StateLabel(item.status.replaceFirstChar { it.uppercase() }, stateTone(status, item.status))
    } else {
        null
    }

    var money: String? = null
    val chips = mutableListOf<RowChip>()
    val media = mutableListOf<RowMediaItem>()
    for (field in schema.fields) {
        when (val value = decodeFieldValue(field.type, item.fields[field.name])) {
            null -> Unit
            is FieldValue.Money ->
                if (money == null) {
                    money = formatMoney(value.amount, value.currency)
                } else {
                    chips += RowChip.Plain("${humanize(field.name)} ${formatMoney(value.amount, value.currency)}")
                }
            is FieldValue.Url -> chips += RowChip.Link(linkDomain(value.url), value.url)
            is FieldValue.Rating -> chips += RowChip.Rating(formatRating(value.stars))
            is FieldValue.Choice -> chips += RowChip.Choice(value.label)
            is FieldValue.Tags -> value.tags.forEach { chips += RowChip.Tag(it, active = it in activeTags) }
            is FieldValue.Date -> chips += RowChip.Plain("${humanize(field.name)} ${formatFieldDate(value.date, today)}")
            is FieldValue.Number -> chips += RowChip.Plain("${humanize(field.name)} ${formatNumber(value.value)}")
            is FieldValue.Text -> chips += RowChip.Plain(value.text)
            is FieldValue.File -> {
                val label = humanize(field.name)
                if (value.isVisualMedia) {
                    media += RowMediaItem(label, value)
                } else {
                    chips += RowChip.File(label, value)
                }
            }
        }
    }
    return RowExtras(state = state, money = money, chips = chips, media = media)
}
