package com.jarvis.app.ui.chat.attachments

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The aspect the image cell reserves from wire dimensions, clamped into the sizing band so an
 * extreme portrait or panorama can't dominate the thread, and the missing-dimensions fallback.
 */
class AttachmentSizingTest {

    @Test
    fun `an ordinary photo keeps its own aspect ratio`() {
        // 240x160 = 1.5, well inside the band.
        assertEquals(1.5f, clampedAspectRatio(240, 160), 0.001f)
    }

    @Test
    fun `an extreme portrait is clamped to the band's floor`() {
        assertEquals(0.6f, clampedAspectRatio(90, 1000), 0.001f)
    }

    @Test
    fun `a panorama is clamped to the band's ceiling`() {
        assertEquals(1.9f, clampedAspectRatio(4000, 500), 0.001f)
    }

    @Test
    fun `missing or nonsensical dimensions fall back to the default aspect, never a crash`() {
        assertEquals(DEFAULT_ASPECT_RATIO, clampedAspectRatio(0, 0), 0.001f)
        assertEquals(DEFAULT_ASPECT_RATIO, clampedAspectRatio(-5, 100), 0.001f)
    }
}
