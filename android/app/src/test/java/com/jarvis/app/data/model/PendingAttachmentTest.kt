package com.jarvis.app.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

/** The mime→kind mapping [PendingAttachment] labels a pick with, and the pre-per-pick-work cap
 * ([capPicks]) that keeps a bundle from ever exceeding the per-message limit. */
class PendingAttachmentTest {

    // ---------------------------------------------------------------- attachmentKindForMime

    @Test
    fun `an image mime type maps to the image kind`() {
        assertEquals("image", attachmentKindForMime("image/jpeg"))
    }

    @Test
    fun `an audio mime type maps to the audio kind`() {
        assertEquals("audio", attachmentKindForMime("audio/ogg"))
    }

    @Test
    fun `anything else falls back to the file kind`() {
        assertEquals("file", attachmentKindForMime("application/pdf"))
    }

    // ---------------------------------------------------------------- capPicks

    @Test
    fun `a pick list at or under the cap passes through unchanged`() {
        val picks = (1..MAX_ATTACHMENTS_PER_MESSAGE).toList()
        assertEquals(picks, capPicks(picks))
    }

    @Test
    fun `a pick list over the cap is truncated to it, keeping the first picks`() {
        val picks = (1..(MAX_ATTACHMENTS_PER_MESSAGE + 5)).toList()
        assertEquals((1..MAX_ATTACHMENTS_PER_MESSAGE).toList(), capPicks(picks))
    }

    @Test
    fun `an empty pick list stays empty`() {
        assertEquals(emptyList<Int>(), capPicks(emptyList<Int>()))
    }
}
