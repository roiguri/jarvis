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
 * Coil's own LRU machinery. And [coilCacheReader] itself, over a counting supplier rather than
 * a real [coil3.disk.DiskCache]: it only needs to prove the supplier stays untouched until
 * [CoilCacheReader.contains]/[CoilCacheReader.copyCachedBytes] actually run, which a JVM test can
 * observe directly — whether that lands on the right thread at runtime is not.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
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
    fun `the cache file keeps its real name, inside its own id folder`() {
        val cacheDir = File("/tmp/cache")

        val file = attachmentCacheFile(cacheDir, attachment("Lease-2026.pdf"))

        assertEquals(File(cacheDir, "attachment_files/att_01HXYZ/Lease-2026.pdf"), file)
    }

    @Test
    fun `a missing filename still names the file by attachment id, no extension`() {
        val cacheDir = File("/tmp/cache")

        val file = attachmentCacheFile(cacheDir, attachment())

        assertEquals(File(cacheDir, "attachment_files/att_01HXYZ/att_01HXYZ"), file)
    }

    // ---------------------------------------------------------------- adversarial filenames

    @Test
    fun `a path-traversal filename never nests or escapes its own attachment folder`() {
        // The uploader-supplied filename is untrusted; everything before the last "/" —
        // the traversal segments included — is a directory component and must never survive
        // into the single path segment this file name becomes.
        val cacheDir = File("/tmp/cache")
        val malicious = attachment(filename = "evil.txt/../../../etc/passwd")

        val file = attachmentCacheFile(cacheDir, malicious)

        assertEquals(File(cacheDir, "attachment_files/att_01HXYZ"), file.parentFile)
        assertEquals("passwd", file.name)
        assertFalse(file.path.contains(".."))
    }

    @Test
    fun `a backslash-bearing filename is sanitized the same way`() {
        val cacheDir = File("/tmp/cache")
        val malicious = attachment(filename = "evil.txt\\..\\..\\..\\etc\\passwd")

        val file = attachmentCacheFile(cacheDir, malicious)

        assertEquals(File(cacheDir, "attachment_files/att_01HXYZ"), file.parentFile)
        assertEquals("passwd", file.name)
        assertFalse(file.name.contains("\\"))
        assertFalse(file.name.contains("/"))
    }

    @Test
    fun `a name that is only traversal segments falls back to the attachment id`() {
        val cacheDir = File("/tmp/cache")

        assertEquals(
            File(cacheDir, "attachment_files/att_01HXYZ/att_01HXYZ"),
            attachmentCacheFile(cacheDir, attachment("..")),
        )
        assertEquals(
            File(cacheDir, "attachment_files/att_01HXYZ/att_01HXYZ"),
            attachmentCacheFile(cacheDir, attachment(".")),
        )
    }

    @Test
    fun `an empty filename falls back to the attachment id, same as a missing one`() {
        val cacheDir = File("/tmp/cache")

        assertEquals(
            File(cacheDir, "attachment_files/att_01HXYZ/att_01HXYZ"),
            attachmentCacheFile(cacheDir, attachment("")),
        )
    }

    @Test
    fun `a name that is only unsafe characters falls back to the attachment id`() {
        val cacheDir = File("/tmp/cache")
        // Every character here is an ASCII control code (embedded NULs among them) — nothing
        // survives sanitizing, so this must degrade exactly like an empty name.
        val onlyControlChars = attachment("\u0000\u0000\u0001\u0007")

        val file = attachmentCacheFile(cacheDir, onlyControlChars)

        assertEquals(File(cacheDir, "attachment_files/att_01HXYZ/att_01HXYZ"), file)
    }

    @Test
    fun `a name that is only an extension survives as its own dotfile`() {
        val cacheDir = File("/tmp/cache")

        val file = attachmentCacheFile(cacheDir, attachment(".pdf"))

        // ".pdf" is a legitimate single path segment (a hidden file), never `.` or `..`
        // themselves, so it is not the fallback case above.
        assertEquals(File(cacheDir, "attachment_files/att_01HXYZ/.pdf"), file)
    }

    @Test
    fun `a legitimate non-ASCII filename survives intact`() {
        val cacheDir = File("/tmp/cache")
        val hebrewName = "חשבונית.pdf" // "my accounts.pdf"

        val file = attachmentCacheFile(cacheDir, attachment(hebrewName))

        assertEquals(File(cacheDir, "attachment_files/att_01HXYZ/$hebrewName"), file)
    }

    @Test
    fun `an over-long multi-byte name is truncated to the filesystem's byte limit, extension kept`() {
        val cacheDir = File("/tmp/cache")
        // Each "א" (Hebrew aleph) costs 2 UTF-8 bytes — 200 of them is 400 bytes, well past
        // the 255-byte filesystem cap, and never divides evenly at every byte boundary.
        val longName = "א".repeat(200) + ".pdf"

        val file = attachmentCacheFile(cacheDir, attachment(longName))

        assertTrue(file.name.endsWith(".pdf"))
        assertTrue(file.name.toByteArray(Charsets.UTF_8).size <= 255)
        // Truncation lands on a whole code point — re-encoding what survived must round-trip
        // without the replacement character a split surrogate/UTF-8 sequence would produce.
        assertFalse(file.name.contains('�'))
    }

    @Test
    fun `an early dot never lets everything after it escape the byte cap as an uncapped extension`() {
        val cacheDir = File("/tmp/cache")
        // A single early dot, then 300 dot-free bytes — read naively, "the extension" is
        // nearly the whole name and would otherwise survive whole no matter its size.
        val name = "a." + "b".repeat(300)

        val file = attachmentCacheFile(cacheDir, attachment(name))

        assertTrue(
            "total name length must stay within the filesystem's byte cap",
            file.name.toByteArray(Charsets.UTF_8).size <= 255,
        )
    }

    @Test
    fun `the resolved path never lands outside its own attachment folder`() {
        val cacheDir = File("/tmp/cache")
        val names = listOf(
            "Lease-2026.pdf", "..", ".", "", "evil.txt/../../../etc/passwd",
            "evil.txt\\..\\..\\..\\etc\\passwd", ".pdf", "\u0000\u0000",
        )

        for (name in names) {
            val file = attachmentCacheFile(cacheDir, attachment(name))
            val folder = File(cacheDir, "attachment_files/att_01HXYZ")
            assertEquals("filename '$name' escaped its folder", folder, file.parentFile)
        }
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

    // ---------------------------------------------------------------- coilCacheReader

    @Test
    fun `building the reader never resolves the disk cache — only contains or copyCachedBytes does`() {
        var resolveCount = 0
        val reader = coilCacheReader {
            resolveCount++
            null
        }

        assertEquals(0, resolveCount)

        reader.contains("some-key")
        assertEquals(1, resolveCount)

        reader.copyCachedBytes("some-key", File.createTempFile("coil-reader-test", ".tmp"))
        assertEquals(2, resolveCount)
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
