package com.jarvis.app.data.composer

import com.jarvis.app.data.model.PendingAttachment
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Two shares landing before the composer has claimed either — what happens whenever the app is not
 * on the chat, since nothing is collecting then.
 */
class ComposerRequestMergeTest {

    private fun attachment(id: String) = PendingAttachment(
        localId = id,
        uri = "content://ours/$id",
        mimeType = "application/pdf",
        kind = "file",
    )

    private fun image(id: String) = PendingAttachment(
        localId = id,
        uri = "content://ours/$id",
        mimeType = "image/jpeg",
        kind = "image",
    )

    @Test
    fun `text folds through the composer's own append rule`() {
        val merged = mergedRequest(ComposerRequest(text = "first"), ComposerRequest(text = "second"))

        assertEquals("first second", merged.text)
    }

    @Test
    fun `attachments accumulate in arrival order`() {
        val a = attachment("a")
        val b = attachment("b")

        val merged = mergedRequest(
            ComposerRequest(attachments = listOf(a), landing = ComposerLanding.Chips),
            ComposerRequest(attachments = listOf(b), landing = ComposerLanding.Chips),
        )

        assertEquals(listOf(a, b), merged.attachments)
    }

    @Test
    fun `text arriving behind files does not re-route the files to the draft`() {
        val staged = ComposerRequest(attachments = listOf(attachment("a")), landing = ComposerLanding.Chips)

        val merged = mergedRequest(staged, ComposerRequest(text = "a note"))

        assertEquals(ComposerLanding.Chips, merged.landing)
        assertEquals("a note", merged.text)
        assertEquals(1, merged.attachments.size)
    }

    @Test
    fun `files arriving behind text carry their own landing`() {
        val merged = mergedRequest(
            ComposerRequest(text = "a note"),
            ComposerRequest(attachments = listOf(attachment("a")), landing = ComposerLanding.Chips),
        )

        assertEquals(ComposerLanding.Chips, merged.landing)
        assertEquals("a note", merged.text)
    }

    @Test
    fun `the holder merges rather than dropping when nothing has claimed the first`() {
        val requests = ComposerRequests()
        requests.submit(ComposerRequest(attachments = listOf(attachment("a")), landing = ComposerLanding.Chips))
        requests.submit(ComposerRequest(text = "a caption"))

        val claimed = requests.consume()

        assertEquals("a caption", claimed?.text)
        assertEquals(1, claimed?.attachments?.size)
        assertEquals(ComposerLanding.Chips, claimed?.landing)
    }

    @Test
    fun `notices accumulate and are claimed exactly once`() {
        val requests = ComposerRequests()
        requests.notify(listOf("first"))
        requests.notify(listOf("second", "third"))

        assertEquals(listOf("first", "second", "third"), requests.consumeNotices())
        assertEquals(emptyList<String>(), requests.consumeNotices())
    }

    @Test
    fun `notifying nothing queues nothing`() {
        val requests = ComposerRequests()
        requests.notify(emptyList())

        assertEquals(emptyList<String>(), requests.notices.value)
    }

    // ------------------------------------------- the landing a merge produces, not one it inherits

    @Test
    fun `a file waiting and a photo arriving do not send the file into the image carousel`() {
        val waitingFile = ComposerRequest(attachments = listOf(attachment("pdf")), landing = ComposerLanding.Chips)
        val arrivingPhoto = ComposerRequest(attachments = listOf(image("photo")), landing = ComposerLanding.Preview)

        val merged = mergedRequest(waitingFile, arrivingPhoto)

        // The preview draws a non-image as a blank tile with no error, so the PDF would simply
        // disappear. Chips can draw both.
        assertEquals(ComposerLanding.Chips, merged.landing)
        assertEquals(2, merged.attachments.size)
    }

    @Test
    fun `a photo waiting and a file arriving lands on the surface that can draw both`() {
        val waitingPhoto = ComposerRequest(attachments = listOf(image("photo")), landing = ComposerLanding.Preview)
        val arrivingFile = ComposerRequest(attachments = listOf(attachment("pdf")), landing = ComposerLanding.Chips)

        assertEquals(ComposerLanding.Chips, mergedRequest(waitingPhoto, arrivingFile).landing)
    }

    @Test
    fun `two photo shares merging still open the preview`() {
        val first = ComposerRequest(attachments = listOf(image("a")), landing = ComposerLanding.Preview)
        val second = ComposerRequest(attachments = listOf(image("b")), landing = ComposerLanding.Preview)

        val merged = mergedRequest(first, second)

        assertEquals(ComposerLanding.Preview, merged.landing)
        assertEquals(2, merged.attachments.size)
    }
}
