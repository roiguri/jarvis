package com.jarvis.app.ui.apps.collections

import com.jarvis.app.data.apps.CollectionSummaryDto
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class CollectionsFormatTest {

    private val now: Instant = Instant.parse("2026-10-05T12:00:00Z")

    private fun summary(
        id: Int = 1,
        name: String = "Shopping",
        archived: Boolean = false,
        openCount: Int? = 2,
        itemCount: Int = 5,
        updatedAt: String? = "2026-10-05T09:00:00Z",
    ) = CollectionSummaryDto(id, name, archived, openCount, itemCount, updatedAt)

    private fun plain(id: Int) = summary(id, openCount = null)

    @Test
    fun `a collection with a status counts what is open`() {
        assertEquals("2 open", countText(summary(openCount = 2)))
        assertEquals("0 open", countText(summary(openCount = 0, itemCount = 3)))
    }

    @Test
    fun `a collection with no status counts its items, singular at one`() {
        assertEquals("4 items", countText(plain(1).copy(itemCount = 4)))
        assertEquals("1 item", countText(plain(1).copy(itemCount = 1)))
        assertEquals("0 items", countText(plain(1).copy(itemCount = 0)))
    }

    @Test
    fun `a status with no count falls back to items rather than inventing an open figure`() {
        assertEquals("5 items", countText(summary(openCount = null, itemCount = 5)))
    }

    @Test
    fun `updated reads relative to now, and is empty when the time is unreadable`() {
        assertEquals("Updated 3 h ago", updatedText(summary(), now))
        assertEquals("", updatedText(summary(updatedAt = "someday"), now))
        assertEquals("", updatedText(summary(updatedAt = null), now))
    }

    @Test
    fun `the subtitle counts live collections and the open items among them`() {
        val live = listOf(summary(1, openCount = 3), summary(2, openCount = 2), plain(3))

        assertEquals("3 collections · 5 open items", homeSubtitle(live))
    }

    @Test
    fun `the subtitle is singular at one collection and one open item`() {
        assertEquals("1 collection · 1 open item", homeSubtitle(listOf(summary(openCount = 1))))
    }

    @Test
    fun `with no status anywhere the subtitle gives no open total`() {
        assertEquals("2 collections", homeSubtitle(listOf(plain(1), plain(2))))
        assertEquals("1 collection", homeSubtitle(listOf(plain(1))))
    }

    @Test
    fun `a null open count adds nothing to the total and its row falls back to items`() {
        val unknown = summary(2, openCount = null, itemCount = 7)

        assertEquals("7 items", countText(unknown))
        assertEquals("2 collections · 3 open items", homeSubtitle(listOf(summary(1, openCount = 3), unknown)))
        assertEquals("1 collection", homeSubtitle(listOf(unknown)))
    }

    @Test
    fun `a status that has nothing open still says so`() {
        assertEquals("1 collection · 0 open items", homeSubtitle(listOf(summary(openCount = 0))))
    }

    @Test
    fun `archived collections are split off and never counted`() {
        val home = groupHome(
            listOf(
                summary(1, "A", openCount = 1),
                summary(2, "B", archived = true, openCount = 9),
                summary(3, "C", openCount = 1),
            ),
        )

        assertEquals(listOf("A", "C"), home.live.map { it.name })
        assertEquals(listOf("B"), home.archived.map { it.name })
        assertEquals("2 collections · 2 open items", homeSubtitle(home.live))
    }

    @Test
    fun `arrival order is kept on both sides, never re-sorted`() {
        val home = groupHome(
            listOf(
                summary(1, "Zeta"),
                summary(2, "Alpha", archived = true),
                summary(3, "Mid"),
                summary(4, "Beta", archived = true),
                summary(5, "Alpha"),
            ),
        )

        assertEquals(listOf("Zeta", "Mid", "Alpha"), home.live.map { it.name })
        assertEquals(listOf("Alpha", "Beta"), home.archived.map { it.name })
    }

    @Test
    fun `only an empty payload is empty, and archived-only is not`() {
        assertEquals(true, groupHome(emptyList()).isEmpty)
        assertEquals(false, groupHome(listOf(summary(archived = true))).isEmpty)
        assertEquals(false, groupHome(listOf(summary())).isEmpty)
    }
}
