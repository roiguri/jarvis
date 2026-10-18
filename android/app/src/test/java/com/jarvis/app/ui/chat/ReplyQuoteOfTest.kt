package com.jarvis.app.ui.chat

import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.model.Attachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The quote a reply starts with: the same reductions the hub's snapshot applies. */
class ReplyQuoteOfTest {

    private fun message(
        text: String = "",
        role: String = "assistant",
        serverId: Int? = 7,
        attachments: List<Attachment> = emptyList(),
    ) = CachedMessage(
        localId = 1,
        serverId = serverId,
        clientMsgId = null,
        role = role,
        text = text,
        createdAt = "2026-10-18T11:02:00Z",
        sendState = "SENT",
        attachments = attachments,
    )

    private fun attachment(kind: String, mime: String, id: String = "att_1", blur: String? = null) =
        Attachment(id = id, kind = kind, mimeType = mime, size = 10, blurPreview = blur)

    @Test
    fun `an unsent message cannot be replied to`() {
        assertNull(replyQuoteOf(message(text = "hi", serverId = null)))
    }

    @Test
    fun `a text message is quoted as plain text on one line`() {
        val quote = replyQuoteOf(message(text = "**Dentist**\n\n[15:00](https://x.example)", role = "user"))!!

        assertEquals(7, quote.id)
        assertEquals("user", quote.role)
        assertEquals("Dentist 15:00", quote.excerpt)
        assertNull(quote.thumbnail)
    }

    @Test
    fun `the author names whose words they were`() {
        assertEquals("You", quoteAuthor(replyQuoteOf(message(text = "a", role = "user"))!!))
        assertEquals("Jarvis", quoteAuthor(replyQuoteOf(message(text = "a", role = "assistant"))!!))
    }

    @Test
    fun `a long message is capped`() {
        val quote = replyQuoteOf(message(text = "word ".repeat(200)))!!

        assertTrue(quote.excerpt.length <= QUOTE_EXCERPT_MAX_CHARS)
        assertTrue(quote.excerpt.endsWith("…"))
    }

    @Test
    fun `a photo reads Photo and its caption, with a thumbnail`() {
        val quote = replyQuoteOf(
            message(text = "the shelf", attachments = listOf(attachment("image", "image/jpeg", blur = "AAAA"))),
        )!!

        assertEquals("Photo · the shelf", quote.excerpt)
        assertEquals("att_1", quote.thumbnail!!.attachmentId)
        assertEquals("image", quote.thumbnail!!.kind)
        assertEquals("AAAA", quote.thumbnail!!.blurPreview)
    }

    @Test
    fun `an uncaptioned video reads Video, with a video thumbnail`() {
        val quote = replyQuoteOf(message(attachments = listOf(attachment("file", "video/mp4"))))!!

        assertEquals("Video", quote.excerpt)
        assertTrue(quote.thumbnail!!.isVideo)
    }

    @Test
    fun `a voice note has a label and no thumbnail`() {
        val quote = replyQuoteOf(message(attachments = listOf(attachment("audio", "audio/ogg"))))!!

        assertEquals("Voice note", quote.excerpt)
        assertNull(quote.thumbnail)
    }
}
