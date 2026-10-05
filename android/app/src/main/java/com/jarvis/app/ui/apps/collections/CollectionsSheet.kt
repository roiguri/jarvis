package com.jarvis.app.ui.apps.collections

import com.jarvis.app.data.apps.CollectionHeaderDto
import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.ui.apps.formatAgo
import java.time.Instant
import java.time.LocalDate

/** How one field's value is drawn in the sheet's table. */
sealed interface SheetValue {
    data class Plain(val text: String) : SheetValue

    data class Money(val text: String) : SheetValue

    data class Rating(val text: String) : SheetValue

    data class Choice(val text: String) : SheetValue

    /** [domain] is what is drawn, with an arrow after it; [url] is what it opens. */
    data class Link(val domain: String, val url: String) : SheetValue

    data class Tags(val tags: List<String>) : SheetValue
}

data class SheetField(val label: String, val value: SheetValue)

/**
 * Everything an item's sheet says, worked out ahead of drawing it. [status] is null for a
 * collection with no status; [notes] is null when the item has none.
 */
data class ItemSheet(
    val kicker: String,
    val title: String,
    val meta: String,
    val status: StateLabel?,
    val fields: List<SheetField>,
    val notes: String?,
    val archived: Boolean,
)

/** Said under every sheet: nothing here edits an item, so the way to is named. */
const val SHEET_EDIT_HINT = "Edits happen in chat — just tell Jarvis."

/** Said in place of controls on an archived collection's sheet. */
const val SHEET_ARCHIVED_NOTE = "Archived collection · read-only"

/** `Shopping · Furniture & Home`: the collection, and the section only where sections are on. */
fun itemKicker(collectionName: String, sectioned: Boolean, section: String?): String {
    val named = section?.takeIf { sectioned && it.isNotBlank() }
    return if (named == null) collectionName else "$collectionName · $named"
}

/**
 * `Added 3 d ago · edited 2 h ago`. The edit is said only when it differs from the add: an
 * item nobody has touched has one time, and repeating it would read as two events.
 */
fun itemMeta(item: CollectionItemDto, now: Instant = Instant.now()): String {
    val added = formatAgo(item.createdAt, now).takeIf { it.isNotEmpty() }?.let { "Added $it" }
    val edited = item.updatedAt?.takeIf { it != item.createdAt }
        ?.let { formatAgo(it, now) }?.takeIf { it.isNotEmpty() }
        ?.let { "edited $it" }
    return listOfNotNull(added, edited).joinToString(" · ").replaceFirstChar { it.uppercase() }
}

fun itemSheet(
    header: CollectionHeaderDto,
    item: CollectionItemDto,
    now: Instant = Instant.now(),
    today: LocalDate = LocalDate.now(),
): ItemSheet {
    val schema = header.schema
    val status = schema.status
    val fields = schema.fields.mapNotNull { field ->
        val value = when (val decoded = decodeFieldValue(field.type, item.fields[field.name])) {
            null -> return@mapNotNull null
            is FieldValue.Money -> SheetValue.Money(formatMoney(decoded.amount, decoded.currency))
            is FieldValue.Rating -> SheetValue.Rating(formatRating(decoded.stars))
            is FieldValue.Choice -> SheetValue.Choice(decoded.label)
            is FieldValue.Date -> SheetValue.Plain(formatLongDate(decoded.date))
            is FieldValue.Number -> SheetValue.Plain(formatNumber(decoded.value))
            is FieldValue.Text -> SheetValue.Plain(decoded.text)
            is FieldValue.Url -> SheetValue.Link(linkDomain(decoded.url), decoded.url)
            is FieldValue.Tags -> SheetValue.Tags(decoded.tags)
        }
        SheetField(humanize(field.name), value)
    }
    return ItemSheet(
        kicker = itemKicker(header.name, schema.sections, item.section),
        title = item.title,
        meta = itemMeta(item, now),
        status = if (status != null && item.status != null) {
            StateLabel(item.status.replaceFirstChar { it.uppercase() }, stateTone(status, item.status))
        } else {
            null
        },
        fields = fields,
        notes = item.notes?.takeIf { it.isNotBlank() },
        archived = header.archived,
    )
}
