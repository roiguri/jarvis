package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.Attachment
import org.junit.Assert.assertEquals
import org.junit.Test

/** The kind→cell mapping [AttachmentSlot] switches on. */
class AttachmentCellKindTest {

    private fun attachment(kind: String) =
        Attachment(id = "att_1", kind = kind, mimeType = "x/y", size = 1024)

    @Test
    fun `image kind maps to the image cell`() {
        assertEquals(AttachmentCellKind.IMAGE, cellKindFor(attachment("image")))
    }

    @Test
    fun `file kind maps to the file chip`() {
        assertEquals(AttachmentCellKind.FILE, cellKindFor(attachment("file")))
    }

    @Test
    fun `audio still falls through to the unsupported placeholder — its player is a later feature`() {
        assertEquals(AttachmentCellKind.UNSUPPORTED, cellKindFor(attachment("audio")))
    }

    @Test
    fun `an unknown future kind also falls through, never a crash`() {
        assertEquals(AttachmentCellKind.UNSUPPORTED, cellKindFor(attachment("video")))
    }
}
