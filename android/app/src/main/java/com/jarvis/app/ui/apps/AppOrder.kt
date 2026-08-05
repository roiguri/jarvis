package com.jarvis.app.ui.apps

/**
 * Arranges the grid's tiles into the order the owner saved.
 *
 * The saved order and the tiles being drawn are allowed to disagree, and each way of
 * disagreeing has one answer:
 * - **saved and still present** → drawn where the owner put it.
 * - **present but not saved** — a build that registers a new app — → **appended**, after
 *   everything the owner placed. Slotting it into its catalog position instead would push
 *   their tiles sideways to make room, which is the thing arranging them was meant to stop.
 * - **saved but no longer present** — a build that drops an app — → forgotten. It cannot
 *   leave a gap because the result is built by walking what exists, not by indexing into
 *   a list of remembered places.
 *
 * Nothing here reacts to an app being *unavailable*. Availability changes what a tile
 * looks like, never whether it is drawn, so an agent going away cannot move anything.
 */
fun applySavedOrder(
    tiles: List<AppTileModel>,
    savedOrder: List<String>,
): List<AppTileModel> {
    if (savedOrder.isEmpty()) return tiles
    val byNs = tiles.associateBy { it.ns }
    val placed = savedOrder.mapNotNull(byNs::get)
    val placedNs = placed.mapTo(mutableSetOf()) { it.ns }
    return placed + tiles.filterNot { it.ns in placedNs }
}

/**
 * Moves one tile to another index, shuffling the rest along.
 *
 * Out-of-range indices return the list untouched: a drag is driven by hit-testing against
 * positions that move while the finger is down, so asking for a slot that no longer exists
 * is a normal event, not a programming error to crash on.
 */
fun <T> moveItem(items: List<T>, from: Int, to: Int): List<T> {
    if (from !in items.indices || to !in items.indices || from == to) return items
    return items.toMutableList().apply { add(to, removeAt(from)) }
}
