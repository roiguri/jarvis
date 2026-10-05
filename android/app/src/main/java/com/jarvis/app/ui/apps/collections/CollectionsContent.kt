package com.jarvis.app.ui.apps.collections

import com.jarvis.app.data.apps.CollectionDetailDto
import com.jarvis.app.data.apps.CollectionHeaderDto
import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.ui.apps.formatAgo
import java.time.Instant

/** Which slice of a collection with a status is showing. [All] is the one with no tabs. */
enum class CollectionTab { All, Open, Closed }

/** One entry in the tag filter row. A null [tag] is "All". */
data class TagFilter(val tag: String?, val label: String, val selected: Boolean)

/** Consecutive items under one heading. A null [heading] is the one group of a collection with no sections. */
data class CollectionGroup(
    val heading: String?,
    val items: List<CollectionItemDto>,
)

/**
 * Everything the collection screen draws below its header, worked out from the answer and the
 * two choices the reader has made — which tab, which tag.
 *
 * [openLabel] and [closedLabel] are null together when there are no tabs. [tagFilters] is empty
 * when there is nothing to filter by; [emptyText] is null when there are rows to show.
 */
data class CollectionContent(
    val tab: CollectionTab,
    val openLabel: String?,
    val closedLabel: String?,
    val tagFilters: List<TagFilter>,
    val groups: List<CollectionGroup>,
    val emptyText: String?,
)

private const val NO_SECTION = "No section"

/** Tabs exist only where there is a status **and** something that can be closed to put in one. */
fun hasTabs(detail: CollectionDetailDto): Boolean =
    detail.collection.schema.status?.closed?.isNotEmpty() == true

/**
 * `Done` where exactly one state closes an item, `Closed` where several do — a tab named after
 * one state is clearer than a generic one, and a generic one is truer than naming one of many.
 */
fun closedLabel(detail: CollectionDetailDto): String {
    val closed = detail.collection.schema.status?.closed.orEmpty()
    return if (closed.size == 1) closed.single().replaceFirstChar { it.uppercase() } else "Closed"
}

/**
 * `Unread` where exactly one state is not closed, `Open` where there are several — the same
 * rule as [closedLabel], so the two tabs name themselves alike.
 */
fun openLabel(detail: CollectionDetailDto): String {
    val status = detail.collection.schema.status ?: return "Open"
    val open = status.states.filter { it !in status.closed }
    return if (open.size == 1) open.single().replaceFirstChar { it.uppercase() } else "Open"
}

fun buildContent(
    detail: CollectionDetailDto,
    requestedTab: CollectionTab,
    requestedTag: String?,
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
    val inTab = when (tab) {
        CollectionTab.All -> items
        CollectionTab.Open -> items.filter { it.closed != true }
        CollectionTab.Closed -> items.filter { it.closed == true }
    }

    val tagField = schema.fields.firstOrNull { it.type == "tags" }
    val tagFilters = if (tagField == null) {
        emptyList()
    } else {
        tagFilters(inTab, tagField.name, requestedTag)
    }
    val activeTag = requestedTag?.takeIf { tagField != null }

    val shown = if (activeTag == null || tagField == null) {
        inTab
    } else {
        inTab.filter { activeTag in tagsOf(it, tagField.name) }
    }

    val closedLabel = closedLabel(detail)
    return CollectionContent(
        tab = tab,
        openLabel = if (tabs) "${openLabel(detail)} · ${items.size - closedCount}" else null,
        closedLabel = if (tabs) "$closedLabel · $closedCount" else null,
        tagFilters = tagFilters,
        groups = groupItems(shown, sectioned = schema.sections),
        emptyText = if (shown.isEmpty()) {
            emptyText(detail, tab, activeTag, closedLabel.lowercase())
        } else {
            null
        },
    )
}

private fun tagsOf(item: CollectionItemDto, field: String): List<String> =
    (decodeFieldValue("tags", item.fields[field]) as? FieldValue.Tags)?.tags.orEmpty()

/**
 * "All", then the tags in the current tab by how many rows carry them, most first, ties
 * alphabetical. The active tag stays in the row even when this tab has none of it, so the
 * chip that is filtering never vanishes from under the reader's thumb.
 */
private fun tagFilters(inTab: List<CollectionItemDto>, field: String, active: String?): List<TagFilter> {
    val counts = mutableMapOf<String, Int>()
    inTab.forEach { item -> tagsOf(item, field).distinct().forEach { counts[it] = (counts[it] ?: 0) + 1 } }
    val ordered = counts.keys.sortedWith(compareBy({ -counts.getValue(it) }, { it }))
        .let { if (active != null && active !in it) listOf(active) + it else it }
    if (ordered.isEmpty()) return emptyList()
    return listOf(TagFilter(tag = null, label = "All", selected = active == null)) +
        ordered.map { TagFilter(tag = it, label = it, selected = it == active) }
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
    activeTag: String?,
    closedName: String,
): String = when {
    activeTag != null -> "Nothing tagged “$activeTag” here."
    tab == CollectionTab.Closed -> "Nothing $closedName yet."
    tab == CollectionTab.Open && detail.items.isNotEmpty() -> "All clear — everything here is $closedName."
    detail.collection.archived -> "This collection is empty."
    else -> "Nothing here yet. Ask Jarvis in chat to add the first one."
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
