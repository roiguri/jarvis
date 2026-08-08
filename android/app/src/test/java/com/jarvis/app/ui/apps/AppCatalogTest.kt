package com.jarvis.app.ui.apps

import com.jarvis.app.data.apps.AppDto
import com.jarvis.app.data.apps.AppEntryDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The catalog ships one app, so every case beyond "the one app is on offer" is exercised
 * against a stand-in catalog. The classification is the part that has to keep working as
 * apps are added, and it is the part a one-entry catalog cannot show.
 */
class AppCatalogTest {

    private fun entry() = AppCatalogEntry(icon = 0, tagline = "", screen = {})

    private val catalog = linkedMapOf(
        "memory" to entry(),
        "lists" to entry(),
        "travel" to entry(),
    )

    private fun declared(vararg ns: String) = ns.map {
        AppDto(ns = it, name = it.replaceFirstChar(Char::uppercase), entries = listOf(GET))
    }

    private companion object {
        val GET = AppEntryDto(id = "list", method = "GET")
    }

    @Test
    fun `a declared app in the catalog is drawn`() {
        assertEquals(listOf("memory"), appTiles(declared("memory"), catalog).map { it.ns })
    }

    @Test
    fun `a catalogued app the agent did not declare is not drawn`() {
        val tiles = appTiles(declared("memory"), catalog)

        assertTrue("lists" !in tiles.map { it.ns })
        assertTrue("travel" !in tiles.map { it.ns })
    }

    @Test
    fun `a declared app the catalog does not know is not drawn at all`() {
        val tiles = appTiles(declared("memory", "fitness"), catalog)

        assertEquals(listOf("memory"), tiles.map { it.ns })
    }

    @Test
    fun `a tile is labelled with the name the agent declared`() {
        val declared = listOf(AppDto(ns = "memory", name = "Jarvis memory", entries = listOf(GET)))

        assertEquals("Jarvis memory", appTiles(declared, catalog).single { it.ns == "memory" }.label)
    }

    @Test
    fun `a blank declared name falls back to the namespace, never an unlabelled tile`() {
        val declared = listOf(AppDto(ns = "memory", name = "   ", entries = listOf(GET)))

        assertEquals("memory", appTiles(declared, catalog).single { it.ns == "memory" }.label)
    }

    @Test
    fun `tile order follows the catalog, not what the agent happened to declare`() {
        val tiles = appTiles(declared("travel", "memory"), catalog)

        assertEquals(listOf("memory", "travel"), tiles.map { it.ns })
    }

    @Test
    fun `nothing declared draws nothing, which is what the empty state stands in for`() {
        assertEquals(emptyList<String>(), appTiles(emptyList(), catalog).map { it.ns })
    }

    @Test
    fun `every shipped catalog entry carries an icon`() {
        assertEquals(setOf("memory", "travel", "fitness"), AppCatalog.entries.keys)
        // An entry with no icon is a half-registered app, which is the thing the one-entry
        // shape exists to make inexpressible — so it is asserted over the whole map rather
        // than app by app, and a new app inherits the check.
        assertTrue(AppCatalog.entries.values.all { it.icon != 0 })
    }
}
