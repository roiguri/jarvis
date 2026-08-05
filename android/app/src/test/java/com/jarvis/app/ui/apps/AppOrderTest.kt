package com.jarvis.app.ui.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * The arrangement logic, exercised with more apps than the catalog ships. This is the
 * only place the multi-app behaviour is covered at all: on a phone the grid currently
 * holds one tile, so dragging cannot demonstrate any of it.
 */
class AppOrderTest {

    private fun tile(ns: String) = AppTileModel(ns = ns, label = ns, icon = 0)

    private val catalogOrder = listOf(tile("memory"), tile("lists"), tile("travel"), tile("skills"))

    private fun nsOf(tiles: List<AppTileModel>) = tiles.map { it.ns }

    @Test
    fun `no saved order leaves the catalog's own order alone`() {
        assertEquals(catalogOrder, applySavedOrder(catalogOrder, emptyList()))
    }

    @Test
    fun `a saved order is honoured`() {
        val saved = listOf("skills", "memory", "travel", "lists")

        assertEquals(saved, nsOf(applySavedOrder(catalogOrder, saved)))
    }

    @Test
    fun `an app the owner never arranged is appended, not slotted in`() {
        // "travel" and "skills" are absent from the saved order: a newer build added them.
        val saved = listOf("lists", "memory")

        assertEquals(
            listOf("lists", "memory", "travel", "skills"),
            nsOf(applySavedOrder(catalogOrder, saved)),
        )
    }

    @Test
    fun `an app that is no longer catalogued is forgotten and leaves no gap`() {
        val saved = listOf("skills", "gone", "memory", "alsogone", "lists", "travel")

        assertEquals(
            listOf("skills", "memory", "lists", "travel"),
            nsOf(applySavedOrder(catalogOrder, saved)),
        )
    }

    @Test
    fun `a saved order naming nothing that exists falls back to catalog order`() {
        assertEquals(catalogOrder, applySavedOrder(catalogOrder, listOf("nope", "alsonope")))
    }

    @Test
    fun `moving a tile forward shuffles the ones it passes back`() {
        assertEquals(listOf("b", "c", "a", "d"), moveItem(listOf("a", "b", "c", "d"), 0, 2))
    }

    @Test
    fun `moving a tile backward shuffles the ones it passes forward`() {
        assertEquals(listOf("a", "d", "b", "c"), moveItem(listOf("a", "b", "c", "d"), 3, 1))
    }

    @Test
    fun `moving a tile onto itself changes nothing`() {
        val items = listOf("a", "b", "c")

        assertSame(items, moveItem(items, 1, 1))
    }

    @Test
    fun `an out-of-range move is ignored rather than throwing`() {
        val items = listOf("a", "b", "c")

        // A drag hit-tests against positions that move under the finger, so being asked
        // for a slot that no longer exists is ordinary, not a bug to crash on.
        assertSame(items, moveItem(items, 0, 9))
        assertSame(items, moveItem(items, -1, 1))
        assertSame(items, moveItem(items, 5, 0))
    }

    @Test
    fun `a move survives being replayed through applySavedOrder`() {
        val moved = moveItem(catalogOrder, 0, 3)
        val saved = nsOf(moved)

        assertEquals(listOf("lists", "travel", "skills", "memory"), saved)
        assertEquals(saved, nsOf(applySavedOrder(catalogOrder, saved)))
    }
}
