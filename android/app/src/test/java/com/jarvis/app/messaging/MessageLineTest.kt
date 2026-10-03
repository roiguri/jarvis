package com.jarvis.app.messaging

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.ConfirmationPayload
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.model.UnknownBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [MessageLine.of] — the one-line reduction the notification card and the pinned surfaces share. */
class MessageLineTest {

    private fun message(
        text: String = "",
        attachments: List<Attachment> = emptyList(),
        blocks: List<com.jarvis.app.data.model.Block> = emptyList(),
    ) = Message(id = 1, role = Role.ASSISTANT, createdAt = "2026-07-11T12:00:00Z", text = text, attachments = attachments, blocks = blocks)

    private fun image(id: String) = Attachment(id = id, kind = "image", mimeType = "image/jpeg", size = 1)
    private fun audio(id: String = "a1") = Attachment(id = id, kind = "audio", mimeType = "audio/ogg", size = 1)
    private fun file(id: String = "f1", filename: String? = null) =
        Attachment(id = id, kind = "file", mimeType = "application/pdf", size = 1, filename = filename)

    private fun unknownBlock(kind: String, summary: String) = UnknownBlock(kind = kind, summary = summary)

    @Test
    fun `a text message reduces markdown, with no title to fold`() {
        val line = MessageLine.of(message(text = "**bold** plan"))
        assertEquals("bold plan", line)
    }

    @Test
    fun `an attachment message carries no title, same body as forMessage`() {
        val line = MessageLine.of(message(attachments = listOf(image("i1"))))
        assertEquals("📷 Photo", line)
    }

    @Test
    fun `marks a captioned photo, so the line does not hide what arrived`() {
        val line = MessageLine.of(message(text = "here is the chart", attachments = listOf(image("i1"))))
        // The caption still wins the line — the agent's own words beat a synthesised label — but
        // without the mark this read exactly like a message that carried no photo at all.
        assertEquals("📷 here is the chart", line)
    }

    @Test
    fun `marks a captioned voice note and a captioned file by their own kinds`() {
        val voice = MessageLine.of(message(text = "listen to this", attachments = listOf(audio())))
        val doc = MessageLine.of(message(text = "the contract", attachments = listOf(file("f1", "deal.pdf"))))
        assertEquals("🎤 listen to this", voice)
        assertEquals("📎 the contract", doc)
    }

    @Test
    fun `leaves an uncaptioned attachment line unmarked, since it is already its own label`() {
        // "📷 📷 Photo" would be the mark applied twice — the label already says what it is.
        assertEquals("📷 Photo", MessageLine.of(message(attachments = listOf(image("i1")))))
        assertEquals("🎤 Voice message", MessageLine.of(message(attachments = listOf(audio()))))
    }

    @Test
    fun `a confirmation block folds its fixed title into the line`() {
        val block = ConfirmationBlock(
            payload = ConfirmationPayload(callbackId = "cb1", body = "Delete the file?", title = "Delete Severance?"),
            summary = "Delete the file?",
        )
        val line = MessageLine.of(message(blocks = listOf(block)))
        assertEquals("Jarvis needs your confirmation: Delete the file?", line)
    }

    @Test
    fun `a card block folds its own kind-derived title into the line`() {
        val line = MessageLine.of(message(blocks = listOf(unknownBlock("card", "Your itinerary is ready"))))
        assertEquals("Card: Your itinerary is ready", line)
    }

    @Test
    fun `returns null for a message with nothing to say, same as forMessage`() {
        assertNull(MessageLine.of(message()))
    }
}
