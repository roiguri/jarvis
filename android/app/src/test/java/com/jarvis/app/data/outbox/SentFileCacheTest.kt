package com.jarvis.app.data.outbox

import com.jarvis.app.data.model.Attachment
import com.jarvis.app.data.network.AttachmentUploadSource
import com.jarvis.app.ui.chat.attachments.attachmentCacheFile
import com.jarvis.app.ui.chat.attachments.localFileUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.nio.file.Files

/**
 * Where a sent `file`-kind attachment's bytes end up, and — the part that matters — whether the
 * source survives. Moving what the app owns is what stops one file being stored three times and
 * leaving a copy that `MessageCache.discard` cannot reach.
 */
class SentFileCacheTest {

    private val cacheRoot = Files.createTempDirectory("sent-file").toFile()
    private val attachment = Attachment(id = "att_1", kind = "file", mimeType = "application/pdf", size = 5)

    private fun sourceFile(name: String = "notes.pdf", bytes: ByteArray = "hello".toByteArray()): File =
        File(cacheRoot, "shared_streams/local/$name").apply {
            parentFile?.mkdirs()
            writeBytes(bytes)
        }

    private fun cacheFor(source: (String) -> InputStream) = SentFileCache(
        cacheDir = { cacheRoot },
        attachmentSource = object : AttachmentUploadSource {
            override fun open(uri: String): InputStream = source(uri)
        },
    )

    @Test
    fun `bytes the app owns are moved, leaving nothing behind`() {
        val source = sourceFile()
        val cache = cacheFor { error("an owned file must never be read through the resolver") }

        cache.promote(localFileUri(source), attachment)

        assertFalse("the source is gone once it has been moved", source.exists())
        assertEquals("hello", attachmentCacheFile(cacheRoot, attachment).readText())
    }

    @Test
    fun `bytes the app does not own are copied, leaving the original alone`() {
        val cache = cacheFor { ByteArrayInputStream("hello".toByteArray()) }

        cache.promote("content://com.android.providers.media/document/42", attachment)

        assertEquals("hello", attachmentCacheFile(cacheRoot, attachment).readText())
    }

    @Test
    fun `an unreadable source leaves no half-written file to mistake for a cache hit`() {
        val cache = cacheFor { throw FileNotFoundException("gone") }

        cache.promote("content://somewhere/1", attachment)

        assertFalse(attachmentCacheFile(cacheRoot, attachment).exists())
        assertTrue(
            "no temp file may survive a failed copy",
            attachmentCacheFile(cacheRoot, attachment).parentFile?.listFiles().orEmpty().isEmpty(),
        )
    }

    @Test
    fun `a promote never throws, whatever the source does`() {
        val cache = cacheFor { error("boom") }

        cache.promote("content://somewhere/1", attachment)
    }

    @Test
    fun `an owned source that has already vanished falls back to the copy path`() {
        val missing = File(cacheRoot, "shared_streams/gone/notes.pdf")
        val cache = cacheFor { ByteArrayInputStream("recovered".toByteArray()) }

        cache.promote(localFileUri(missing), attachment)

        assertEquals("recovered", attachmentCacheFile(cacheRoot, attachment).readText())
    }
}
