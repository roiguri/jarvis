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

    private fun entry(label: String) = AppCatalogEntry(
        icon = 0,
        fallbackLabel = label,
        screen = {},
    )

    private val catalog = linkedMapOf(
        "memory" to entry("Memory"),
        "lists" to entry("Lists"),
        "travel" to entry("Travel"),
    )

    private fun declared(vararg ns: String) = ns.map {
        AppDto(ns = it, name = it.replaceFirstChar(Char::uppercase), entries = listOf(GET))
    }

    private companion object {
        val GET = AppEntryDto(id = "list", method = "GET")
    }

    @Test
    fun `a declared app in the catalog is available`() {
        val tiles = appTiles(declared("memory"), catalog)

        assertEquals(true, tiles.single { it.ns == "memory" }.available)
    }

    @Test
    fun `a catalogued app the agent did not declare is drawn unavailable`() {
        val tiles = appTiles(declared("memory"), catalog)

        assertEquals(listOf("lists", "travel"), tiles.filterNot { it.available }.map { it.ns })
    }

    @Test
    fun `a declared app the catalog does not know is not drawn at all`() {
        val tiles = appTiles(declared("memory", "fitness"), catalog)

        assertTrue("fitness" !in tiles.map { it.ns })
        assertEquals(catalog.keys.toList(), tiles.map { it.ns })
    }

    @Test
    fun `an available tile is labelled with the name the agent declared`() {
        val declared = listOf(AppDto(ns = "memory", name = "Jarvis memory", entries = listOf(GET)))

        assertEquals("Jarvis memory", appTiles(declared, catalog).single { it.ns == "memory" }.label)
    }

    @Test
    fun `an unavailable tile falls back to the catalog's own label`() {
        assertEquals("Lists", appTiles(emptyList(), catalog).single { it.ns == "lists" }.label)
    }

    @Test
    fun `a blank declared name falls back rather than drawing an unlabelled tile`() {
        val declared = listOf(AppDto(ns = "memory", name = "   ", entries = listOf(GET)))

        assertEquals("Memory", appTiles(declared, catalog).single { it.ns == "memory" }.label)
    }

    @Test
    fun `tile order follows the catalog, not what the agent happened to declare`() {
        val tiles = appTiles(declared("travel", "memory"), catalog)

        assertEquals(listOf("memory", "lists", "travel"), tiles.map { it.ns })
    }

    @Test
    fun `nothing declared leaves every catalogued app unavailable`() {
        val tiles = appTiles(emptyList(), catalog)

        assertEquals(3, tiles.size)
        assertTrue(tiles.none { it.available })
    }

    @Test
    fun `the shipped catalog registers memory with an icon and a screen`() {
        val memory = AppCatalog.entries.getValue("memory")

        assertEquals(setOf("memory"), AppCatalog.entries.keys)
        assertTrue(memory.icon != 0)
        assertEquals("Memory", memory.fallbackLabel)
    }
}
