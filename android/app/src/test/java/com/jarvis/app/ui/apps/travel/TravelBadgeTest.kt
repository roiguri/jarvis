package com.jarvis.app.ui.apps.travel

import com.jarvis.app.data.apps.TravelItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TravelBadgeTest {

    // ---------------------------------------------------------------- resolveBadge

    @Test
    fun `a place's own category wins over its item type`() {
        assertEquals("restaurant", resolveBadge(itemType = "place", category = "restaurant"))
    }

    @Test
    fun `an unclassified transit item falls back to its item type`() {
        assertEquals("transit", resolveBadge(itemType = "transit", category = null))
    }

    @Test
    fun `an unclassified lodging item falls back to its item type`() {
        assertEquals("lodging", resolveBadge(itemType = "lodging", category = null))
    }

    @Test
    fun `an unclassified place reads as other, since no reader can tell them apart`() {
        // "Looked and gave up" and "never looked" are the same news to whoever is reading the
        // row, and the payload cannot distinguish them either.
        assertEquals("other", resolveBadge(itemType = "place", category = null))
    }

    @Test
    fun `a note draws no badge, because it is not a place and has no kind`() {
        assertNull(resolveBadge(itemType = "note", category = null))
    }

    // ---------------------------------------------------------------- categoryGlyph

    @Test
    fun `every one of the eleven categories resolves to a glyph`() {
        val categories = listOf(
            "restaurant", "cafe", "dessert", "bar", "market",
            "sights", "outdoors", "shopping", "transit", "lodging", "other",
        )
        categories.forEach { category ->
            assertEquals("$category should resolve", true, categoryGlyph(category) != null)
        }
    }

    @Test
    fun `an unrecognised category draws nothing rather than falling back to a guess`() {
        // Unlike the mock's own lookup, which silently resolves an unknown value to transit.
        assertNull(categoryGlyph("submarine"))
    }

    @Test
    fun `a null badge draws nothing`() {
        assertNull(categoryGlyph(null))
    }

    @Test
    fun `the five food-and-drink categories share one colour family`() {
        val food = listOf("restaurant", "cafe", "dessert", "bar", "market")
        food.forEach { assertEquals(TravelCategoryFamily.FOOD, categoryGlyph(it)?.family) }
    }

    @Test
    fun `sights and shopping share the purple family`() {
        assertEquals(TravelCategoryFamily.SIGHTS, categoryGlyph("sights")?.family)
        assertEquals(TravelCategoryFamily.SIGHTS, categoryGlyph("shopping")?.family)
    }

    @Test
    fun `outdoors and transit each keep their own already-existing token`() {
        assertEquals(TravelCategoryFamily.OUTDOORS, categoryGlyph("outdoors")?.family)
        assertEquals(TravelCategoryFamily.TRANSIT, categoryGlyph("transit")?.family)
    }

    @Test
    fun `other and lodging carry no colour family`() {
        assertEquals(TravelCategoryFamily.NEUTRAL, categoryGlyph("other")?.family)
        assertEquals(TravelCategoryFamily.NEUTRAL, categoryGlyph("lodging")?.family)
    }

    // ---------------------------------------------------------------- timeColumnContent

    @Test
    fun `a single role with no end time shows only its start`() {
        val content = timeColumnContent(TravelItemDto.ROLE_SINGLE, startTime = "20:00", endTime = null,
            startDate = "2027-05-02", endDate = null)
        assertEquals("20:00", content?.primary)
        assertNull(content?.secondary)
    }

    @Test
    fun `a single role that runs to an end time shows the range, not just the start`() {
        // Dropping the end made every timed item look momentary: a museum booked 10:00-12:30
        // read the same as a dinner reservation, and the payload knew the difference.
        val content = timeColumnContent(TravelItemDto.ROLE_SINGLE, startTime = "10:00", endTime = "12:30",
            startDate = "2027-05-02", endDate = null)
        assertEquals("10:00", content?.primary)
        assertEquals("12:30", content?.secondary)
        // No day-offset mark: both ends are on this day, which is what `single` means.
        assertNull(content?.secondaryMark)
    }

    @Test
    fun `an end role shows its arrival as primary and its departure before it, marked -1`() {
        val content = timeColumnContent(TravelItemDto.ROLE_END, startTime = "22:40", endTime = "06:10",
            startDate = "2027-05-01", endDate = "2027-05-02")
        assertEquals("06:10", content?.primary)
        assertEquals("22:40", content?.secondary)
        assertEquals("−1", content?.secondaryMark)
        assertEquals(true, content?.secondaryBeforePrimary)
    }

    @Test
    fun `a start role shows its departure as primary and its arrival after it, marked +1`() {
        val content = timeColumnContent(TravelItemDto.ROLE_START, startTime = "22:40", endTime = "06:10",
            startDate = "2027-05-01", endDate = "2027-05-02")
        assertEquals("22:40", content?.primary)
        assertEquals("06:10", content?.secondary)
        assertEquals("+1", content?.secondaryMark)
        assertEquals(false, content?.secondaryBeforePrimary)
    }

    @Test
    fun `a start role with no known arrival shows no secondary line at all`() {
        val content = timeColumnContent(TravelItemDto.ROLE_START, startTime = "16:00", endTime = null,
            startDate = "2027-05-01", endDate = "2027-05-02")
        assertEquals("16:00", content?.primary)
        assertNull(content?.secondary)
    }

    @Test
    fun `the day-offset mark counts the actual days, not always one`() {
        // Regression: the mark was hardcoded to ±1, so a leg landing two days out claimed its
        // arrival was tomorrow. It was uncomputable until the DTO carried dates — now it is not.
        val departing = timeColumnContent(
            TravelItemDto.ROLE_START, startTime = "22:40", endTime = "06:10",
            startDate = "2027-05-01", endDate = "2027-05-03",
        )
        assertEquals("+2", departing?.secondaryMark)

        val arriving = timeColumnContent(
            TravelItemDto.ROLE_END, startTime = "22:40", endTime = "06:10",
            startDate = "2027-05-01", endDate = "2027-05-03",
        )
        assertEquals("−2", arriving?.secondaryMark)
    }

    @Test
    fun `a crossing item with no end date still marks the next day rather than none`() {
        // A start or end role means it spans days by construction, so an absent end date is a
        // payload disagreeing with itself. "+0" would read as a mark where the point is a
        // difference, so one day is the least wrong thing to say.
        val content = timeColumnContent(
            TravelItemDto.ROLE_START, startTime = "22:40", endTime = "06:10",
            startDate = "2027-05-01", endDate = null,
        )
        assertEquals("+1", content?.secondaryMark)
    }

    @Test
    fun `continuation has no moment and is answered with no content rather than a gap`() {
        assertNull(timeColumnContent(TravelItemDto.ROLE_CONTINUATION, startTime = "09:00", endTime = null,
            startDate = "2027-05-01", endDate = "2027-05-03"))
    }

    // ---------------------------------------------------------------- cardEdgeForRole

    @Test
    fun `an arrival's card continues above the day it is read on`() {
        assertEquals(TravelCardEdge.CONTINUES_ABOVE, cardEdgeForRole(TravelItemDto.ROLE_END))
    }

    @Test
    fun `a departure's card continues below the day it is read on`() {
        assertEquals(TravelCardEdge.CONTINUES_BELOW, cardEdgeForRole(TravelItemDto.ROLE_START))
    }

    @Test
    fun `an item that begins and ends inside the day is a whole card`() {
        assertEquals(TravelCardEdge.WHOLE, cardEdgeForRole(TravelItemDto.ROLE_SINGLE))
    }

    @Test
    fun `the roles that never take a slot ask for no open edge either`() {
        // Neither reaches the timeline — they are the day's frame — so the answer that keeps
        // the card whole is the only one that could be right if one ever did. "stay" is spelt
        // out because nothing on this side reads it yet, so it has no constant to name.
        assertEquals(TravelCardEdge.WHOLE, cardEdgeForRole(TravelItemDto.ROLE_CONTINUATION))
        assertEquals(TravelCardEdge.WHOLE, cardEdgeForRole("stay"))
    }
}
