package com.jarvis.app.data.chat

import com.jarvis.app.data.model.protocolJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * `MessageDto.attachments` decoding: the `Attachment` shape off the wire (CONTRACT.md), and
 * how a message with one degrades when the uploader omitted the image-only fields.
 *
 * A pure-JVM test, like [MessageDtoTest] — `kotlinx.serialization` over a string, no Room.
 */
class AttachmentDtoTest {

    private fun decode(json: String): MessageDto =
        protocolJson.decodeFromString(MessageDto.serializer(), json)

    @Test
    fun `an image attachment decodes kind, dimensions, and blur_preview`() {
        val json = """
            {"id":40,"role":"assistant","text":null,"client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "attachments":[{"id":"att_01HZQK1234567890ABCDEFGH","kind":"image",
               "mime_type":"image/jpeg","size":2485,"width":240,"height":160,
               "blur_preview":"UklGRlYAAABXRUJQVlA4"}]}
        """.trimIndent()

        val msg = decode(json).toMessage()

        assertEquals(1, msg.attachments.size)
        val attachment = msg.attachments.single()
        assertEquals("att_01HZQK1234567890ABCDEFGH", attachment.id)
        assertEquals("image", attachment.kind)
        assertEquals("image/jpeg", attachment.mimeType)
        assertEquals(240, attachment.width)
        assertEquals(160, attachment.height)
        assertEquals("UklGRlYAAABXRUJQVlA4", attachment.blurPreview)
    }

    @Test
    fun `an audio attachment decodes duration_ms alongside size`() {
        val json = """
            {"id":44,"role":"assistant","text":null,"client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "attachments":[{"id":"att_01HZQK1234567890ABCDEFGJ","kind":"audio",
               "mime_type":"audio/mp4","size":30000,"duration_ms":4200}]}
        """.trimIndent()

        val attachment = decode(json).toMessage().attachments.single()

        assertEquals("att_01HZQK1234567890ABCDEFGJ", attachment.id)
        assertEquals("audio", attachment.kind)
        assertEquals(30000, attachment.size)
        assertEquals(4200, attachment.durationMs)
    }

    @Test
    fun `a missing duration_ms decodes to null, not a decode failure`() {
        val json = """
            {"id":47,"role":"assistant","text":null,"client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "attachments":[{"id":"att_01HZQK1234567890ABCDEFGM","kind":"audio",
               "mime_type":"audio/mp4","size":30000}]}
        """.trimIndent()

        assertNull(decode(json).toMessage().attachments.single().durationMs)
    }

    @Test
    fun `a filename decodes when the uploader sent one`() {
        val json = """
            {"id":45,"role":"assistant","text":null,"client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "attachments":[{"id":"att_01HZQK1234567890ABCDEFGK","kind":"file",
               "mime_type":"application/pdf","size":123456,"filename":"Lease-2026.pdf"}]}
        """.trimIndent()

        assertEquals("Lease-2026.pdf", decode(json).toMessage().attachments.single().filename)
    }

    @Test
    fun `a missing filename decodes to null, not a decode failure`() {
        val json = """
            {"id":46,"role":"assistant","text":null,"client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "attachments":[{"id":"att_01HZQK1234567890ABCDEFGL","kind":"file",
               "mime_type":"application/pdf","size":123456}]}
        """.trimIndent()

        assertNull(decode(json).toMessage().attachments.single().filename)
    }

    @Test
    fun `a message with no attachments key decodes to an empty list, not a failure`() {
        val json = """
            {"id":41,"role":"assistant","text":"hello","client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z"}
        """.trimIndent()

        assertEquals(emptyList<Any>(), decode(json).toMessage().attachments)
    }

    @Test
    fun `an image missing width, height, and blur_preview degrades to nulls, not a decode failure`() {
        // architecture §5: an uploader that omits the image-only fields degrades to
        // placeholder-then-measure for that one image, never a hard error.
        val json = """
            {"id":42,"role":"assistant","text":null,"client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "attachments":[{"id":"att_01HZQK1234567890ABCDEFGH","kind":"image",
               "mime_type":"image/png","size":900}]}
        """.trimIndent()

        val attachment = decode(json).toMessage().attachments.single()

        assertNull(attachment.width)
        assertNull(attachment.height)
        assertNull(attachment.blurPreview)
    }

    @Test
    fun `a non-image kind decodes unchanged for the kind-to-cell mapping to read`() {
        val json = """
            {"id":43,"role":"assistant","text":null,"client_msg_id":null,
             "created_at":"2026-07-11T12:00:00Z",
             "attachments":[{"id":"att_01HZQK1234567890ABCDEFGI","kind":"file",
               "mime_type":"application/pdf","size":5000}]}
        """.trimIndent()

        assertEquals("file", decode(json).toMessage().attachments.single().kind)
    }
}
