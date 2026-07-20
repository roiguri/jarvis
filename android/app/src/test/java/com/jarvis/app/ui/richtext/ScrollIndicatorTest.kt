package com.jarvis.app.ui.richtext

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [scrollThumbGeometry] — the pure fraction math behind [HorizontalScrollIndicator]'s
 * track/thumb, pinned here without a device or a live [androidx.compose.foundation.ScrollState].
 * The composable itself ([CodeBlockCard]'s and [TableCard]'s own thin indicator) is
 * verified on glass, same as the width policy noted throughout this package.
 */
class ScrollIndicatorTest {

    @Test
    fun `content that fits reports a full-length thumb at the start`() {
        val geometry = scrollThumbGeometry(value = 0, maxValue = 0, viewportSize = 100)
        assertEquals(1f, geometry.lengthFraction, 0f)
        assertEquals(0f, geometry.startFraction, 0f)
    }

    @Test
    fun `an unscrolled overflowing block reports the thumb flush against the near edge`() {
        // Viewport 100, content 400 (100 + maxValue 300) - the thumb covers a quarter.
        val geometry = scrollThumbGeometry(value = 0, maxValue = 300, viewportSize = 100)
        assertEquals(0.25f, geometry.lengthFraction, 0.0001f)
        assertEquals(0f, geometry.startFraction, 0.0001f)
    }

    @Test
    fun `a fully scrolled block reports the thumb flush against the far edge`() {
        val geometry = scrollThumbGeometry(value = 300, maxValue = 300, viewportSize = 100)
        assertEquals(0.25f, geometry.lengthFraction, 0.0001f)
        // The thumb's own length eats into the track, so full scroll stops at 1 - length,
        // never past the track's far edge.
        assertEquals(0.75f, geometry.startFraction, 0.0001f)
    }

    @Test
    fun `a block scrolled halfway reports the thumb halfway across its own remaining travel`() {
        val geometry = scrollThumbGeometry(value = 150, maxValue = 300, viewportSize = 100)
        assertEquals(0.25f, geometry.lengthFraction, 0.0001f)
        assertEquals(0.375f, geometry.startFraction, 0.0001f)
    }

    @Test
    fun `a zero viewport against real overflow reports the guard's degenerate full-length thumb`() {
        // viewportSize 0 alone does not divide by zero here (totalWidth is still 300), but
        // it is still nonsense geometry (a thumb cannot have zero width to move within), so
        // the guard's viewportSize <= 0 branch catches it before the fraction math runs.
        val geometry = scrollThumbGeometry(value = 0, maxValue = 300, viewportSize = 0)
        assertEquals(1f, geometry.lengthFraction, 0f)
        assertEquals(0f, geometry.startFraction, 0f)
    }

    @Test
    fun `a viewport and max value both zero would divide by zero without the guard`() {
        // totalWidth = viewportSize + maxValue = 0 here - the one input combination where
        // lengthFraction's own division (viewportSize / totalWidth) is 0f/0f, which is NaN
        // without the guard short-circuiting first.
        val geometry = scrollThumbGeometry(value = 0, maxValue = 0, viewportSize = 0)
        assertEquals(1f, geometry.lengthFraction, 0f)
        assertEquals(0f, geometry.startFraction, 0f)
    }
}
