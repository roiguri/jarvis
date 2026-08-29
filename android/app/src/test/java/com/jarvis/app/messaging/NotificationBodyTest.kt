package com.jarvis.app.messaging

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.model.ConfirmationBlock
import com.jarvis.app.data.model.ConfirmationPayload
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import com.jarvis.app.data.model.FormBlock
import com.jarvis.app.data.model.FormPayload
import com.jarvis.app.data.model.FormRow
import com.jarvis.app.data.model.NumberFormField
import com.jarvis.app.data.model.UnknownBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [NotificationBody.forMessage] — every row of the synth-body table (architecture §5,
 * `docs/JARVIS_APP_IMPL.md` §M-push): text → attachments → block precedence, and within
 * attachments/blocks, what each kind reads as. No [android.content.Context], no Robolectric —
 * this is one step upstream of [Notifier] posting anything.
 */
class NotificationBodyTest {

    private fun message(
        text: String = "",
        attachments: List<Attachment> = emptyList(),
        blocks: List<com.jarvis.app.data.model.Block> = emptyList(),
    ) = Message(id = 1, role = Role.ASSISTANT, createdAt = "2026-07-11T12:00:00Z", text = text, attachments = attachments, blocks = blocks)

    private fun image(id: String) = Attachment(id = id, kind = "image", mimeType = "image/jpeg", size = 1)
    private fun audio(id: String = "a1") = Attachment(id = id, kind = "audio", mimeType = "audio/ogg", size = 1)
    private fun file(id: String = "f1", filename: String? = null) =
        Attachment(id = id, kind = "file", mimeType = "application/pdf", size = 1, filename = filename)

    // --- Precedence: text wins over everything else ---

    @Test
    fun `text present wins over attachments and blocks, and carries through unsynthesised`() {
        val content = NotificationBody.forMessage(
            message(text = "**bold** plan", attachments = listOf(image("i1")), blocks = listOf(unknownBlock("card", "a card"))),
        )
        assertEquals(NotificationContent(title = null, body = "**bold** plan", markdown = true), content)
    }

    // --- Attachments, no text ---

    @Test
    fun `one image attachment synthesises the singular photo body, no title`() {
        val content = NotificationBody.forMessage(message(attachments = listOf(image("i1"))))
        assertEquals(NotificationContent(title = null, body = "📷 Photo", markdown = false), content)
    }

    @Test
    fun `two image attachments synthesise the plural photo body with the count`() {
        val content = NotificationBody.forMessage(message(attachments = listOf(image("i1"), image("i2"))))
        assertEquals(NotificationContent(title = null, body = "📷 2 photos", markdown = false), content)
    }

    @Test
    fun `five image attachments count all five, not just two`() {
        val images = (1..5).map { image("i$it") }
        val content = NotificationBody.forMessage(message(attachments = images))
        assertEquals("📷 5 photos", content?.body)
    }

    @Test
    fun `a voice-note attachment synthesises the voice message body`() {
        val content = NotificationBody.forMessage(message(attachments = listOf(audio())))
        assertEquals(NotificationContent(title = null, body = "🎤 Voice message", markdown = false), content)
    }

    @Test
    fun `a named file attachment synthesises its filename`() {
        val content = NotificationBody.forMessage(message(attachments = listOf(file(filename = "invoice.pdf"))))
        assertEquals(NotificationContent(title = null, body = "📎 invoice.pdf", markdown = false), content)
    }

    @Test
    fun `an unnamed file attachment falls back to the generic Attachment label`() {
        val content = NotificationBody.forMessage(message(attachments = listOf(file(filename = null))))
        assertEquals(NotificationContent(title = null, body = "📎 Attachment", markdown = false), content)
    }

    @Test
    fun `a blank filename is treated the same as an absent one`() {
        val content = NotificationBody.forMessage(message(attachments = listOf(file(filename = "   "))))
        assertEquals("📎 Attachment", content?.body)
    }

    @Test
    fun `a mixed image-and-file bundle reads as the image count, images taking priority`() {
        val content = NotificationBody.forMessage(message(attachments = listOf(image("i1"), file(filename = "notes.txt"))))
        assertEquals("📷 Photo", content?.body)
    }

    @Test
    fun `a kind this build does not recognise still reads through the file rule, never crashes`() {
        val unknownKind = Attachment(id = "u1", kind = "video", mimeType = "video/mp4", size = 1, filename = "clip.mp4")
        val content = NotificationBody.forMessage(message(attachments = listOf(unknownKind)))
        assertEquals("📎 clip.mp4", content?.body)
    }

    // --- Blocks, no text, no attachments ---

    @Test
    fun `a confirmation block posts the fixed title and its own payload body as the question`() {
        val block = ConfirmationBlock(
            payload = ConfirmationPayload(callbackId = "cb1", body = "Delete the file?", title = "Delete Severance?"),
            summary = "Delete the file?",
        )
        val content = NotificationBody.forMessage(message(blocks = listOf(block)))
        assertEquals(NotificationContent(title = "Jarvis needs your confirmation", body = "Delete the file?", markdown = false), content)
    }

    @Test
    fun `a confirmation block with no payload title still posts the fixed title, unaffected`() {
        val block = ConfirmationBlock(
            payload = ConfirmationPayload(callbackId = "cb1", body = "Delete the file?", title = null),
            summary = "Delete the file?",
        )
        val content = NotificationBody.forMessage(message(blocks = listOf(block)))
        assertEquals(NotificationContent(title = "Jarvis needs your confirmation", body = "Delete the file?", markdown = false), content)
    }

    @Test
    fun `a confirmation block with a blank payload body falls back to summary`() {
        val block = ConfirmationBlock(
            payload = ConfirmationPayload(callbackId = "cb1", body = "   ", title = null),
            summary = "Delete the file?",
        )
        val content = NotificationBody.forMessage(message(blocks = listOf(block)))
        assertEquals(NotificationContent(title = "Jarvis needs your confirmation", body = "Delete the file?", markdown = false), content)
    }

    @Test
    fun `a card block titles itself Card and bodies itself with its own summary`() {
        val content = NotificationBody.forMessage(message(blocks = listOf(unknownBlock("card", "Your itinerary is ready"))))
        assertEquals(NotificationContent(title = "Card", body = "Your itinerary is ready", markdown = false), content)
    }

    @Test
    fun `a buttons block titles itself Buttons`() {
        val content = NotificationBody.forMessage(message(blocks = listOf(unknownBlock("buttons", "Pick one"))))
        assertEquals(NotificationContent(title = "Buttons", body = "Pick one", markdown = false), content)
    }

    @Test
    fun `a form block posts the fixed title and its own summary as the body`() {
        val content = NotificationBody.forMessage(message(blocks = listOf(formBlock("Push day: 4 exercises to log"))))
        assertEquals(
            NotificationContent(title = "Jarvis needs your input", body = "Push day: 4 exercises to log", markdown = false),
            content,
        )
    }

    @Test
    fun `a form block with a blank summary falls back to its payload title, never a generic line`() {
        // A form's `title` is required by the contract, so unlike a kind this build cannot decode
        // there is always a real word here and the generic sentence is unreachable.
        val content = NotificationBody.forMessage(message(blocks = listOf(formBlock("   "))))
        assertEquals(NotificationContent(title = "Jarvis needs your input", body = "Push day", markdown = false), content)
    }

    @Test
    fun `a block with a blank summary falls back to a generic body, title still its own kind`() {
        val content = NotificationBody.forMessage(message(blocks = listOf(unknownBlock("card", "   "))))
        assertEquals(NotificationContent(title = "Card", body = "Jarvis sent an update", markdown = false), content)
    }

    @Test
    fun `a block with a null summary falls back the same way as a blank one`() {
        val block = UnknownBlock(kind = "card", summary = null)
        val content = NotificationBody.forMessage(message(blocks = listOf(block)))
        assertEquals("Jarvis sent an update", content?.body)
    }

    // --- Nothing to say ---

    @Test
    fun `no text, no attachments, no blocks is skipped entirely`() {
        assertNull(NotificationBody.forMessage(message()))
    }

    @Test
    fun `blank text is treated the same as absent text`() {
        assertNull(NotificationBody.forMessage(message(text = "   ")))
    }

    // --- lineFor: the conversation card's own line, title folded in, markdown reduced ---

    @Test
    fun `lineFor a text message reduces markdown, with no title to fold`() {
        val line = NotificationBody.lineFor(message(text = "**bold** plan"))
        assertEquals("bold plan", line)
    }

    @Test
    fun `lineFor an attachment message carries no title, same body as forMessage`() {
        val line = NotificationBody.lineFor(message(attachments = listOf(image("i1"))))
        assertEquals("📷 Photo", line)
    }

    @Test
    fun `lineFor marks a captioned photo, so the line does not hide what arrived`() {
        val line = NotificationBody.lineFor(message(text = "here is the chart", attachments = listOf(image("i1"))))
        // The caption still wins the line — the agent's own words beat a synthesised label — but
        // without the mark this read exactly like a message that carried no photo at all.
        assertEquals("📷 here is the chart", line)
    }

    @Test
    fun `lineFor marks a captioned voice note and a captioned file by their own kinds`() {
        val voice = NotificationBody.lineFor(message(text = "listen to this", attachments = listOf(audio())))
        val doc = NotificationBody.lineFor(message(text = "the contract", attachments = listOf(file("f1", "deal.pdf"))))
        assertEquals("🎤 listen to this", voice)
        assertEquals("📎 the contract", doc)
    }

    @Test
    fun `lineFor leaves an uncaptioned attachment line unmarked, since it is already its own label`() {
        // "📷 📷 Photo" would be the mark applied twice — the label already says what it is.
        assertEquals("📷 Photo", NotificationBody.lineFor(message(attachments = listOf(image("i1")))))
        assertEquals("🎤 Voice message", NotificationBody.lineFor(message(attachments = listOf(audio()))))
    }

    @Test
    fun `lineFor a confirmation block folds its fixed title into the line`() {
        val block = ConfirmationBlock(
            payload = ConfirmationPayload(callbackId = "cb1", body = "Delete the file?", title = "Delete Severance?"),
            summary = "Delete the file?",
        )
        val line = NotificationBody.lineFor(message(blocks = listOf(block)))
        assertEquals("Jarvis needs your confirmation: Delete the file?", line)
    }

    @Test
    fun `lineFor a card block folds its own kind-derived title into the line`() {
        val line = NotificationBody.lineFor(message(blocks = listOf(unknownBlock("card", "Your itinerary is ready"))))
        assertEquals("Card: Your itinerary is ready", line)
    }

    @Test
    fun `lineFor returns null for a message with nothing to say, same as forMessage`() {
        assertNull(NotificationBody.lineFor(message()))
    }

    private fun unknownBlock(kind: String, summary: String) = UnknownBlock(kind = kind, summary = summary)

    private fun formBlock(summary: String) = FormBlock(
        payload = FormPayload(
            callbackId = "cb_form",
            title = "Push day",
            rows = listOf(FormRow("Bench press", listOf(NumberFormField("reps", unit = "reps", default = 8.0)))),
        ),
        summary = summary,
    )
}
