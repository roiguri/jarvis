package com.jarvis.app.data.attachments

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The real [mediaStoreWriter] — the one Android touchpoint [AttachmentSaverTest] deliberately
 * never exercises, standing in [FakeMediaStoreWriter] instead. Robolectric, not a plain JVM test:
 * unlike [android.content.Intent]/`FileProvider` (`AttachmentFileCacheTest`, `CameraCaptureTest`),
 * this needs a working `content://media` provider actually behind the resolver — Robolectric ships
 * one, so a real insert + write + read-back is provable here without a device. Covers all three
 * [SaveDestination] collections — `MediaColumns` is shared across them, but the collection URI and
 * the relative path it lands under are not, and only a real insert against each real table proves
 * the routing actually reaches the right one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MediaStoreWriterTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val writer = mediaStoreWriter(context)

    /** Every row this suite inserts, by its own display name, read back from [collection] rather
     * than trusting [insert]'s own `true` — a bug that reports success without actually landing
     * bytes (or leaves the row pending forever) would show up here. */
    private fun findRow(collection: Uri, displayName: String, expectedRelativePath: String): ByteArray? {
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH)
        context.contentResolver.query(
            collection,
            projection,
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf(displayName),
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
            // Trimmed: a real device's MediaProvider normalizes RELATIVE_PATH to always carry a
            // trailing slash, but Robolectric's shadow provider hands back exactly what was
            // written, no trailing slash added — a shadow simplification, not something this
            // suite is pinning about the real provider's own behaviour.
            val relativePath = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH))
            assertEquals(expectedRelativePath, relativePath?.trimEnd('/'))
            val uri = ContentUris.withAppendedId(collection, id)
            return context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }
        return null
    }

    @Test
    fun `a real insert lands the exact bytes under Pictures Jarvis`() {
        val source = File.createTempFile("probe", ".jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        val result = writer.insert(source, "probe.jpg", "image/jpeg", SaveDestination.IMAGES)

        assertTrue(result)
        val bytes = findRow(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "probe.jpg", "Pictures/Jarvis")
        assertEquals(listOf<Byte>(1, 2, 3, 4), bytes?.toList())
        source.delete()
    }

    @Test
    fun `a real insert lands the exact bytes under Movies Jarvis`() {
        val source = File.createTempFile("probe", ".mp4").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }

        val result = writer.insert(source, "probe.mp4", "video/mp4", SaveDestination.VIDEO)

        assertTrue(result)
        val bytes = findRow(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "probe.mp4", "Movies/Jarvis")
        assertEquals(listOf<Byte>(5, 6, 7, 8), bytes?.toList())
        source.delete()
    }

    @Test
    fun `a real insert lands the exact bytes flat under Download, no subfolder`() {
        val source = File.createTempFile("probe", ".pdf").apply { writeBytes(byteArrayOf(9, 10, 11)) }

        val result = writer.insert(source, "probe.pdf", "application/pdf", SaveDestination.DOWNLOADS)

        assertTrue(result)
        val bytes = findRow(MediaStore.Downloads.EXTERNAL_CONTENT_URI, "probe.pdf", "Download")
        assertEquals(listOf<Byte>(9, 10, 11), bytes?.toList())
        source.delete()
    }

    @Test
    fun `a source that vanishes before the copy leaves no row behind`() {
        val source = File(context.cacheDir, "never-written-${System.nanoTime()}.jpg")
        check(!source.exists())

        val result = writer.insert(source, "ghost.jpg", "image/jpeg", SaveDestination.IMAGES)

        assertFalse("a copy with nothing to read from must fail, not insert an empty row", result)
        assertNull(
            "a failed copy must not leave a half-written (or empty) row behind",
            findRow(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "ghost.jpg", "Pictures/Jarvis"),
        )
    }
}
