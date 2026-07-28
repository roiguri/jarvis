package com.jarvis.app.ui.chat.attachments

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The bounded cell's sizing (design: "B · media — single") — a fixed width, height from the
 * aspect ratio, the missing-dimensions measure-after-load fallback.
 */
class AttachmentImageCellSizeTest {

    @Test
    fun `wire dimensions give a fixed width and their own clamped aspect height`() {
        // 240x160 = 1.5 aspect, inside the band — 226 / 1.5.
        val size = imageCellSize(wireWidth = 240, wireHeight = 160, measuredAspectRatio = null)

        assertEquals(IMAGE_CELL_WIDTH, size.width)
        assertEquals(226f / 1.5f, size.height.value, 0.01f)
    }

    @Test
    fun `the design's own example aspect lands within the sizing band`() {
        // Design: "B · media — single" renders a 226x188 cell — aspect ~1.202.
        val size = imageCellSize(wireWidth = 226, wireHeight = 188, measuredAspectRatio = null)

        assertEquals(IMAGE_CELL_WIDTH, size.width)
        assertEquals(188f, size.height.value, 1f)
    }

    @Test
    fun `an extreme portrait is clamped to a bounded height, not stretched tall`() {
        val size = imageCellSize(wireWidth = 90, wireHeight = 1000, measuredAspectRatio = null)

        // Clamped to the band's floor (0.6): 226 / 0.6.
        assertEquals(226f / 0.6f, size.height.value, 0.01f)
    }

    @Test
    fun `missing dimensions and nothing measured yet fall back to the default aspect at the fixed width`() {
        val size = imageCellSize(wireWidth = null, wireHeight = null, measuredAspectRatio = null)

        assertEquals(IMAGE_CELL_WIDTH, size.width)
        assertEquals(226f / DEFAULT_ASPECT_RATIO, size.height.value, 0.01f)
    }

    @Test
    fun `missing dimensions adopt the measured aspect once the image has loaded, width unchanged`() {
        // The behaviour the plan promises: the cell reflows to the TRUE aspect once Coil
        // hands back the decoded image's real size, rather than staying at the default.
        val size = imageCellSize(wireWidth = null, wireHeight = null, measuredAspectRatio = 0.75f)

        assertEquals(IMAGE_CELL_WIDTH, size.width)
        assertEquals(226f / 0.75f, size.height.value, 0.01f)
    }

    @Test
    fun `a partial wire dimension is treated as missing, not a crash`() {
        val size = imageCellSize(wireWidth = 240, wireHeight = null, measuredAspectRatio = null)

        assertEquals(226f / DEFAULT_ASPECT_RATIO, size.height.value, 0.01f)
    }

    @Test
    fun `the cell width is a fixed 226dp regardless of the image's aspect`() {
        // Not a real assertion beyond "it's a constant" — pins the design's own number so a
        // future edit here is a deliberate, reviewed change, not an accidental drift.
        assertEquals(226.dp, IMAGE_CELL_WIDTH)
    }
}
