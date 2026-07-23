package com.jarvis.app.ui.chat.attachments

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The attachment fetch URL is built client-side from `base_url` + the id (architecture §6) —
 * the wire never carries a `url` for an attachment, so there is nothing to decode here, only
 * this string join to get right.
 */
class AttachmentUrlTest {

    @Test
    fun `joins base_url and the attachment id under v1 attachments`() {
        assertEquals(
            "https://hub.example/v1/attachments/att_123",
            attachmentUrl("https://hub.example", "att_123"),
        )
    }

    @Test
    fun `a trailing slash on base_url is not doubled`() {
        assertEquals(
            "https://hub.example/v1/attachments/att_123",
            attachmentUrl("https://hub.example/", "att_123"),
        )
    }
}
