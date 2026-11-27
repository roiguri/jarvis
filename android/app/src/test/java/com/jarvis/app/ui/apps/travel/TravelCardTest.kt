package com.jarvis.app.ui.apps.travel

import com.jarvis.app.data.apps.TravelItemDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The detail line's content, which is the whole of what `item_type` decides on a card.
 *
 * Off-device on purpose: the interesting part is a `when` over four strings, and the two things
 * that could go wrong — a transit leg drawing an address it has no place for, a note drawing
 * either — are decidable without a screen.
 */
class TravelCardTest {

    private companion object {
        const val ADDRESS = "Av. Alm. Reis 1 H, Lisboa"
    }

    @Test
    fun `a place draws its address`() {
        assertEquals(
            TravelCardDetail.Address(ADDRESS),
            cardDetail("place", ADDRESS, fromLocation = null, toLocation = null),
        )
    }

    @Test
    fun `a transit leg draws its two ends instead of an address`() {
        assertEquals(
            TravelCardDetail.Route("Tel Aviv", "Lisbon"),
            cardDetail(TravelItemDto.TYPE_TRANSIT, null, "Tel Aviv", "Lisbon"),
        )
    }

    @Test
    fun `a transit leg ignores an address even if one somehow arrives`() {
        // place is null on a transit leg by design agent-side, so this asserts the card's own
        // rule rather than the payload's -- a leg draws its route, never a street.
        assertEquals(
            TravelCardDetail.Route("Tel Aviv", "Lisbon"),
            cardDetail(TravelItemDto.TYPE_TRANSIT, ADDRESS, "Tel Aviv", "Lisbon"),
        )
    }

    @Test
    fun `a half route keeps the end it has, so nothing we were sent is thrown away`() {
        assertEquals(
            TravelCardDetail.Route("Cascais", null),
            cardDetail(TravelItemDto.TYPE_TRANSIT, null, "Cascais", null),
        )
        assertEquals(
            TravelCardDetail.Route(null, "Cascais"),
            cardDetail(TravelItemDto.TYPE_TRANSIT, null, null, "Cascais"),
        )
    }

    @Test
    fun `a transit leg with neither end draws no line rather than an empty one`() {
        assertNull(cardDetail(TravelItemDto.TYPE_TRANSIT, null, null, null))
    }

    @Test
    fun `a note draws no detail line at all`() {
        assertNull(cardDetail(TravelItemDto.TYPE_NOTE, null, null, null))
    }

    @Test
    fun `a note draws no address even if one somehow arrives`() {
        // The rule this file states, rather than one inherited from place always being null.
        assertNull(cardDetail(TravelItemDto.TYPE_NOTE, ADDRESS, null, null))
    }

    @Test
    fun `a place with no address draws no line`() {
        assertNull(cardDetail("place", null, fromLocation = null, toLocation = null))
    }

    @Test
    fun `a lodging row draws its address like any other place`() {
        // It reaches this card through the day's frame, not the timeline, but the card is the
        // same one and must not need to know which array it came from.
        assertEquals(
            TravelCardDetail.Address(ADDRESS),
            cardDetail(TravelItemDto.TYPE_LODGING, ADDRESS, null, null),
        )
    }
}
