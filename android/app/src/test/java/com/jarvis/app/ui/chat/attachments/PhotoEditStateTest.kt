package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.PendingAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The preview's edit bookkeeping: opening the editor, landing an edit, re-editing from the
 * original, restoring it, and what a removal takes with it. */
class PhotoEditStateTest {

    private fun pick(localId: String) = PendingAttachment(
        localId = localId,
        uri = "content://media/$localId",
        mimeType = "image/heic",
        kind = "image",
        width = 4000,
        height = 3000,
    )

    private fun edited(localId: String, n: Int) = pick(localId).copy(
        uri = "file:///cache/edited_images/$localId-$n.jpg",
        mimeType = "image/jpeg",
        width = 3000,
        height = 4000,
    )

    private val turned = ImageEdit(quarterTurns = 1)

    @Test
    fun `the editor opens on the current pick at the identity when it was never edited`() {
        val state = openPhotoEditor(mediaPreviewFor(listOf(pick("a"), pick("b")))!!.copy(currentIndex = 1))
        val editor = state.editor!!
        assertEquals("b", editor.localId)
        assertEquals(ImageEdit(), editor.base)
        assertEquals(editor.base, editor.work)
        assertFalse(editor.hasChanges)
    }

    @Test
    fun `landing an edit swaps the pick's bytes in place and keeps the original`() {
        val state = openPhotoEditor(mediaPreviewFor(listOf(pick("a"), pick("b")))!!)
        val applied = applyPhotoEdit(state, "a", turned, edited("a", 1))

        assertEquals(listOf("a", "b"), applied.state.picks.map { it.localId })
        assertEquals("file:///cache/edited_images/a-1.jpg", applied.state.picks[0].uri)
        assertEquals(pick("a"), applied.state.originals["a"])
        assertEquals(turned, applied.state.edits["a"])
        assertNull(applied.state.editor)
        assertNull("a first edit replaces the picker's bytes, which are not ours to delete", applied.superseded)
    }

    @Test
    fun `re-editing renders from the original and supersedes the last edited copy`() {
        val once = applyPhotoEdit(mediaPreviewFor(listOf(pick("a")))!!, "a", turned, edited("a", 1)).state
        val reopened = openPhotoEditor(once)
        assertEquals("the editor reopens on the spec the pick was rendered with", turned, reopened.editor!!.work)
        assertEquals(pick("a"), originalPick(reopened, "a"))

        val twice = applyPhotoEdit(reopened, "a", ImageEdit(quarterTurns = 2), edited("a", 2))
        assertEquals(pick("a"), twice.state.originals["a"])
        assertEquals("file:///cache/edited_images/a-1.jpg", twice.superseded?.uri)
    }

    @Test
    fun `landing the identity restores the original and forgets the edit`() {
        val once = applyPhotoEdit(mediaPreviewFor(listOf(pick("a")))!!, "a", turned, edited("a", 1)).state
        val restored = applyPhotoEdit(openPhotoEditor(once), "a", ImageEdit(), edited = null)

        assertEquals(pick("a"), restored.state.picks.single())
        assertTrue(restored.state.originals.isEmpty())
        assertTrue(restored.state.edits.isEmpty())
        assertEquals("file:///cache/edited_images/a-1.jpg", restored.superseded?.uri)
    }

    @Test
    fun `an edit for a pick no longer on the preview changes nothing`() {
        val state = mediaPreviewFor(listOf(pick("a")))!!
        val applied = applyPhotoEdit(state, "gone", turned, edited("gone", 1))
        assertSame(state, applied.state)
        assertNull(applied.superseded)
    }

    @Test
    fun `removing an edited pick drops its original and its spec`() {
        val once = applyPhotoEdit(mediaPreviewFor(listOf(pick("a"), pick("b")))!!, "a", turned, edited("a", 1)).state
        val removed = removeCurrentPick(once.copy(currentIndex = 0))!!
        assertFalse("a" in removed.originals)
        assertFalse("a" in removed.edits)
    }

    @Test
    fun `only edited picks count as edited copies`() {
        val once = applyPhotoEdit(mediaPreviewFor(listOf(pick("a"), pick("b")))!!, "a", turned, edited("a", 1)).state
        assertEquals(listOf("file:///cache/edited_images/a-1.jpg"), editedPicks(once).map { it.uri })
    }

    @Test
    fun `the spec cannot change while Done is rendering`() {
        val saving = editorSaving(openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!))
        assertSame(saving, withEditorWork(saving, turned))
    }

    @Test
    fun `the editor opens on Crop with the frame free`() {
        val editor = openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!).editor!!
        assertEquals(EditorTool.Crop, editor.tool)
        assertEquals(CropAspect.Free, editor.aspect)
    }

    @Test
    fun `choosing Square refits the frame, and Free leaves it where it is`() {
        val opened = openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!)
        val square = withCropAspect(opened, CropAspect.Square, frameAspect = 4f / 3f).editor!!
        assertEquals(CropAspect.Square, square.aspect)
        assertEquals(fitWithin(CropRect.FULL, 1f, 4f / 3f), square.work.crop)

        val freed = withCropAspect(opened.copy(editor = square), CropAspect.Free, frameAspect = 4f / 3f).editor!!
        assertEquals(CropAspect.Free, freed.aspect)
        assertEquals(square.work.crop, freed.work.crop)
    }

    @Test
    fun `Reset brings back the whole photo and frees the frame`() {
        val square = withCropAspect(openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!), CropAspect.Square, 4f / 3f)
        val reset = resetEditorCrop(square).editor!!
        assertEquals(CropRect.FULL, reset.work.crop)
        assertEquals(CropAspect.Free, reset.aspect)
    }

    @Test
    fun `Revert also frees a locked frame`() {
        val square = withCropAspect(openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!), CropAspect.Square, 4f / 3f)
        val reverted = revertEditorWork(square).editor!!
        assertTrue(reverted.work.isIdentity)
        assertEquals(CropAspect.Free, reverted.aspect)
    }

    @Test
    fun `the crop cannot move while Done is rendering`() {
        val saving = editorSaving(openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!))
        assertSame(saving, withEditorCrop(saving, CropRect(0f, 0f, 0.5f, 0.5f)))
        assertSame(saving, withCropAspect(saving, CropAspect.Square, 1f))
    }

    private fun stroke(x: Float) = PenStroke(color = PEN_COLORS[0], width = PenSize.Small.fraction, points = listOf(x, x))

    @Test
    fun `undo takes the newest stroke and redo puts it back`() {
        var state = openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!)
        state = addEditorStroke(addEditorStroke(state, stroke(0.1f)), stroke(0.2f))
        state = undoEditorStroke(state)
        assertEquals(listOf(stroke(0.1f)), state.editor!!.work.strokes)
        assertEquals(listOf(stroke(0.2f)), state.editor!!.redo)

        state = redoEditorStroke(state)
        assertEquals(listOf(stroke(0.1f), stroke(0.2f)), state.editor!!.work.strokes)
        assertTrue(state.editor!!.redo.isEmpty())
    }

    @Test
    fun `a new stroke after an undo clears redo`() {
        var state = openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!)
        state = undoEditorStroke(addEditorStroke(state, stroke(0.1f)))
        state = addEditorStroke(state, stroke(0.3f))
        assertTrue(state.editor!!.redo.isEmpty())
        assertSame("nothing to redo", state, redoEditorStroke(state))
    }

    @Test
    fun `undo with nothing drawn changes nothing`() {
        val opened = openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!)
        assertSame(opened, undoEditorStroke(opened))
    }

    @Test
    fun `revert clears the strokes and what could be redone`() {
        var state = openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!)
        state = undoEditorStroke(addEditorStroke(addEditorStroke(state, stroke(0.1f)), stroke(0.2f)))
        val reverted = revertEditorWork(state).editor!!
        assertTrue(reverted.work.strokes.isEmpty())
        assertTrue(reverted.redo.isEmpty())
    }

    @Test
    fun `no stroke lands while Done is rendering`() {
        val saving = editorSaving(openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!))
        assertSame(saving, addEditorStroke(saving, stroke(0.1f)))
    }

    @Test
    fun `the pen keeps its colour and width across both choices`() {
        var state = openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!)
        state = withPen(state, color = PEN_COLORS[2])
        state = withPen(state, size = PenSize.Large)
        assertEquals(PEN_COLORS[2], state.editor!!.penColor)
        assertEquals(PenSize.Large, state.editor!!.penSize)
    }

    @Test
    fun `cancelling with nothing changed just closes`() {
        val opened = openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!)
        assertNull(requestEditorCancel(opened).editor)
    }

    @Test
    fun `cancelling with changes asks first, and keep editing leaves the work as it was`() {
        val changed = withEditorWork(openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!), turned)
        val asking = requestEditorCancel(changed)
        assertTrue(asking.editor!!.discardPending)
        assertEquals(turned, asking.editor!!.work)

        val kept = keepEditing(asking).editor!!
        assertFalse(kept.discardPending)
        assertEquals(turned, kept.work)
    }

    @Test
    fun `turning back to where the editor opened is not a change`() {
        val opened = openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!)
        val roundTrip = withEditorWork(withEditorWork(opened, turned), ImageEdit())
        assertNull("nothing to lose, so nothing to ask", requestEditorCancel(roundTrip).editor)
    }

    @Test
    fun `revert returns the spec to the identity, which is a change when the photo was already edited`() {
        val once = applyPhotoEdit(mediaPreviewFor(listOf(pick("a")))!!, "a", turned, edited("a", 1)).state
        val reverted = revertEditorWork(openPhotoEditor(once))
        assertEquals(ImageEdit(), reverted.editor!!.work)
        assertTrue(reverted.editor!!.hasChanges)
        assertTrue(requestEditorCancel(reverted).editor!!.discardPending)
    }

    @Test
    fun `cancel is ignored while Done is rendering`() {
        val saving = editorSaving(withEditorWork(openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!), turned))
        assertSame(saving, requestEditorCancel(saving))
    }

    @Test
    fun `a failed render keeps the editor open on the same spec and says so`() {
        val opened = withEditorWork(openPhotoEditor(mediaPreviewFor(listOf(pick("a")))!!), turned)
        val failed = editorSaveFailed(editorSaving(opened)).editor!!
        assertTrue(failed.saveFailed)
        assertFalse(failed.saving)
        assertEquals(turned, failed.work)
    }
}
