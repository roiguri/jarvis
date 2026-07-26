package com.jarvis.app.ui.chat.attachments

import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.model.Attachment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The download-to-cache naming ([attachmentCacheFile], plain JVM — no Android needed) and the
 * `FileProvider` URI + `ACTION_VIEW` intent [FileAttachmentCell] opens a cached file through
 * (Robolectric, same reasoning as `AttachmentBlurTest` — real `FileProvider`/`Intent` classes).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AttachmentFileCacheTest {

    /** See `CameraCaptureTest.resetFileProviderCache`'s own KDoc — this suite's real-`FileProvider`
     * test shares that authority, so it needs the same reset for the same reason. */
    @Before
    fun resetFileProviderCache() {
        val cacheField = FileProvider::class.java.getDeclaredField("sCache")
        cacheField.isAccessible = true
        (cacheField.get(null) as MutableMap<*, *>).clear()
    }

    private fun attachment(filename: String? = null) =
        Attachment(id = "att_01HXYZ", kind = "file", mimeType = "application/pdf", size = 2048, filename = filename)

    @Test
    fun `the cache file name carries the real extension when a filename is present`() {
        val cacheDir = File("/tmp/cache")

        val file = attachmentCacheFile(cacheDir, attachment("Lease-2026.pdf"))

        assertEquals(File(cacheDir, "attachment_files/att_01HXYZ.pdf"), file)
    }

    @Test
    fun `a missing filename still names the file by attachment id, no extension`() {
        val cacheDir = File("/tmp/cache")

        val file = attachmentCacheFile(cacheDir, attachment())

        assertEquals(File(cacheDir, "attachment_files/att_01HXYZ"), file)
    }

    // ---------------------------------------------------------------- adversarial filenames

    @Test
    fun `a path-traversal filename never nests or escapes the cache directory`() {
        // The uploader-supplied filename is untrusted; its "extension" here is everything
        // after the LAST dot, which lands inside the traversal segment itself
        // ("/etc/passwd") — that must never reach the filesystem call unsanitized.
        val cacheDir = File("/tmp/cache")
        val malicious = attachment(filename = "evil.txt/../../../etc/passwd")

        val file = attachmentCacheFile(cacheDir, malicious)

        assertEquals(File(cacheDir, "attachment_files"), file.parentFile)
        assertFalse(file.name.contains("/"))
        assertFalse(file.path.contains(".."))
    }

    @Test
    fun `a backslash-bearing filename is sanitized the same way`() {
        val cacheDir = File("/tmp/cache")
        val malicious = attachment(filename = "evil.txt\\..\\..\\..\\etc\\passwd")

        val file = attachmentCacheFile(cacheDir, malicious)

        assertEquals(File(cacheDir, "attachment_files"), file.parentFile)
        assertFalse(file.name.contains("\\"))
        assertFalse(file.name.contains("/"))
    }

    @Test
    fun `the FileProvider URI is a content URI and the intent carries the right MIME`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val cached = attachmentCacheFile(context.cacheDir, attachment("Lease-2026.pdf"))
        cached.parentFile?.mkdirs()
        cached.writeText("not a real pdf, just bytes for the test")

        val uri = attachmentFileProviderUri(context, cached)
        assertEquals("content", uri.scheme)

        val intent = viewFileIntent(uri, "application/pdf")
        assertEquals(android.content.Intent.ACTION_VIEW, intent.action)
        assertEquals(uri, intent.data)
        assertEquals("application/pdf", intent.type)
        assertTrue(intent.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)

        cached.delete()
    }
}
