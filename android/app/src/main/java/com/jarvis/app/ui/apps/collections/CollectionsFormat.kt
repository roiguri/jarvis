package com.jarvis.app.ui.apps.collections

import com.jarvis.app.data.apps.CollectionSummaryDto
import com.jarvis.app.ui.apps.formatAgo
import java.time.Instant

/**
 * The home list split into what is live and what is archived. Each side keeps the payload's
 * order: the agent sorts by name and the client never re-sorts it.
 */
data class CollectionsHome(
    val live: List<CollectionSummaryDto>,
    val archived: List<CollectionSummaryDto>,
) {
    /** Nothing to show at all, archived included — the one state with no list behind it. */
    val isEmpty: Boolean get() = live.isEmpty() && archived.isEmpty()
}

fun groupHome(collections: List<CollectionSummaryDto>): CollectionsHome {
    val (archived, live) = collections.partition { it.archived }
    return CollectionsHome(live = live, archived = archived)
}

/**
 * What the row says about how much is in the collection: the open count where the agent gave
 * one, else how many items it holds. A null [CollectionSummaryDto.openCount] is the contract's
 * one signal for "nothing to be open against", so this and [homeSubtitle] both key on it.
 */
fun countText(collection: CollectionSummaryDto): String {
    val open = collection.openCount
    return if (open != null) "$open open" else itemsText(collection.itemCount)
}

internal fun itemsText(count: Int): String = if (count == 1) "1 item" else "$count items"

/** `Updated 3 h ago`, or empty when the timestamp is missing or unreadable. */
fun updatedText(collection: CollectionSummaryDto, now: Instant = Instant.now()): String =
    formatAgo(collection.updatedAt, now).takeIf { it.isNotEmpty() }?.let { "Updated $it" }.orEmpty()

/**
 * The header's line under the app name, over live collections only.
 *
 * The open-items total sums the collections that report an open count and is drawn only when
 * some do; a home of plain lists has no such total, and "0 open items" would claim there is a
 * to-do count that is merely zero. A collection with a null count adds nothing to it, which
 * is the same call [countText] makes for its row.
 */
fun homeSubtitle(live: List<CollectionSummaryDto>): String {
    val collections = if (live.size == 1) "1 collection" else "${live.size} collections"
    val counts = live.mapNotNull { it.openCount }
    if (counts.isEmpty()) return collections
    val open = counts.sum()
    return "$collections · " + if (open == 1) "1 open item" else "$open open items"
}
