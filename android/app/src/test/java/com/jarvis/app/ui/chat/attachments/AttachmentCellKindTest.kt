package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.Attachment
import org.junit.Assert.assertEquals
import org.junit.Test

/** The kind→cell mapping [AttachmentSlot] switches on. */
class AttachmentCellKindTest {

    private fun attachment(kind: String) =
        Attachment(id = "att_1", kind = kind, mimeType = "x/y")

    @Test
    fun `image kind maps to the image cell`() {
        assertEquals(AttachmentCellKind.IMAGE, cellKindFor(attachment("image")))
    }

    @Test
    fun `audio and file kinds fall through to the unsupported placeholder for now`() {
        assertEquals(AttachmentCellKind.UNSUPPORTED, cellKindFor(attachment("audio")))
        assertEquals(AttachmentCellKind.UNSUPPORTED, cellKindFor(attachment("file")))
    }

    @Test
    fun `an unknown future kind also falls through, never a crash`() {
        assertEquals(AttachmentCellKind.UNSUPPORTED, cellKindFor(attachment("video")))
    }
}
