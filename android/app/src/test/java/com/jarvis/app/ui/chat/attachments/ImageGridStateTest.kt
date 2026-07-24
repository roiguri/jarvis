package com.jarvis.app.ui.chat.attachments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The inline multi-image mosaic's pure logic: count → arrangement, how many tiles ever lay out,
 * the `+N` overflow value, which tile carries it, and which image a tile opens the pager at.
 */
class ImageGridStateTest {

    // ------------------------------------------------------------------ gridArrangementFor

    @Test
    fun `2 images sit side by side`() {
        assertEquals(GridArrangement.SIDE_BY_SIDE, gridArrangementFor(2))
    }

    @Test
    fun `3 images are one big tile plus two small stacked`() {
        assertEquals(GridArrangement.BIG_LEFT_TWO_SMALL_RIGHT, gridArrangementFor(3))
    }

    @Test
    fun `4 images are a plain 2x2`() {
        assertEquals(GridArrangement.GRID_2X2, gridArrangementFor(4))
    }

    @Test
    fun `5 or more images are a 2x2 with the 4th tile overflowing`() {
        assertEquals(GridArrangement.GRID_2X2_OVERFLOW, gridArrangementFor(5))
        assertEquals(GridArrangement.GRID_2X2_OVERFLOW, gridArrangementFor(11))
    }

    // ------------------------------------------------------------------ gridOverflowCount

    @Test
    fun `the overflow count is however many images sit past the 4 tiles`() {
        assertEquals(1, gridOverflowCount(5))
        assertEquals(6, gridOverflowCount(10))
    }

    // ------------------------------------------------------------------ isOverflowTile

    @Test
    fun `only the 4th tile ever overflows`() {
        assertFalse(isOverflowTile(tileIndex = 0, imageCount = 9))
        assertFalse(isOverflowTile(tileIndex = 2, imageCount = 9))
        assertTrue(isOverflowTile(tileIndex = 3, imageCount = 9))
    }

    @Test
    fun `a 4-image grid's own 4th tile does not overflow - nothing is folded away`() {
        assertFalse(isOverflowTile(tileIndex = 3, imageCount = 4))
    }

    // ------------------------------------------------------------------ gridTileImageIndex

    @Test
    fun `every tile opens the pager at its own position, including the overflow tile`() {
        assertEquals(0, gridTileImageIndex(0))
        assertEquals(2, gridTileImageIndex(2))
        assertEquals(3, gridTileImageIndex(3))
    }
}
