package com.jarvis.app.ui.chat.attachments

import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.jarvis.app.data.model.Attachment
import org.junit.Assert.assertArrayEquals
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
 * Also [materializeAttachmentImage] — the copy-out-of-Coil's-cache step Share (and, later, the
 * image saver) reuse — pinned against [FakeCoilCacheReader], never a real
 * [coil3.disk.DiskCache]: this suite only needs to prove the copy-or-no-op logic, not exercise
 * Coil's own LRU machinery.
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

    // ---------------------------------------------------------------- attachmentDiskCacheKey

    @Test
    fun `the disk-cache key is pinned to the image URL itself`() {
        val url = "https://hub.example/v1/attachments/att_1"

        assertEquals(url, attachmentDiskCacheKey(url))
    }

    // ---------------------------------------------------------------- materializeAttachmentImage

    @Test
    fun `an already-present destination is left alone, never touching the Coil cache at all`() {
        val destination = File.createTempFile("already-cached", ".jpg").apply { writeBytes(byteArrayOf(9)) }
        val cache = FakeCoilCacheReader()

        val result = materializeAttachmentImage(destination, cache, "https://hub.example/v1/attachments/att_1")

        assertTrue(result)
        assertEquals(0, cache.callCount)
        destination.delete()
    }

    @Test
    fun `a missing destination is copied out of a matching Coil cache entry`() {
        val url = "https://hub.example/v1/attachments/att_1"
        val bytes = byteArrayOf(1, 2, 3, 4)
        val cache = FakeCoilCacheReader(entries = mapOf(url to bytes))
        val destination = File(File(System.getProperty("java.io.tmpdir"), "materialize-test-${System.nanoTime()}"), "att_1.jpg")

        val result = materializeAttachmentImage(destination, cache, url)

        assertTrue(result)
        assertArrayEquals(bytes, destination.readBytes())
        destination.parentFile?.deleteRecursively()
    }

    @Test
    fun `a Coil cache miss returns false and never creates the destination`() {
        val cache = FakeCoilCacheReader() // nothing cached under any key
        val destination = File(File(System.getProperty("java.io.tmpdir"), "materialize-miss-${System.nanoTime()}"), "att_1.jpg")

        val result = materializeAttachmentImage(destination, cache, "https://hub.example/v1/attachments/att_never_rendered")

        assertFalse(result)
        assertFalse(destination.exists())
    }
}

/**
 * A controllable [CoilCacheReader] — no real Coil-managed disk directory or LRU eviction policy
 * behind it, the same reasoning `FakeAudioEngine`
 * (`data/audio/AudioPlaybackControllerTest.kt`) gives for a real
 * [android.media.MediaPlayer]. [contains] and [copyCachedBytes] are the ONLY capabilities it
 * exposes — there is no network-shaped seam anywhere in its signature, so
 * [materializeAttachmentImage] structurally cannot reach one through it.
 */
private class FakeCoilCacheReader(private val entries: Map<String, ByteArray> = emptyMap()) : CoilCacheReader {
    var callCount = 0
        private set

    override fun contains(key: String): Boolean = key in entries

    override fun copyCachedBytes(key: String, destination: File): Boolean {
        callCount++
        val bytes = entries[key] ?: return false
        destination.parentFile?.mkdirs()
        destination.writeBytes(bytes)
        return true
    }
}
