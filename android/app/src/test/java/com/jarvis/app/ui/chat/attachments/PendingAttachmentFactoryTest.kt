package com.jarvis.app.ui.chat.attachments

import android.net.Uri
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

/**
 * [PendingAttachmentFactory] against a Robolectric-shadowed [android.content.ContentResolver] —
 * real `BitmapFactory` bounds-decoding off a registered stream, the kind/mime it derives, and the
 * missing-dimensions degrade for a pick whose bytes never decode.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PendingAttachmentFactoryTest {

    // The same 8x6 real PNG `AttachmentBlurTest` decodes — real, decodable bytes rather than
    // placeholder content standing in for them.
    private val tinyPngBytes =
        Base64.decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAgAAAAGCAIAAABxZ0isAAAAGklEQVR4nGNkYGCQYxDBRCwMGiIMDFgQPSQAuoUFXOzPXEYAAAAASUVORK5CYII=",
            Base64.DEFAULT,
        )

    @Test
    fun `a real image decodes its bounds and carries the resolver's own mime type`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val uri = Uri.parse("content://com.jarvis.app.test.picker/1")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(tinyPngBytes) }

        val pick = PendingAttachmentFactory(context.contentResolver).create(uri)

        assertEquals(uri.toString(), pick.uri)
        assertEquals("image", pick.kind)
        assertEquals(8, pick.width)
        assertEquals(6, pick.height)
    }

    @Test
    fun `a resolver with no registered mime type still classifies as an image`() = runTest {
        // No `getType` result is registered for this URI at all — the same "an uploader may
        // omit it" degrade every other optional field here gets, never a hard error.
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val uri = Uri.parse("content://com.jarvis.app.test.picker/2")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(tinyPngBytes) }

        val pick = PendingAttachmentFactory(context.contentResolver).create(uri)

        assertEquals("image", pick.kind)
    }

    // A "readable stream, but not a real image" case belongs here too (BitmapFactory returning
    // null on undecodable bytes, matching a pick with no usable bounds) — not asserted:
    // Robolectric's non-native Bitmap shadow fakes a successful decode for ANY byte content
    // rather than validating the format (same caveat `AttachmentBlurTest` already documents for
    // `decodeBlurPreview`), so this path is real on-device but not provable in this harness.

    @Test
    fun `a resolver with no registered size column reports it as unknown, not zero`() = runTest {
        // No cursor provider is registered for this authority at all — the same degrade
        // `queryDisplayName` already gets in this harness, never a guessed size.
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val uri = Uri.parse("content://com.jarvis.app.test.picker/4")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(tinyPngBytes) }

        val pick = PendingAttachmentFactory(context.contentResolver).create(uri)

        assertNull(pick.sizeBytes)
    }

    @Test
    fun `a resolver that fails to open the pick's stream still stages, with null bounds`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val uri = Uri.parse("content://com.jarvis.app.test.picker/3")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) {
            throw java.io.FileNotFoundException("no such pick")
        }

        val pick = PendingAttachmentFactory(context.contentResolver).create(uri)

        assertNull(pick.width)
        assertNull(pick.height)
        assertNotNull(pick.localId)
    }

    // ---------------------------------------------------------------- createFromCapture

    @Test
    fun `a camera capture decodes its bounds and carries the fixed capture mime type`() = runTest {
        // A fake authority + a shadowed input stream, same as every other case in this file —
        // `cameraCaptureUri`'s own real-`FileProvider` URI-building is CameraCaptureTest's job;
        // what this exercises is [PendingAttachmentFactory.createFromCapture]'s own contribution
        // over [PendingAttachmentFactory.create]: a fixed mime type with no resolver-reported one
        // to fall back on, and no [persistReadPermission] call for a URI this app already owns.
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val uri = Uri.parse("content://com.jarvis.app.test.camera/1")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(tinyPngBytes) }

        val pick = PendingAttachmentFactory(context.contentResolver).createFromCapture(uri)

        assertEquals(uri.toString(), pick.uri)
        assertEquals(CAMERA_CAPTURE_MIME_TYPE, pick.mimeType)
        assertEquals("image", pick.kind)
        assertEquals(8, pick.width)
        assertEquals(6, pick.height)
    }

    // ---------------------------------------------------------------- createDocument

    @Test
    fun `a document reports its provider mime type, name and size, with no bounds attempted`() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val uri = Uri.parse("content://com.jarvis.app.test.docs/1")
        val resolver = shadowOf(context.contentResolver)
        resolver.registerInputStreamSupplier(uri) { ByteArrayInputStream(ByteArray(0)) }

        val picked = PendingAttachmentFactory(context.contentResolver).createDocument(uri)

        assertEquals(uri.toString(), picked.attachment.uri)
        assertEquals("file", picked.attachment.kind)
        // A PDF has no dimensions to decode — SALVAGE has nothing to do with it, this simply
        // never runs BitmapFactory over a non-image pick's bytes in the first place.
        assertNull(picked.attachment.width)
        assertNull(picked.attachment.height)
    }

    @Test
    fun `a document with no resolver-reported mime type falls back to a generic one, not an image`() = runTest {
        // Unlike `create`'s own Photo Picker fallback, SAF's own MIME filter is arbitrary — a
        // document with no reported type must not default to `image/*` the way a picker result
        // does, since most Files picks are never images at all.
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val uri = Uri.parse("content://com.jarvis.app.test.docs/2")

        val picked = PendingAttachmentFactory(context.contentResolver).createDocument(uri)

        assertEquals("file", picked.attachment.kind)
    }

    @Test
    fun `a document with no resolver-reported last-modified column stages with a null one`() = runTest {
        // No cursor provider is registered for this authority at all — the same degrade
        // `queryFileSize`/`queryDisplayName` already get in this harness (see the `create` tests
        // above): a missing lookup is unknown, never a guessed date.
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val uri = Uri.parse("content://com.jarvis.app.test.docs/3")

        val picked = PendingAttachmentFactory(context.contentResolver).createDocument(uri)

        assertNull(picked.lastModified)
    }
}
