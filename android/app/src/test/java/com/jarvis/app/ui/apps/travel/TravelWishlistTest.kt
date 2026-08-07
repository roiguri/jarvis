package com.jarvis.app.ui.apps.travel

import com.jarvis.app.data.apps.TravelWishlistGroupDto
import com.jarvis.app.data.apps.TravelWishlistItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Flattening, ordering and filtering — all three pure, because all three are decisions the
 * payload does not make for us and none of them needs a screen to be wrong on.
 */
class TravelWishlistTest {

    private var nextId = 0

    private fun item(title: String, notes: String? = null) = TravelWishlistItemDto(
        wishlistId = ++nextId,
        title = title,
        notes = notes,
    )

    private fun group(category: String, vararg titles: String) =
        TravelWishlistGroupDto(category = category, items = titles.map { item(it) })

    private fun titles(entries: List<TravelWishlistEntry>) = entries.map { it.item.title }

    // ---------------------------------------------------------------- flattenWishlist

    @Test
    fun `groups are flattened into one list ordered by title, not by group`() {
        val flat = flattenWishlist(
            listOf(
                group("sights", "Torre de Belem"),
                group("restaurant", "Ramiro", "A Cevicheria"),
            ),
        )
        assertEquals(listOf("A Cevicheria", "Ramiro", "Torre de Belem"), titles(flat))
    }

    @Test
    fun `each entry keeps the category of the group it came from`() {
        val flat = flattenWishlist(listOf(group("cafe", "Fabrica"), group("bar", "Pavilhao")))
        assertEquals("bar", flat.first { it.item.title == "Pavilhao" }.category)
        assertEquals("cafe", flat.first { it.item.title == "Fabrica" }.category)
    }

    @Test
    fun `ordering ignores case, so a lowercase title does not sort after every capital`() {
        val flat = flattenWishlist(listOf(group("bar", "Zulu", "aardvark", "Beta")))
        assertEquals(listOf("aardvark", "Beta", "Zulu"), titles(flat))
    }

    @Test
    fun `unsorted folds into other, since both mean the classifier could not place it`() {
        val flat = flattenWishlist(listOf(group("unsorted", "The tram 28 terminus")))
        assertEquals("other", flat.single().category)
    }

    @Test
    fun `a category the strip does not know folds to other rather than dropping the place`() {
        // The place is real; the classifier's opinion of it is not worth losing an entry over.
        val flat = flattenWishlist(listOf(group("speakeasy", "Somewhere")))
        assertEquals("other", flat.single().category)
        assertEquals(1, flat.size)
    }

    @Test
    fun `an empty payload flattens to an empty list rather than throwing`() {
        assertTrue(flattenWishlist(emptyList()).isEmpty())
        assertTrue(flattenWishlist(listOf(TravelWishlistGroupDto("restaurant"))).isEmpty())
    }

    // ---------------------------------------------------------------- wishlistFilters

    @Test
    fun `filters lead with All, counting every entry`() {
        val flat = flattenWishlist(listOf(group("restaurant", "A", "B"), group("cafe", "C")))
        val filters = wishlistFilters(flat)
        assertEquals(null, filters.first().category)
        assertEquals("All", filters.first().label)
        assertEquals(3, filters.first().count)
    }

    @Test
    fun `only categories actually present get a chip`() {
        val filters = wishlistFilters(flattenWishlist(listOf(group("cafe", "C"))))
        assertEquals(listOf(null, "cafe"), filters.map { it.category })
    }

    @Test
    fun `chips follow the design's category order, not the payload's and not the alphabet`() {
        val flat = flattenWishlist(
            listOf(group("transit", "T"), group("cafe", "C"), group("sights", "S")),
        )
        assertEquals(
            listOf(null, "cafe", "sights", "transit"),
            wishlistFilters(flat).map { it.category },
        )
    }

    @Test
    fun `each chip carries its own count`() {
        val flat = flattenWishlist(listOf(group("restaurant", "A", "B", "C"), group("bar", "D")))
        val counts = wishlistFilters(flat).associate { it.category to it.count }
        assertEquals(4, counts[null])
        assertEquals(3, counts["restaurant"])
        assertEquals(1, counts["bar"])
    }

    @Test
    fun `no entries means no strip at all, rather than a lone All chip over nothing`() {
        assertTrue(wishlistFilters(emptyList()).isEmpty())
    }

    // ---------------------------------------------------------------- filterWishlist

    @Test
    fun `All narrows nothing`() {
        val flat = flattenWishlist(listOf(group("restaurant", "A"), group("cafe", "B")))
        assertEquals(2, filterWishlist(flat, null).size)
    }

    @Test
    fun `a category keeps only its own entries, still in title order`() {
        val flat = flattenWishlist(listOf(group("restaurant", "Ramiro", "A Cevicheria"), group("cafe", "B")))
        assertEquals(listOf("A Cevicheria", "Ramiro"), titles(filterWishlist(flat, "restaurant")))
    }

    @Test
    fun `every chip the strip offers narrows to something, so there is no empty filter state`() {
        // The screen draws one empty state and it means "nothing saved at all". This is what
        // keeps that true: a chip only exists for a category that has entries.
        val flat = flattenWishlist(
            listOf(group("restaurant", "A"), group("unsorted", "B"), group("sights", "C")),
        )
        wishlistFilters(flat).forEach { filter ->
            assertTrue(
                "chip ${filter.label} narrowed to nothing",
                filterWishlist(flat, filter.category).isNotEmpty(),
            )
        }
    }
}
