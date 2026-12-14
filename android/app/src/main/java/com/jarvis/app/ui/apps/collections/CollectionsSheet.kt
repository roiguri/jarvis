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

    data class File(val file: FieldValue.File) : SheetValue
}

data class SheetField(val label: String, val value: SheetValue)

/** One state's button. [current] is the item's status as the sheet should draw it. */
data class StateOption(val name: String, val label: String, val current: Boolean)

/**
 * The status as buttons: one per state, in the order the agent declares them. [hint] says what
 * the closed states do to where the item is listed, and is null when nothing closes.
 */
data class StatusEditor(val states: List<StateOption>, val hint: String?)

/**
 * Everything an item's sheet says, worked out ahead of drawing it. [status] is null for a
 * collection with no status; [notes] is null when the item has none.
 */
data class ItemSheet(
    val kicker: String,
    val title: String,
    val meta: String,
    val status: StateLabel?,
    val editor: StatusEditor?,
    val fields: List<SheetField>,
    val notes: String?,
    val archived: Boolean,
    /**
     * The question the delete confirmation asks, or null where there is no delete to offer — an
     * archived collection is read-only.
     */
    val deleteQuestion: String?,
)

/** Said under a sheet whose status can be changed here: everything else about the item cannot. */
const val SHEET_EDIT_HINT_STATUS = "Fields, notes and section are edited in chat — just tell Jarvis."

/** Said under a sheet with nothing editable on it: no status, or an archived collection. */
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

/** What the delete confirmation asks, naming both the item and where it lives. */
fun deleteQuestion(title: String, collectionName: String): String =
    "Delete “$title” from $collectionName? This can't be undone."

/** The line under the sheet: what can and cannot be edited here. */
fun sheetEditHint(sheet: ItemSheet): String =
    if (sheet.editor != null) SHEET_EDIT_HINT_STATUS else SHEET_EDIT_HINT

/**
 * [pendingStatus] is a status write still on its way: the buttons draw it as current, over the
 * answer, so a tap answers at once and a write that fails simply stops being drawn.
 */
fun itemSheet(
    header: CollectionHeaderDto,
    item: CollectionItemDto,
    now: Instant = Instant.now(),
    today: LocalDate = LocalDate.now(),
    pendingStatus: String? = null,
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
            is FieldValue.File -> SheetValue.File(decoded)
        }
        SheetField(humanize(field.name), value)
    }
    return ItemSheet(
        kicker = itemKicker(header.name, schema.sections, item.section),
        title = item.title,
        meta = itemMeta(item, now),
        // Read-only only where it cannot be changed: an archived collection's status is a chip.
        status = if (status != null && item.status != null && header.archived) {
            StateLabel(item.status.replaceFirstChar { it.uppercase() }, stateTone(status, item.status))
        } else {
            null
        },
        editor = if (status != null && item.status != null && !header.archived) {
            val current = pendingStatus ?: item.status
            StatusEditor(
                states = status.states.map { StateOption(it, it.replaceFirstChar { c -> c.uppercase() }, it == current) },
                hint = status.closed.takeIf { it.isNotEmpty() }?.let { closed ->
                    closed.joinToString(" / ") { it.replaceFirstChar { c -> c.uppercase() } } +
                        " moves it out of ${openName(status)}."
                },
            )
        } else {
            null
        },
        fields = fields,
        notes = item.notes?.takeIf { it.isNotBlank() },
        archived = header.archived,
        deleteQuestion = if (header.archived) null else deleteQuestion(item.title, header.name),
    )
}
