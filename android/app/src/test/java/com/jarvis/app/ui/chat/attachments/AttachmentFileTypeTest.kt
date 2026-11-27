package com.jarvis.app.ui.chat.attachments

import com.jarvis.app.data.model.Attachment
import org.junit.Assert.assertEquals
import org.junit.Test

/** The type→(label, tint) mapping [FileAttachmentCell] paints its icon from, pinned per kind. */
class AttachmentFileTypeTest {

    private fun attachment(mimeType: String, filename: String? = null) =
        Attachment(id = "att_1", kind = "file", mimeType = mimeType, size = 1024, filename = filename)

    @Test
    fun `a PDF mime type with no filename labels PDF and tints PDF`() {
        val info = fileTypeInfo(attachment("application/pdf"))

        assertEquals(FileTypeInfo("PDF", FileTypeTint.PDF), info)
    }

    @Test
    fun `a pdf extension wins over an octet-stream mime type`() {
        val info = fileTypeInfo(attachment("application/octet-stream", filename = "Lease-2026.pdf"))

        assertEquals(FileTypeInfo("PDF", FileTypeTint.PDF), info)
    }

    @Test
    fun `a video mime type with a matching extension labels the extension and tints VIDEO`() {
        val info = fileTypeInfo(attachment("video/mp4", filename = "clip.mp4"))

        assertEquals(FileTypeInfo("MP4", FileTypeTint.VIDEO), info)
    }

    @Test
    fun `a known video extension tints VIDEO even off a generic mime type`() {
        val info = fileTypeInfo(attachment("application/octet-stream", filename = "movie.mkv"))

        assertEquals(FileTypeInfo("MKV", FileTypeTint.VIDEO), info)
    }

    @Test
    fun `a generic mime type with a filename labels the extension and tints GENERIC`() {
        val info = fileTypeInfo(attachment("application/zip", filename = "archive.zip"))

        assertEquals(FileTypeInfo("ZIP", FileTypeTint.GENERIC), info)
    }

    @Test
    fun `an uninformative mime type with no filename falls back to a generic FILE label`() {
        val info = fileTypeInfo(attachment("application/octet-stream"))

        assertEquals(FileTypeInfo("FILE", FileTypeTint.GENERIC), info)
    }

    @Test
    fun `a present filename is shown as-is`() {
        assertEquals("Lease-2026.pdf", displayFileName(attachment("application/pdf", "Lease-2026.pdf"), "PDF"))
    }

    @Test
    fun `a missing filename falls back to a type-based name, never blank`() {
        assertEquals("PDF file", displayFileName(attachment("application/pdf"), "PDF"))
    }

    @Test
    fun `an unusually long mime subtype is capped rather than overflowing the icon`() {
        // A real-world docx-family subtype, well past what a 42dp icon can hold.
        val info = fileTypeInfo(attachment("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))

        assertEquals(4, info.label.length)
        assertEquals("VND.", info.label)
    }

    @Test
    fun `fileExtension reads the substring after the last dot`() {
        assertEquals("pdf", fileExtension("Lease-2026.pdf"))
        assertEquals("gz", fileExtension("archive.tar.gz"))
    }

    @Test
    fun `fileExtension is null for a filename with no dot, or no filename at all`() {
        assertEquals(null, fileExtension("README"))
        assertEquals(null, fileExtension(null))
    }

    // ---------------------------------------------------------------- the raw (mimeType, filename) overload
    //
    // A local pick (`PendingAttachment`) has no `Attachment` to read this off — its own mime type
    // and filename go straight into the same derivation the [Attachment] overload above delegates
    // to, so a document chip staged in the composer tints and labels itself exactly the way the
    // same file would once it is a hub-confirmed attachment.

    @Test
    fun `the raw overload derives the same type info the Attachment overload does`() {
        assertEquals(FileTypeInfo("PDF", FileTypeTint.PDF), fileTypeInfo("application/pdf", "Lease-2026.pdf"))
    }

    @Test
    fun `the raw overload's filename fallback matches the Attachment overload's`() {
        assertEquals("PDF file", displayFileName(filename = null, typeLabel = "PDF"))
        assertEquals("Lease-2026.pdf", displayFileName(filename = "Lease-2026.pdf", typeLabel = "PDF"))
    }
}
