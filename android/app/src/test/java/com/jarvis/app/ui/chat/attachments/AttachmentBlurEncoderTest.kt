package com.jarvis.app.ui.chat.attachments

import android.util.Base64
import com.jarvis.app.data.network.AttachmentUploadSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException

/**
 * The encode side of `blur_preview` — [AttachmentBlurEncoder] produces what
 * [decodeBlurPreview] already knows how to read back: a real, undecodable-input-safe base64
 * thumbnail, not a hash. Robolectric only because this needs a real `BitmapFactory` — see
 * `MessageCacheTest` for why the SDK is pinned to 34.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AttachmentBlurEncoderTest {

    private val tinyPngBase64 =
        "iVBORw0KGgoAAAANSUhEUgAAAAgAAAAGCAIAAABxZ0isAAAAGklEQVR4nGNkYGCQYxDBRCwMGiIMDFgQPSQAuoUFXOzPXEYAAAAASUVORK5CYII="

    @Test
    fun `a real image encodes to a non-null base64 string decodeBlurPreview can read back`() = runTest {
        val pngBytes = Base64.decode(tinyPngBase64, Base64.DEFAULT)
        val encoder = AttachmentBlurEncoder(AttachmentUploadSource { ByteArrayInputStream(pngBytes) })

        val encoded = encoder.encode("content://picked/a")

        assertNotNull(encoded)
        // Round-trips through the decoder — the two halves of this field must agree on what
        // they produce and consume.
        assertNotNull(decodeBlurPreview(encoded!!))
    }

    // A "real stream, but not a real image" case belongs here too (BitmapFactory returning
    // null on undecodable bytes, matching a source that cannot even be opened) — not asserted,
    // for the same reason `AttachmentBlurTest` doesn't: Robolectric's non-native Bitmap shadow
    // fakes a successful decode for ANY byte content rather than validating the format. Real
    // on-device, and covered by the `runCatching` this class shares with `decodeBlurPreview`.

    @Test
    fun `a source that cannot open the uri degrades to null rather than throwing`() = runTest {
        val encoder = AttachmentBlurEncoder(AttachmentUploadSource { throw FileNotFoundException("gone") })

        assertNull(encoder.encode("content://picked/c"))
    }

    @Test
    fun `the encoded bytes stay small, a thumbnail rather than the original image`() = runTest {
        val pngBytes = Base64.decode(tinyPngBase64, Base64.DEFAULT)
        val encoder = AttachmentBlurEncoder(AttachmentUploadSource { ByteArrayInputStream(pngBytes) })

        val encoded = encoder.encode("content://picked/a")!!

        // Generous ceiling — the point is "a tiny thumbnail", not pinning an exact byte count
        // that would break on an unrelated JPEG-encoder change.
        assertTrue(Base64.decode(encoded, Base64.DEFAULT).size < 2048)
    }
}
