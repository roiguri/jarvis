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
    fun `a file whose type is a video is drawn as a video, not a chip`() {
        val video = Attachment(id = "att_v", kind = "file", mimeType = "video/mp4", size = 1024)
        assertEquals(AttachmentCellKind.VIDEO, cellKindFor(video))
    }

    @Test
    fun `audio kind maps to the audio player`() {
        assertEquals(AttachmentCellKind.AUDIO, cellKindFor(attachment("audio")))
    }

    @Test
    fun `an unknown future kind also falls through, never a crash`() {
        assertEquals(AttachmentCellKind.UNSUPPORTED, cellKindFor(attachment("video")))
    }

    @Test
    fun `photos and videos are the media a grid and the viewer page through, nothing else`() {
        val media = AttachmentCellKind.entries.filter(::isMediaCell)
        assertEquals(listOf(AttachmentCellKind.IMAGE, AttachmentCellKind.VIDEO), media)
    }
}
