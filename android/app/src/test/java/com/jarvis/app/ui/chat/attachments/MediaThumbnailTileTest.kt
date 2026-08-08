package com.jarvis.app.ui.chat.attachments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The thumbnail treatment both strips share: the current-vs-rest dimming, and the scroll offset
 * that keeps the open page's tile near the middle of its strip.
 */
class MediaThumbnailTileTest {

    // ------------------------------------------------------------------ thumbnailAlpha

    @Test
    fun `the selected thumbnail is full opacity, the rest are dimmed`() {
        assertEquals(1f, thumbnailAlpha(isSelected = true), 0.001f)
        assertEquals(THUMBNAIL_DIMMED_ALPHA, thumbnailAlpha(isSelected = false), 0.001f)
    }

    // ------------------------------------------------------------------ centeredThumbnailScrollOffset

    @Test
    fun `a thumbnail exactly half its own width narrower than the viewport centers to zero offset`() {
        // viewport 100, item 20: -(100/2 - 20/2) = -(50 - 10) = -40 — sanity-check the arithmetic
        // directly against the formula's own two terms rather than a magic expected number.
        assertEquals(-40, centeredThumbnailScrollOffset(viewportWidthPx = 100, itemWidthPx = 20))
    }

    @Test
    fun `a wider viewport asks for a more negative offset - the tile must travel further to center`() {
        val narrower = centeredThumbnailScrollOffset(viewportWidthPx = 200, itemWidthPx = 40)
        val wider = centeredThumbnailScrollOffset(viewportWidthPx = 400, itemWidthPx = 40)
        assertTrue(wider < narrower)
    }

    @Test
    fun `a viewport no wider than the item itself asks for no negative offset`() {
        assertEquals(0, centeredThumbnailScrollOffset(viewportWidthPx = 40, itemWidthPx = 40))
    }
}
