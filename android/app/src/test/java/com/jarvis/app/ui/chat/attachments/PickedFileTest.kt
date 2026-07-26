package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.MAX_ATTACHMENTS_PER_MESSAGE
import com.jarvis.app.data.model.PendingAttachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** The composer's own staged-document list: appending a fresh Files pick (capped at the
 * per-message limit, with the drop reported so the caller can say so out loud) and removing one
 * chip by its own id. */
class PickedFileTest {

    private fun pickedFile(localId: String, lastModified: Instant? = null) = PickedFile(
        attachment = PendingAttachment(
            localId = localId,
            uri = "content://docs/$localId",
            mimeType = "application/pdf",
            kind = "file",
            displayName = "doc_$localId.pdf",
        ),
        lastModified = lastModified,
    )

    // ---------------------------------------------------------------- addPickedFiles

    @Test
    fun `a fresh batch under the cap stages every pick, nothing dropped`() {
        val update = addPickedFiles(emptyList(), listOf(pickedFile("1"), pickedFile("2")))

        assertEquals(listOf("1", "2"), update.files.map { it.attachment.localId })
        assertEquals(0, update.droppedByCap)
    }

    @Test
    fun `staging appends after what is already there, not in place of it`() {
        val current = addPickedFiles(emptyList(), listOf(pickedFile("1"))).files

        val update = addPickedFiles(current, listOf(pickedFile("2")))

        assertEquals(listOf("1", "2"), update.files.map { it.attachment.localId })
    }

    @Test
    fun `a batch that would cross the per-message cap is trimmed from the tail`() {
        val current = (1..(MAX_ATTACHMENTS_PER_MESSAGE - 1)).map { pickedFile("existing_$it") }

        val update = addPickedFiles(current, listOf(pickedFile("a"), pickedFile("b"), pickedFile("c")))

        assertEquals(MAX_ATTACHMENTS_PER_MESSAGE, update.files.size)
        assertEquals(2, update.droppedByCap)
        assertTrue(update.files.last().attachment.localId == "a")
    }

    @Test
    fun `an already-full staged list drops the whole new batch`() {
        val current = (1..MAX_ATTACHMENTS_PER_MESSAGE).map { pickedFile("existing_$it") }

        val update = addPickedFiles(current, listOf(pickedFile("new")))

        assertEquals(current, update.files)
        assertEquals(1, update.droppedByCap)
    }

    @Test
    fun `a provider's own last-modified time rides along unchanged`() {
        val modified = Instant.parse("2025-11-03T10:15:00Z")

        val update = addPickedFiles(emptyList(), listOf(pickedFile("1", lastModified = modified)))

        assertEquals(modified, update.files.single().lastModified)
    }

    @Test
    fun `a pick with no reported last-modified time stages with a null one, never a guess`() {
        val update = addPickedFiles(emptyList(), listOf(pickedFile("1", lastModified = null)))

        assertNull(update.files.single().lastModified)
    }

    // ---------------------------------------------------------------- removePickedFile

    @Test
    fun `removing a chip drops only that one`() {
        val current = listOf(pickedFile("1"), pickedFile("2"), pickedFile("3"))

        val result = removePickedFile(current, "2")

        assertEquals(listOf("1", "3"), result.map { it.attachment.localId })
    }

    @Test
    fun `removing an id that is not staged leaves the list untouched`() {
        val current = listOf(pickedFile("1"))

        assertEquals(current, removePickedFile(current, "not-staged"))
    }
}
