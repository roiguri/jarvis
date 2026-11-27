package com.jarvis.app.data.chat

import com.jarvis.app.data.model.Role
import com.jarvis.app.data.model.protocolJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The decode, and the one bug it exists to not repeat.
 *
 * A pure-JVM test — no Robolectric — because this is `kotlinx.serialization` over a string,
 * not SQLite. It decodes representative envelopes rather than a fake, so a protocol drift
 * (a renamed field, a null read as a string) shows up here.
 */
class MessageDtoTest {

    private fun decode(json: String): MessageDto =
        protocolJson.decodeFromString(MessageDto.serializer(), json)

    @Test
    fun `a null client_msg_id decodes to Kotlin null, never a literal null string`() {
        // The historical landmine: a hand-rolled reader turned a JSON null into the string
        // "null", so every assistant reply shared one identity. The library maps it to null.
        val dto = decode(
            """{"id":7,"role":"assistant","text":"hello","client_msg_id":null,"created_at":"2026-07-11T12:00:00Z"}""",
        )

        assertNull(dto.clientMsgId)
        assertNull(dto.toMessage().clientMsgId)
    }

    @Test
    fun `a user message keeps its client_msg_id and role`() {
        val msg = decode(
            """{"id":8,"role":"user","text":"water the plants","client_msg_id":"req-1","created_at":"2026-07-11T12:00:00Z"}""",
        ).toMessage()

        assertEquals("req-1", msg.clientMsgId)
        assertEquals(Role.USER, msg.role)
        assertEquals(8, msg.id)
    }

    @Test
    fun `fields this app does not render do not sink the decode`() {
        // blocks / meta / client_ts / updated_at are all present on the wire and none is read
        // yet — the message must still decode to its text.
        val json = """
            {"id":9,"role":"assistant","text":"done","client_msg_id":null,
             "blocks":[{"kind":"confirmation","callback_id":"x","state":null}],
             "meta":{"foo":"bar"},"client_ts":null,"delivered_at":null,
             "created_at":"2026-07-11T12:00:00Z","updated_at":"2026-07-11T12:00:00Z"}
        """.trimIndent()

        val msg = decode(json).toMessage()

        assertEquals("done", msg.text)
        assertEquals(Role.ASSISTANT, msg.role)
    }

    @Test
    fun `meta reply_to decodes into the message's quote`() {
        val msg = decode(
            """{"id":12,"role":"user","text":"done","client_msg_id":"req-2","created_at":"2026-07-11T12:00:00Z",
             "meta":{"source":"user","reply_to":{"id":7,"role":"assistant","excerpt":"Photo · the shelf",
             "thumbnail":{"attachment_id":"att_1","kind":"video","blur_preview":"AAAA"}}}}""",
        ).toMessage()

        val quote = msg.replyTo!!
        assertEquals(7, quote.id)
        assertEquals("assistant", quote.role)
        assertEquals("Photo · the shelf", quote.excerpt)
        assertEquals("att_1", quote.thumbnail!!.attachmentId)
        assertTrue(quote.thumbnail!!.isVideo)
        assertEquals("AAAA", quote.thumbnail!!.blurPreview)
    }

    @Test
    fun `a message that is not a reply has no quote`() {
        val msg = decode(
            """{"id":13,"role":"user","text":"hi","client_msg_id":"req-3","created_at":"2026-07-11T12:00:00Z","meta":{"source":"user"}}""",
        ).toMessage()

        assertNull(msg.replyTo)
    }

    @Test
    fun `delivered_at decodes as the double-tick signal`() {
        val msg = decode(
            """{"id":11,"role":"user","text":"hi","client_msg_id":"req-1","created_at":"2026-07-11T12:00:00Z","delivered_at":"2026-07-11T12:00:01Z"}""",
        ).toMessage()

        assertEquals("2026-07-11T12:00:01Z", msg.deliveredAt)
    }

    @Test
    fun `a text-less message decodes to empty text rather than crashing`() {
        // Cannot happen in M2 (this app has no other content to carry a message), but the
        // contract allows text: null, so the decode must survive it.
        val msg = decode(
            """{"id":10,"role":"assistant","text":null,"client_msg_id":null,"created_at":"2026-07-11T12:00:00Z"}""",
        ).toMessage()

        assertEquals("", msg.text)
    }
}
