package com.jarvis.app.ui.apps.memory

import com.jarvis.app.data.apps.MemoryEntryDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pinned/listed split and the sort — the two rules the memory screen reads from. */
class MemoryModelsTest {

    private fun file(name: String, size: Long = 10, modified: String? = null) =
        MemoryEntryDto(name = name, kind = "file", size = size, modified = modified)

    private fun dir(name: String) = MemoryEntryDto(name = name, kind = "dir")

    private val root = listOf(
        dir("heartbeat"),
        file("USER.md"),
        file("SOUL.md"),
        dir("daily"),
        file("MEMORY.md"),
    )

    private fun rows(entries: List<MemoryEntryDto>, atRoot: Boolean = true): List<MemoryRow> =
        rowsFrom(entries, pinnedFrom(entries, atRoot)) { "meta" }

    @Test
    fun `a labelled file present in the listing is pinned`() {
        assertEquals(
            listOf("MEMORY.md", "SOUL.md"),
            pinnedFrom(root, atRoot = true).map { it.name },
        )
    }

    @Test
    fun `pins follow the catalog's order, not the listing's`() {
        // The listing has SOUL before MEMORY; the pinned row must not inherit that.
        val pinned = pinnedFrom(root, atRoot = true)

        assertEquals(listOf("MEMORY.md", "SOUL.md"), pinned.map { it.name })
        assertEquals("Knowledge Base", pinned.first().label)
    }

    @Test
    fun `a labelled file the agent did not list gets no card`() {
        val pinned = pinnedFrom(listOf(file("USER.md")), atRoot = true)

        assertTrue(pinned.isEmpty())
    }

    @Test
    fun `a directory sharing a pinned name is never pinned`() {
        val pinned = pinnedFrom(listOf(dir("MEMORY.md")), atRoot = true)

        assertTrue(pinned.isEmpty())
    }

    @Test
    fun `nothing is pinned below the root`() {
        assertTrue(pinnedFrom(root, atRoot = false).isEmpty())
    }

    @Test
    fun `a pinned file is not repeated in the listing`() {
        val names = rows(root).map { it.name }

        assertTrue("MEMORY.md" !in names)
        assertTrue("SOUL.md" !in names)
        assertTrue("USER.md" in names)
    }

    @Test
    fun `the same filename deeper in the tree still lists, because it is another file`() {
        val inner = listOf(file("MEMORY.md"), file("notes.md"))

        assertEquals(listOf("MEMORY.md", "notes.md"), rows(inner, atRoot = false).map { it.name })
    }

    @Test
    fun `directories come first, then files, each alphabetical`() {
        assertEquals(
            listOf("daily", "heartbeat", "USER.md"),
            rows(root).map { it.name },
        )
    }

    @Test
    fun `sorting ignores case, so a lowercase name does not sink below the others`() {
        val entries = listOf(file("zebra.md"), file("Apple.md"), file("mango.md"))

        assertEquals(
            listOf("Apple.md", "mango.md", "zebra.md"),
            rows(entries, atRoot = false).map { it.name },
        )
    }

    @Test
    fun `a directory row carries no meta, because the agent sends no count`() {
        val row = rows(root).first { it.isDirectory }

        assertEquals("", row.meta)
    }

    @Test
    fun `an empty listing yields no pins and no rows`() {
        assertEquals(emptyList<PinnedFile>(), pinnedFrom(emptyList(), atRoot = true))
        assertEquals(emptyList<MemoryRow>(), rows(emptyList()))
    }
}
