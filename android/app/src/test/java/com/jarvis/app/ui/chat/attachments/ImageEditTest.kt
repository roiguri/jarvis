package com.jarvis.app.ui.chat.attachments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The edit spec and the pure sizing an edited photo is written at. */
class ImageEditTest {

    @Test
    fun `turning clockwise four times comes back to the identity`() {
        var edit = ImageEdit()
        repeat(4) { edit = edit.rotated(clockwise = true) }
        assertEquals(ImageEdit(), edit)
        assertTrue(edit.isIdentity)
    }

    @Test
    fun `turning left from upright lands on three quarter turns, not minus one`() {
        assertEquals(3, ImageEdit().rotated(clockwise = false).quarterTurns)
    }

    @Test
    fun `one turn is not the identity`() {
        assertFalse(ImageEdit(quarterTurns = 1).isIdentity)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `an unnormalised turn count is refused`() {
        ImageEdit(quarterTurns = 4)
    }

    @Test
    fun `a photo within the cap keeps its size`() {
        assertEquals(PixelSize(4000, 3000), sizeWithinEdge(4000, 3000, EDITED_PHOTO_MAX_EDGE))
    }

    @Test
    fun `a larger photo is scaled so its longest side meets the cap, keeping its aspect`() {
        assertEquals(PixelSize(4096, 3072), sizeWithinEdge(8160, 6120, 4096))
        assertEquals(PixelSize(3072, 4096), sizeWithinEdge(6120, 8160, 4096))
    }

    @Test
    fun `an extreme aspect never scales a side to zero`() {
        assertEquals(PixelSize(4096, 1), sizeWithinEdge(100_000, 2, 4096))
    }

    @Test
    fun `an edited photo takes a jpg extension whatever it was`() {
        assertEquals("IMG_2491.jpg", editedDisplayName("IMG_2491.HEIC"))
        assertEquals("scan.v2.jpg", editedDisplayName("scan.v2.png"))
        assertEquals("receipt.jpg", editedDisplayName("receipt"))
        assertEquals(".hidden.jpg", editedDisplayName(".hidden"))
    }

    @Test
    fun `the editor's discard question names the rotation it would lose`() {
        assertEquals("The rotation won't be kept.", editDiscardBody(base = ImageEdit(), work = ImageEdit(quarterTurns = 1)))
    }

    @Test
    fun `a rotation already saved by an earlier Done is not named as lost`() {
        val saved = ImageEdit(quarterTurns = 1)
        assertEquals("Your changes to this photo won't be kept.", editDiscardBody(base = saved, work = saved))
    }

    @Test
    fun `a photo the provider gave no name keeps none`() {
        assertNull(editedDisplayName(null))
    }
}
