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

    private fun item(title: String, notes: String? = null, city: String? = null) =
        TravelWishlistItemDto(
            wishlistId = ++nextId,
            title = title,
            city = city,
            notes = notes,
        )

    private fun group(category: String, vararg titles: String) =
        TravelWishlistGroupDto(category = category, items = titles.map { item(it) })

    /** A group whose items each carry a city — `title to city`, null for a placeless save. */
    private fun cityGroup(category: String, vararg entries: Pair<String, String?>) =
        TravelWishlistGroupDto(
            category = category,
            items = entries.map { (title, city) -> item(title, city = city) },
        )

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

    // ---------------------------------------------------------------- wishlistBuckets

    @Test
    fun `one city and nothing else draws no rail — All would equal that city`() {
        val flat = flattenWishlist(
            listOf(cityGroup("restaurant", "Ramiro" to "Lisboa", "Belcanto" to "Lisboa")),
        )
        assertTrue(wishlistBuckets(flat).isEmpty())
    }

    @Test
    fun `no city anywhere draws no rail either, which is the ordinary single-city trip`() {
        val flat = flattenWishlist(listOf(group("restaurant", "Ramiro", "Belcanto")))
        assertTrue(wishlistBuckets(flat).isEmpty())
    }

    @Test
    fun `one city beside placeless saves does draw a rail — three different lists`() {
        // Counting cities alone would hide this and leave the placeless saves unreachable.
        val flat = flattenWishlist(
            listOf(
                cityGroup("restaurant", "Ramiro" to "Lisboa", "Belcanto" to "Lisboa"),
                cityGroup("bar", "One proper negroni" to null),
            ),
        )
        val buckets = wishlistBuckets(flat)
        assertEquals(listOf("All", "Lisboa", "Anywhere"), buckets.map { it.label })
        assertEquals(3, filterByBucket(flat, buckets[0]).size)
        assertEquals(2, filterByBucket(flat, buckets[1]).size)
        assertEquals(1, filterByBucket(flat, buckets[2]).size)
    }

    @Test
    fun `placeless saves alone draw no rail — All would equal Anywhere`() {
        val flat = flattenWishlist(listOf(group("bar", "One proper negroni", "A record shop")))
        assertTrue(wishlistBuckets(flat).isEmpty())
    }

    @Test
    fun `every tail tab the rail offers narrows to fewer than All, so none is inert`() {
        val flat = flattenWishlist(
            listOf(
                cityGroup("sights", "Belem" to "Lisboa", "Clerigos" to "Porto"),
                cityGroup("bar", "One proper negroni" to null),
            ),
        )
        val buckets = wishlistBuckets(flat)
        val all = filterByBucket(flat, buckets.first()).size
        buckets.drop(1).forEach { bucket ->
            assertTrue(
                "tab ${bucket.label} did not narrow",
                filterByBucket(flat, bucket).size in 1 until all,
            )
        }
    }

    @Test
    fun `two cities draw a rail led by All, alphabetically and case-insensitively`() {
        val flat = flattenWishlist(
            listOf(cityGroup("sights", "Clerigos" to "porto", "Belem" to "Lisboa")),
        )
        assertEquals(listOf("All", "Lisboa", "porto"), wishlistBuckets(flat).map { it.label })
    }

    @Test
    fun `a placeless save puts Anywhere at the tail, never ahead of the cities`() {
        val flat = flattenWishlist(
            listOf(
                cityGroup("bar", "One proper negroni" to null),
                cityGroup("sights", "Clerigos" to "Porto", "Belem" to "Lisboa"),
            ),
        )
        assertEquals(
            listOf("All", "Lisboa", "Porto", "Anywhere"),
            wishlistBuckets(flat).map { it.label },
        )
    }

    @Test
    fun `no placeless save means no Anywhere tab — it never shows up empty`() {
        val flat = flattenWishlist(
            listOf(cityGroup("sights", "Clerigos" to "Porto", "Belem" to "Lisboa")),
        )
        assertEquals(listOf("All", "Lisboa", "Porto"), wishlistBuckets(flat).map { it.label })
    }

    @Test
    fun `Anywhere holds exactly the saves with no city`() {
        val flat = flattenWishlist(
            listOf(
                cityGroup("bar", "One proper negroni" to null, "A record shop" to null),
                cityGroup("sights", "Belem" to "Lisboa", "Clerigos" to "Porto"),
            ),
        )
        val anywhere = filterByBucket(flat, TravelWishlistBucket.Placeless)
        assertEquals(listOf("A record shop", "One proper negroni"), titles(anywhere))
    }

    @Test
    fun `All holds every save, the ones with no city included`() {
        val flat = flattenWishlist(
            listOf(
                cityGroup("bar", "One proper negroni" to null),
                cityGroup("sights", "Clerigos" to "Porto", "Belem" to "Lisboa"),
            ),
        )
        val all = filterByBucket(flat, wishlistBuckets(flat).first())
        assertEquals(listOf("Belem", "Clerigos", "One proper negroni"), titles(all))
    }

    @Test
    fun `two spellings of one city are two tabs — the client folds nothing`() {
        // The value is the owner's override where set and Google's locality otherwise, so
        // equivalence is theirs to declare. Guessing it here is what this asserts we do not do.
        val flat = flattenWishlist(
            listOf(cityGroup("sights", "Belem" to "Lisboa", "Alfama" to "Lisbon")),
        )
        assertEquals(listOf("All", "Lisboa", "Lisbon"), wishlistBuckets(flat).map { it.label })
    }

    // ---------------------------------------------------------------- filterByBucket

    @Test
    fun `a city tab holds its own saves and nothing placeless`() {
        val flat = flattenWishlist(
            listOf(
                cityGroup("sights", "Belem" to "Lisboa", "Clerigos" to "Porto"),
                cityGroup("bar", "One proper negroni" to null),
            ),
        )
        val buckets = wishlistBuckets(flat)
        assertEquals(listOf("Belem"), titles(filterByBucket(flat, buckets[1])))
        assertEquals(listOf("Clerigos"), titles(filterByBucket(flat, buckets[2])))
    }

    @Test
    fun `no bucket at all narrows nothing, which is the trip with no rail`() {
        val flat = flattenWishlist(listOf(group("restaurant", "Ramiro", "Belcanto")))
        assertEquals(titles(flat), titles(filterByBucket(flat, null)))
    }

    @Test
    fun `the chips are counted within the open city, never across the whole list`() {
        val flat = flattenWishlist(
            listOf(
                cityGroup("sights", "Belem" to "Lisboa", "Alfama" to "Lisboa", "Clerigos" to "Porto"),
            ),
        )
        val lisboa = filterByBucket(flat, TravelWishlistBucket.City("Lisboa"))
        val sights = wishlistFilters(lisboa).single { it.category == "sights" }
        assertEquals(2, sights.count)
    }

    // ------------------------------------------------ categoryIndexAfterBucketChange

    @Test
    fun `a category the new city also has survives the switch, at its own index there`() {
        val porto = flattenWishlist(
            listOf(cityGroup("bar", "A Nova" to "Porto"), cityGroup("sights", "Clerigos" to "Porto")),
        )
        val filters = wishlistFilters(porto)
        // All, then bar, then sights — CATEGORY_ORDER, not alphabetical.
        assertEquals(listOf(null, "bar", "sights"), filters.map { it.category })
        assertEquals(2, categoryIndexAfterBucketChange(filters, "sights"))
    }

    @Test
    fun `a category the new city lacks falls back to All rather than showing an empty list`() {
        val porto = flattenWishlist(listOf(cityGroup("bar", "A Nova" to "Porto")))
        val filters = wishlistFilters(porto)
        assertEquals(0, categoryIndexAfterBucketChange(filters, "sights"))
        assertEquals(null, filters[0].category)
    }

    @Test
    fun `All stays All across a switch rather than being re-resolved to something`() {
        val porto = flattenWishlist(listOf(cityGroup("bar", "A Nova" to "Porto")))
        assertEquals(0, categoryIndexAfterBucketChange(wishlistFilters(porto), null))
    }
}
