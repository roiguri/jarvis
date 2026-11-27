package com.jarvis.app.ui.apps.travel

import com.jarvis.app.data.apps.TravelTagDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Which tag's description is showing — the only part of the chip row that can be wrong without
 * being visible, since the chips themselves are the payload's list drawn in order.
 *
 * Off-device on purpose: a selection is an `entry_id`, and every case worth checking is about what
 * that id no longer means.
 */
class TravelDayTagsTest {

    private val slow = TravelTagDto(entryId = 70, title = "Slow day", notes = "Maya lands 21:00.")
    private val cash = TravelTagDto(entryId = 71, title = "Cash only", notes = null)
    private val rain = TravelTagDto(entryId = 72, title = "Rain from 16:00", notes = "Drop Odaiba.")
    private val tags = listOf(slow, cash, rain)

    @Test
    fun `the selected tag is the one that opens`() {
        assertEquals(slow, openTag(tags, 70))
        assertEquals(rain, openTag(tags, 72))
    }

    @Test
    fun `nothing selected opens nothing`() {
        assertNull(openTag(tags, null))
    }

    @Test
    fun `a tag with no description can never be the open one`() {
        assertNull(openTag(tags, 71))
    }

    /**
     * The selection outlives the list it indexes — restored across rotation, and re-read after a
     * refetch that may have removed the tag. A stale id must resolve to nothing.
     */
    @Test
    fun `an id this day no longer carries opens nothing`() {
        assertNull(openTag(tags, 99))
        assertNull(openTag(listOf(cash), 70))
    }

    /**
     * The ids come from one table agent-side, so a day cannot hold two of the same. If one ever
     * did, the first is taken rather than the last — a stable answer beats an arbitrary one.
     */
    @Test
    fun `a duplicated id takes the first`() {
        val twin = slow.copy(title = "Slow day again", notes = "A different description.")
        assertEquals(slow, openTag(listOf(slow, twin), 70))
    }

    @Test
    fun `tapping a closed tag opens it`() {
        assertEquals(70, tagSelection(slow, null))
        assertEquals(70, tagSelection(slow, 72))
    }

    @Test
    fun `tapping the open tag closes it`() {
        assertNull(tagSelection(slow, 70))
    }

    /**
     * The whole of what a description-less chip is for: it answers the press, and what it does
     * with it is close whatever was open.
     */
    @Test
    fun `tapping a tag with no description closes whatever was open`() {
        assertNull(tagSelection(cash, 70))
    }

    /** ...and with nothing open it is a no-op rather than a selection nothing can show. */
    @Test
    fun `a tag with no description never becomes the selection`() {
        assertNull(tagSelection(cash, null))
        assertNull(tagSelection(cash, 71))
    }
}
