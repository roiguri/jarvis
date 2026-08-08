package com.jarvis.app.data.composer

import com.jarvis.app.data.model.PendingAttachment
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which surface a shared bundle opens into. One share becomes one message and a message stages on
 * one surface, so this is decided from the whole bundle rather than per attachment.
 */
class ShareLandingTest {

    private fun shared(id: String, kind: String) = PendingAttachment(
        localId = id,
        uri = "file:///cache/shared_streams/$id/f",
        mimeType = if (kind == "image") "image/jpeg" else "application/pdf",
        kind = kind,
    )

    @Test
    fun `one image opens the preview`() {
        assertEquals(ComposerLanding.Preview, shareLanding(listOf(shared("a", "image"))))
    }

    @Test
    fun `several images open the preview together`() {
        val images = (1..4).map { shared("$it", "image") }

        assertEquals(ComposerLanding.Preview, shareLanding(images))
    }

    @Test
    fun `a document stages as a chip`() {
        assertEquals(ComposerLanding.Chips, shareLanding(listOf(shared("a", "file"))))
    }

    @Test
    fun `a mixture is not sent to the image carousel`() {
        val mixed = listOf(shared("a", "image"), shared("b", "file"))

        assertEquals(ComposerLanding.Chips, shareLanding(mixed))
    }

    @Test
    fun `an audio clip stages as a chip rather than opening an image carousel`() {
        assertEquals(ComposerLanding.Chips, shareLanding(listOf(shared("a", "audio"))))
    }

    @Test
    fun `nothing accepted never opens an empty carousel`() {
        assertEquals(ComposerLanding.Chips, shareLanding(emptyList()))
    }
}
