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

    // ---------------------------------------------------------------- crop

    private val window = CropRect(left = 0.1f, top = 0.2f, width = 0.5f, height = 0.4f)

    private fun assertRect(expected: CropRect, actual: CropRect) {
        val eps = 1e-4f
        assertEquals("left", expected.left, actual.left, eps)
        assertEquals("top", expected.top, actual.top, eps)
        assertEquals("width", expected.width, actual.width, eps)
        assertEquals("height", expected.height, actual.height, eps)
    }

    @Test
    fun `a crop alone makes the spec something to render`() {
        assertFalse(ImageEdit(crop = window).isIdentity)
    }

    @Test
    fun `turning carries the crop onto the same part of the photo`() {
        // A window at the top-left of an upright photo is at the top-right once turned right.
        val turned = ImageEdit(crop = CropRect(0f, 0f, 0.5f, 0.25f)).rotated(clockwise = true)
        assertRect(CropRect(left = 0.75f, top = 0f, width = 0.25f, height = 0.5f), turned.crop)
    }

    @Test
    fun `turning right then left lands exactly where it started`() {
        val start = ImageEdit(crop = CropRect(0.13f, 0.27f, 0.41f, 0.33f))
        assertEquals(start, start.rotated(clockwise = true).rotated(clockwise = false))
    }

    @Test
    fun `four turns of a cropped photo come back to the same spec`() {
        var edit = ImageEdit(crop = window)
        repeat(4) { edit = edit.rotated(clockwise = true) }
        assertRect(window, edit.crop)
        assertEquals(0, edit.quarterTurns)
    }

    @Test
    fun `square on a landscape photo is the full height, centred`() {
        assertRect(CropRect(left = 0.125f, top = 0f, width = 0.75f, height = 1f), fitWithin(CropRect.FULL, ratio = 1f, frameAspect = 4f / 3f))
    }

    @Test
    fun `square on a portrait photo is the full width, centred`() {
        assertRect(CropRect(left = 0f, top = 0.125f, width = 1f, height = 0.75f), fitWithin(CropRect.FULL, ratio = 1f, frameAspect = 3f / 4f))
    }

    @Test
    fun `original fits the whole photo`() {
        assertRect(CropRect.FULL, fitWithin(CropRect.FULL, ratio = 4f / 3f, frameAspect = 4f / 3f))
    }

    @Test
    fun `locking a ratio shrinks the crop the user already has, on its centre`() {
        // A wide window on a square photo: squaring it keeps its height and centre, narrows it.
        val wide = CropRect(left = 0.1f, top = 0.3f, width = 0.6f, height = 0.2f)
        assertRect(CropRect(left = 0.3f, top = 0.3f, width = 0.2f, height = 0.2f), fitWithin(wide, ratio = 1f, frameAspect = 1f))
    }

    @Test
    fun `the photo's own ratio is named the way a camera names it, upright or not`() {
        assertEquals("4:3", ratioLabel(4000f / 3000f))
        assertEquals("3:4", ratioLabel(3000f / 4000f))
        assertEquals("16:9", ratioLabel(1920f / 1080f))
        assertEquals("9:16", ratioLabel(1080f / 1920f))
        assertEquals("1:1", ratioLabel(1f))
        assertEquals("2.17:1", ratioLabel(2.17f))
    }

    @Test
    fun `moving the frame keeps it inside the photo`() {
        val moved = dragCrop(window, CropHandle.Move, dx = 0.9f, dy = -0.9f, frameAspect = 1f, aspect = CropAspect.Free)
        assertRect(CropRect(left = 0.5f, top = 0f, width = 0.5f, height = 0.4f), moved)
    }

    @Test
    fun `the top-left corner moves its own edges and anchors the opposite corner`() {
        val dragged = dragCrop(window, CropHandle.TopLeft, dx = -0.05f, dy = 0.1f, frameAspect = 1f, aspect = CropAspect.Free)
        assertRect(CropRect(left = 0.05f, top = 0.3f, width = 0.55f, height = 0.3f), dragged)
    }

    @Test
    fun `an edge moves one side only`() {
        val dragged = dragCrop(window, CropHandle.Right, dx = 0.2f, dy = 0.3f, frameAspect = 1f, aspect = CropAspect.Free)
        assertRect(window.copy(width = 0.7f), dragged)
    }

    @Test
    fun `a handle never pushes past the photo's edge`() {
        val dragged = dragCrop(window, CropHandle.BottomRight, dx = 5f, dy = 5f, frameAspect = 1f, aspect = CropAspect.Free)
        assertRect(CropRect(left = 0.1f, top = 0.2f, width = 0.9f, height = 0.8f), dragged)
    }

    @Test
    fun `a handle never shrinks the window below the minimum, however far it is dragged`() {
        val dragged = dragCrop(window, CropHandle.TopLeft, dx = 5f, dy = 5f, frameAspect = 1f, aspect = CropAspect.Free)
        assertEquals(CROP_MIN_FRACTION, dragged.width, 1e-4f)
        assertEquals(CROP_MIN_FRACTION, dragged.height, 1e-4f)
        assertEquals("the right edge stays put", 0.6f, dragged.left + dragged.width, 1e-4f)
    }

    @Test
    fun `a locked corner keeps the ratio in pixels, not in fractions`() {
        // On a 4:3 photo a pixel-square window is 3/4 as wide as it is tall, in fractions.
        val square = fitWithin(CropRect.FULL, ratio = 1f, frameAspect = 4f / 3f)
        val dragged = dragCrop(square, CropHandle.BottomRight, dx = -0.3f, dy = 0f, frameAspect = 4f / 3f, aspect = CropAspect.Square)
        assertEquals(1f, dragged.width * 4f / (dragged.height * 3f), 1e-3f)
        assertEquals("the top-left corner is the anchor", square.left, dragged.left, 1e-4f)
    }

    @Test
    fun `a locked corner stops where the opposite side runs out of room`() {
        val start = CropRect(left = 0.1f, top = 0.5f, width = 0.2f, height = 0.2f)
        val dragged = dragCrop(start, CropHandle.BottomRight, dx = 0.9f, dy = 0f, frameAspect = 1f, aspect = CropAspect.Square)
        assertEquals("height is bounded by the room below", 0.5f, dragged.height, 1e-4f)
        assertEquals(0.5f, dragged.width, 1e-4f)
    }

    /** Windows as a drag leaves them: anywhere, not on any tidy grid. */
    private fun draggedWindows(): List<CropRect> {
        val random = java.util.Random(7)
        return List(500) {
            dragCrop(
                start = CropRect.FULL,
                handle = CropHandle.TopLeft,
                dx = random.nextFloat() * 0.6f,
                dy = random.nextFloat() * 0.6f,
                frameAspect = 0.5f + random.nextFloat() * 2f,
                aspect = CropAspect.Free,
            ).let { dragCrop(it, CropHandle.BottomRight, -random.nextFloat() * 0.2f, -random.nextFloat() * 0.2f, 1f, CropAspect.Free) }
        }
    }

    @Test
    fun `any dragged crop turned right then left, or left then right, is exactly where it was`() {
        for (crop in draggedWindows()) {
            val edit = ImageEdit(crop = crop)
            assertEquals(edit, edit.rotated(clockwise = true).rotated(clockwise = false))
            assertEquals(edit, edit.rotated(clockwise = false).rotated(clockwise = true))
        }
    }

    @Test
    fun `any dragged crop comes back after four turns either way`() {
        for (crop in draggedWindows()) {
            var right = ImageEdit(crop = crop)
            var left = ImageEdit(crop = crop)
            repeat(4) {
                right = right.rotated(clockwise = true)
                left = left.rotated(clockwise = false)
            }
            assertEquals(crop, right.crop)
            assertEquals(crop, left.crop)
        }
    }

    @Test
    fun `turning a dragged crop left is not named as a lost crop`() {
        for (crop in draggedWindows().take(50)) {
            val base = ImageEdit(crop = crop)
            assertEquals("The rotation won't be kept.", editDiscardBody(base = base, work = base.rotated(clockwise = false)))
        }
    }

    @Test
    fun `square on a very wide panorama, then dragged, never builds an impossible window`() {
        val panorama = 12f
        val square = fitWithin(CropRect.FULL, ratio = 1f, frameAspect = panorama)
        for (handle in CropHandle.entries) {
            for (aspect in CropAspect.entries) {
                for ((dx, dy) in listOf(-2f to -2f, 2f to 2f, -2f to 2f, 0.01f to -0.01f)) {
                    // Must not throw — CropRect refuses a window outside the photo.
                    dragCrop(square, handle, dx, dy, frameAspect = panorama, aspect = aspect)
                }
            }
        }
        val atEdge = dragCrop(square, CropHandle.Move, dx = 1f, dy = 0f, frameAspect = panorama, aspect = CropAspect.Square)
        dragCrop(atEdge, CropHandle.Right, dx = 0.5f, dy = 0f, frameAspect = panorama, aspect = CropAspect.Free)
        dragCrop(atEdge, CropHandle.Bottom, dx = 0f, dy = 0.5f, frameAspect = panorama, aspect = CropAspect.Free)
    }

    @Test
    fun `the discard question names a lost crop, and both when both would go`() {
        assertEquals("The crop won't be kept.", editDiscardBody(base = ImageEdit(), work = ImageEdit(crop = window)))
        assertEquals(
            "The rotation and crop won't be kept.",
            editDiscardBody(base = ImageEdit(), work = ImageEdit(quarterTurns = 1, crop = window)),
        )
    }

    @Test
    fun `turning a photo already cropped does not count the crop as lost`() {
        val base = ImageEdit(crop = window)
        assertEquals("The rotation won't be kept.", editDiscardBody(base = base, work = base.rotated(clockwise = true)))
    }

    // ---------------------------------------------------------------- draw

    private fun line(vararg xy: Float) = PenStroke(color = PEN_COLORS[3], width = PenSize.Medium.fraction, points = xy.toList())

    @Test
    fun `a stroke alone makes the spec something to render`() {
        assertFalse(ImageEdit(strokes = listOf(line(0.1f, 0.1f))).isIdentity)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a stroke with half a point is refused`() {
        PenStroke(color = 0, width = 0.01f, points = listOf(0.5f))
    }

    @Test
    fun `turning a drawn photo keeps its strokes where they were drawn`() {
        // Strokes live on the upright photo; the turn is applied at render, not to the points.
        val drawn = ImageEdit(strokes = listOf(line(0.1f, 0.2f, 0.3f, 0.4f)))
        assertEquals(drawn.strokes, drawn.rotated(clockwise = true).strokes)
    }

    @Test
    fun `the discard question counts new drawings`() {
        assertEquals("The drawing won't be kept.", editDiscardBody(base = ImageEdit(), work = ImageEdit(strokes = listOf(line(0f, 0f)))))
        assertEquals(
            "The 2 drawings won't be kept.",
            editDiscardBody(base = ImageEdit(), work = ImageEdit(strokes = listOf(line(0f, 0f), line(1f, 1f)))),
        )
    }

    @Test
    fun `strokes undone from an earlier Done are not claimed lost, since Discard brings them back`() {
        val saved = ImageEdit(strokes = listOf(line(0f, 0f), line(1f, 1f)))
        assertEquals(
            "Your changes to this photo won't be kept.",
            editDiscardBody(base = saved, work = saved.copy(strokes = saved.strokes.take(1))),
        )
    }

    @Test
    fun `three kinds of change are listed with commas and an and`() {
        assertEquals(
            "The rotation, crop and drawing won't be kept.",
            editDiscardBody(base = ImageEdit(), work = ImageEdit(quarterTurns = 1, crop = window, strokes = listOf(line(0f, 0f)))),
        )
    }

    @Test
    fun `a photo the provider gave no name keeps none`() {
        assertNull(editedDisplayName(null))
    }
}
