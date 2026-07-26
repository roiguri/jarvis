package com.jarvis.app.ui.chat.attachments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The file chip's byte→human-size formatter — no Android in sight, so a plain JVM test. */
class AttachmentSizeFormatTest {

    @Test
    fun `under 1 KB shows raw bytes`() {
        assertEquals("0 B", formatAttachmentSize(0))
        assertEquals("512 B", formatAttachmentSize(512))
        assertEquals("1023 B", formatAttachmentSize(1023))
    }

    @Test
    fun `under 1 MB rounds to whole kilobytes`() {
        assertEquals("1 KB", formatAttachmentSize(1024))
        // The design's own example: 340 KB.
        assertEquals("340 KB", formatAttachmentSize(340 * 1024))
    }

    @Test
    fun `1 MB and over shows one decimal place of megabytes`() {
        assertEquals("1.0 MB", formatAttachmentSize(1024 * 1024))
        // The design's own example: 1.2 MB.
        assertEquals("1.2 MB", formatAttachmentSize(1_258_291))
    }

    // ---------------------------------------------------------------- the nullable Long overload
    //
    // A local pick's own `sizeBytes` (a provider's `SIZE` column) is a `Long?`, unlike the wire
    // `Attachment.size` this file's other tests format — never guessed at when the provider
    // never reported one.

    @Test
    fun `a null byte count formats to null, never a guessed size`() {
        assertNull(formatAttachmentSize(null))
    }

    @Test
    fun `a known Long byte count formats the same as the Int overload`() {
        assertEquals("1.2 MB", formatAttachmentSize(1_258_291L))
    }
}
