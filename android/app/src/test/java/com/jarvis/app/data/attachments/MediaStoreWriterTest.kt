package com.jarvis.app.data.attachments

import android.content.ContentUris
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
 * one, so a real insert + write + read-back is provable here without a device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaStoreWriterTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val writer = mediaStoreWriter(context)

    /** Every row this suite inserts, by its own display name — read back via a fresh query
     * rather than trusting [insertImage]'s own `true`, so a bug that reports success without
     * actually landing bytes (or leaves the row pending forever) would show up here. */
    private fun findRow(displayName: String): Pair<android.net.Uri, ByteArray>? {
        val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.RELATIVE_PATH)
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            "${MediaStore.Images.Media.DISPLAY_NAME} = ?",
            arrayOf(displayName),
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID))
            // Trimmed: a real device's MediaProvider normalizes RELATIVE_PATH to always carry a
            // trailing slash, but Robolectric's shadow provider hands back exactly what was
            // written, no trailing slash added — a shadow simplification, not something this
            // suite is pinning about the real provider's own behaviour.
            val relativePath = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH))
            assertEquals("Pictures/Jarvis", relativePath?.trimEnd('/'))
            val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            return uri to bytes
        }
        return null
    }

    @Test
    fun `a real insert lands the exact bytes under Pictures Jarvis`() {
        val source = File.createTempFile("probe", ".jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }

        val result = writer.insertImage(source, "probe.jpg", "image/jpeg")

        assertTrue(result)
        val row = findRow("probe.jpg")
        assertEquals(listOf<Byte>(1, 2, 3, 4), row?.second?.toList())
        source.delete()
    }

    @Test
    fun `a source that vanishes before the copy leaves no row behind`() {
        val source = File(context.cacheDir, "never-written-${System.nanoTime()}.jpg")
        check(!source.exists())

        val result = writer.insertImage(source, "ghost.jpg", "image/jpeg")

        assertFalse("a copy with nothing to read from must fail, not insert an empty row", result)
        assertNull("a failed copy must not leave a half-written (or empty) row behind", findRow("ghost.jpg"))
    }
}
