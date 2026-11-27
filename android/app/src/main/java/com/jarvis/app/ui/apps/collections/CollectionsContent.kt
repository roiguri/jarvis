package com.jarvis.app.ui.apps.collections

import com.jarvis.app.data.apps.CollectionDetailDto
import com.jarvis.app.data.apps.CollectionHeaderDto
import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.data.apps.SchemaStatusDto
import com.jarvis.app.ui.apps.formatAgo
import java.time.Instant

/** Which slice of a collection with a status is showing. [All] is the one with no tabs. */
enum class CollectionTab { All, Open, Closed }

/**
 * What the reader has narrowed a collection by, besides the tab. [section] is null for every
 * section, [NO_SECTION_KEY] for the items that have none, and a section's name for that one.
 * [tags] are the tags chosen, and an item must carry **every one** of them.
 *
 * Both outlive a tab switch: they were chosen on purpose, and the `Tags · N` label is what
 * keeps an active filter from going unnoticed.
 */
data class CollectionFilters(
    val section: String? = null,
    val tags: List<String> = emptyList(),
)

/** The [CollectionFilters.section] that picks the items with no section. A section is never blank. */
const val NO_SECTION_KEY = ""

/** One chip in the section row. A null [key] is "All". */
data class SectionFilter(val key: String?, val label: String, val selected: Boolean)

/**
 * One tag in the tag sheet. [count] is how many items would remain were it chosen, given the
 * tab, the section and the tags already chosen. A tag that would leave none is not [enabled]
 * unless it is already [chosen], so it can always be taken back off.
 */
data class TagOption(val tag: String, val count: Int, val chosen: Boolean, val enabled: Boolean)

/** Consecutive items under one heading. A null [heading] is the one group of a collection with no sections. */
data class CollectionGroup(
    val heading: String?,
    val items: List<CollectionItemDto>,
)

/**
 * Everything the collection screen draws below its header, worked out from the answer, the tab
 * and the filters.
 *
 * [openLabel] and [closedLabel] are null together when there are no tabs. [sectionFilters] is
 * empty when there is no row to draw; [tagsLabel] is null when there is no pill to draw.
 * [emptyText] is null when there are rows to show, and [hasActiveFilters] says whether a filter
 * is what emptied it.
 */
data class CollectionContent(
    val tab: CollectionTab,
    val openLabel: String?,
    val closedLabel: String?,
    val sectionFilters: List<SectionFilter>,
    val tagsLabel: String?,
    val tagOptions: List<TagOption>,
    val groups: List<CollectionGroup>,
    val emptyText: String?,
    val hasActiveFilters: Boolean,
)

private const val NO_SECTION = "No section"

/** Tabs exist only where there is a status **and** something that can be closed to put in one. */
fun hasTabs(detail: CollectionDetailDto): Boolean =
    detail.collection.schema.status?.closed?.isNotEmpty() == true

/**
 * `Done` where exactly one state closes an item, `Closed` where several do — a tab named after
 * one state is clearer than a generic one, and a generic one is truer than naming one of many.
 */
fun closedLabel(detail: CollectionDetailDto): String = closedName(detail.collection.schema.status)

/**
 * `Unread` where exactly one state is not closed, `Open` where there are several — the same
 * rule as [closedLabel], so the two tabs name themselves alike.
 */
fun openLabel(detail: CollectionDetailDto): String = openName(detail.collection.schema.status)

fun closedName(status: SchemaStatusDto?): String {
    val closed = status?.closed.orEmpty()
    return if (closed.size == 1) closed.single().replaceFirstChar { it.uppercase() } else "Closed"
}

fun openName(status: SchemaStatusDto?): String {
    if (status == null) return "Open"
    val open = status.states.filter { it !in status.closed }
    return if (open.size == 1) open.single().replaceFirstChar { it.uppercase() } else "Open"
}

/** Whether a row draws a checkbox, and whether it responds. */
enum class CheckboxMode { None, Enabled, Disabled }

/**
 * A row is ticked only in a two-state list (see [isTwoState]): any other status has more than
 * two places to go and is set from the sheet, where each is named. On an archived collection the box is drawn
 * and takes no touch, so the list reads the same as a live one but visibly cannot be edited.
 */
fun checkboxMode(status: SchemaStatusDto?, archived: Boolean): CheckboxMode = when {
    !isTwoState(status) -> CheckboxMode.None
    archived -> CheckboxMode.Disabled
    else -> CheckboxMode.Enabled
}

fun buildContent(
    detail: CollectionDetailDto,
    requestedTab: CollectionTab,
    filters: CollectionFilters,
    lingering: Map<Int, Boolean> = emptyMap(),
): CollectionContent {
    val schema = detail.collection.schema
    val tabs = hasTabs(detail)
    val tab = when {
        !tabs -> CollectionTab.All
        requestedTab == CollectionTab.Closed -> CollectionTab.Closed
        else -> CollectionTab.Open
    }

    // The agent's own flag, never derived from the status name.
    val items = detail.items
    val closedCount = items.count { it.closed == true }
    // An item a checkbox has just moved stays in the tab it left while it lingers, so the tick
    // reads as a row settling rather than vanishing. [lingering] maps it to whether it was closed.
    val inTab = when (tab) {
        CollectionTab.All -> items
        CollectionTab.Open -> items.filter { it.closed != true || lingering[it.itemId] == false }
        CollectionTab.Closed -> items.filter { it.closed == true || lingering[it.itemId] == true }
    }

    val sectioned = schema.sections
    val pickedSection = filters.section.takeIf { sectioned }
    val sectionFilters = if (sectioned) sectionFilters(inTab, pickedSection) else emptyList()
    val inSection = if (pickedSection == null) inTab else inTab.filter { sectionKey(it) == pickedSection }

    val tagField = schema.fields.firstOrNull { it.type == "tags" }?.name
    val chosen = if (tagField == null) emptyList() else filters.tags
    val tagOptions = if (tagField == null) emptyList() else tagOptions(inSection, tagField, chosen)
    val shown = if (chosen.isEmpty() || tagField == null) {
        inSection
    } else {
        inSection.filter { it.carries(tagField, chosen) }
    }

    val hasActiveFilters = pickedSection != null || chosen.isNotEmpty()
    val closedLabel = closedLabel(detail)
    return CollectionContent(
        tab = tab,
        openLabel = if (tabs) "${openLabel(detail)} · ${items.size - closedCount}" else null,
        closedLabel = if (tabs) "$closedLabel · $closedCount" else null,
        sectionFilters = sectionFilters,
        tagsLabel = if (tagOptions.isEmpty()) null else if (chosen.isEmpty()) "Tags" else "Tags · ${chosen.size}",
        tagOptions = tagOptions,
        // A picked section already says where you are, so its heading would only repeat it.
        groups = groupItems(shown, sectioned = sectioned).let { groups ->
            if (pickedSection == null) groups else groups.map { it.copy(heading = null) }
        },
        emptyText = if (shown.isEmpty()) {
            emptyText(detail, tab, hasActiveFilters, closedLabel.lowercase())
        } else {
            null
        },
        hasActiveFilters = hasActiveFilters,
    )
}

private fun sectionKey(item: CollectionItemDto): String = item.section?.takeIf { it.isNotBlank() } ?: NO_SECTION_KEY

private fun tagsOf(item: CollectionItemDto, field: String): List<String> =
    (decodeFieldValue("tags", item.fields[field]) as? FieldValue.Tags)?.tags.orEmpty()

private fun CollectionItemDto.carries(field: String, tags: List<String>): Boolean {
    val mine = tagsOf(this, field)
    return tags.all { it in mine }
}

/**
 * "All", then the sections of the current tab in arrival order, then "No section" if any item
 * has none. Drawn only with at least two sections to tell apart — or with one picked, so a
 * pick that this tab has none of can still be taken back. A picked section the tab lacks stays
 * in the row for the same reason.
 */
private fun sectionFilters(inTab: List<CollectionItemDto>, picked: String?): List<SectionFilter> {
    val keys = inTab.map(::sectionKey)
    val named = keys.filter { it != NO_SECTION_KEY }.distinct().toMutableList()
    if (picked != null && picked != NO_SECTION_KEY && picked !in named) named += picked
    val hasNone = NO_SECTION_KEY in keys || picked == NO_SECTION_KEY
    val ordered = named + if (hasNone) listOf(NO_SECTION_KEY) else emptyList()
    if (ordered.size < 2 && picked == null) return emptyList()
    return listOf(SectionFilter(key = null, label = "All", selected = picked == null)) +
        ordered.map { SectionFilter(key = it, label = if (it == NO_SECTION_KEY) NO_SECTION else it, selected = it == picked) }
}

/**
 * Every tag the current tab and section carry, plus any already chosen, most common first and
 * ties alphabetical. Each count is what would remain with that tag added to the ones chosen —
 * so narrowing can never walk into an empty list without the tag that would do it already
 * disabled.
 */
private fun tagOptions(inSection: List<CollectionItemDto>, field: String, chosen: List<String>): List<TagOption> {
    val matching = inSection.filter { it.carries(field, chosen) }
    val tags = (inSection.flatMap { tagsOf(it, field) } + chosen).distinct()
    return tags.map { tag ->
        val isChosen = tag in chosen
        val count = if (isChosen) matching.size else matching.count { tag in tagsOf(it, field) }
        TagOption(tag = tag, count = count, chosen = isChosen, enabled = isChosen || count > 0)
    }.sortedWith(compareBy({ -it.count }, { it.tag }))
}

/** Consecutive runs of the same section, in arrival order — never sorted, never merged. */
private fun groupItems(items: List<CollectionItemDto>, sectioned: Boolean): List<CollectionGroup> {
    if (items.isEmpty()) return emptyList()
    if (!sectioned) return listOf(CollectionGroup(heading = null, items = items))
    val groups = mutableListOf<CollectionGroup>()
    var key: String? = null
    var run = mutableListOf<CollectionItemDto>()
    for (item in items) {
        val itemKey = item.section?.takeIf { it.isNotBlank() }
        if (run.isNotEmpty() && itemKey != key) {
            groups += CollectionGroup(key ?: NO_SECTION, run)
            run = mutableListOf()
        }
        key = itemKey
        run += item
    }
    groups += CollectionGroup(key ?: NO_SECTION, run)
    return groups
}

private fun emptyText(
    detail: CollectionDetailDto,
    tab: CollectionTab,
    filtered: Boolean,
    closedName: String,
): String = when {
    filtered -> "Nothing matches these filters."
    tab == CollectionTab.Closed -> "Nothing $closedName yet."
    tab == CollectionTab.Open && detail.items.isNotEmpty() -> "All clear — everything here is $closedName."
    detail.collection.archived -> "This collection is empty."
    else -> "Nothing here yet. Add the first one below, or ask Jarvis in chat."
}

/**
 * The header's line: `3 open of 5 · updated 2 h ago`, or `5 items · updated …` with no
 * status, with `Archived · ` in front for an archived one.
 */
fun collectionSubtitle(header: CollectionHeaderDto, now: Instant = Instant.now()): String {
    val count = header.openCount?.let { "$it open of ${header.itemCount}" } ?: itemsText(header.itemCount)
    val ago = formatAgo(header.updatedAt, now).takeIf { it.isNotEmpty() }?.let { " · updated $it" }.orEmpty()
    return (if (header.archived) "Archived · " else "") + count + ago
}

/** One chip in the add bar's section picker. A null [key] is "None". */
data class AddSectionChoice(val key: String?, val label: String, val selected: Boolean)

/** The sections an item can be added to: those the collection's items use, in arrival order. */
fun addableSections(detail: CollectionDetailDto): List<String> =
    if (!detail.collection.schema.sections) {
        emptyList()
    } else {
        detail.items.mapNotNull { it.section?.takeIf(String::isNotBlank) }.distinct()
    }

/**
 * Which section a new item goes in, or null for none.
 *
 * What the reader chose wins ([NO_SECTION_KEY] being an explicit "None"); with no choice, the
 * section the list is filtered to is the natural default, since an item added there then shows
 * where it was added. **A choice lives only as long as the draft it was made for**: the caller
 * passes none once the draft is blank, so the next draft starts from the default again. **A choice for a section the collection no longer has resets to none**
 * rather than being sent: the agent would create the section, which is not what a stale chip
 * meant.
 */
fun resolveAddSection(sections: List<String>, chosen: String?, filterSection: String?): String? = when {
    chosen == NO_SECTION_KEY -> null
    chosen != null -> chosen.takeIf { it in sections }
    else -> filterSection?.takeIf { it in sections }
}

/** The picker's chips: every section, then "None", the [resolved] one selected. */
fun addSectionChoices(sections: List<String>, resolved: String?): List<AddSectionChoice> =
    sections.map { AddSectionChoice(it, it, selected = it == resolved) } +
        AddSectionChoice(null, "None", selected = resolved == null)

/**
 * Whether the picker row shows: where there are sections to pick from, and only while a draft
 * is being written. Deleting the text takes the row away with it.
 */
fun showAddSectionPicker(sections: List<String>, draftBlank: Boolean): Boolean =
    sections.isNotEmpty() && !draftBlank

/** The add bar is for a collection that can be added to: an archived one is read-only. */
fun showAddBar(detail: CollectionDetailDto): Boolean = !detail.collection.archived

/**
 * The header's counts without items the agent has deleted but the loaded answer still lists, so
 * the subtitle agrees with the rows and tabs until a fresh answer says it for itself.
 */
fun headerWithout(detail: CollectionDetailDto, gone: Set<Int>): CollectionHeaderDto {
    val header = detail.collection
    if (gone.isEmpty()) return header
    val removed = detail.items.filter { it.itemId in gone }
    if (removed.isEmpty()) return header
    return header.copy(
        itemCount = (header.itemCount - removed.size).coerceAtLeast(0),
        openCount = header.openCount?.let { (it - removed.count { item -> item.closed != true }).coerceAtLeast(0) },
    )
}
