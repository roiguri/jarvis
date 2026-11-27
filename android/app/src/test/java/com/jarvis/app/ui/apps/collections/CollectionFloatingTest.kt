package com.jarvis.app.ui.apps.collections

import org.junit.Assert.assertEquals
import org.junit.Test

/** When the list is scrolled up to keep its last row clear of floating controls that have grown. */
class ScrollToClearGrowthTest {

    @Test
    fun `at the end of the list it scrolls by what is now hidden`() {
        // The controls grew 120 px and the last row now has 120 px under them.
        assertEquals(120, scrollToClearGrowth(hiddenPx = 120, growthPx = 120))
    }

    @Test
    fun `a few pixels of rounding either way still counts as being at the end`() {
        assertEquals(122, scrollToClearGrowth(hiddenPx = 122, growthPx = 120))
        assertEquals(118, scrollToClearGrowth(hiddenPx = 118, growthPx = 120))
    }

    @Test
    fun `nothing hidden means nothing to scroll`() {
        assertEquals(0, scrollToClearGrowth(hiddenPx = 0, growthPx = 120))
        assertEquals(0, scrollToClearGrowth(hiddenPx = -40, growthPx = 120))
    }

    @Test
    fun `a reader higher up the list is left where they are`() {
        // Far more is hidden than the controls grew by: the last row was never in view.
        assertEquals(0, scrollToClearGrowth(hiddenPx = 900, growthPx = 120))
    }

    @Test
    fun `controls that shrank or did not change scroll nothing`() {
        assertEquals(0, scrollToClearGrowth(hiddenPx = 50, growthPx = 0))
        assertEquals(0, scrollToClearGrowth(hiddenPx = 50, growthPx = -60))
    }
}
