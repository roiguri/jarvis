package com.jarvis.app.ui.chat.attachments

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The pure box-blur math ([boxBlur], no Android in sight) and the Android decode wrapper
 * ([decodeBlurPreview]) that feeds it real bitmap pixels off the main thread.
 *
 * Robolectric only because [decodeBlurPreview] needs a real `BitmapFactory`/`Base64` — see
 * `MessageCacheTest` for why the SDK is pinned to 34 rather than left to default.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AttachmentBlurTest {

    // ---------------------------------------------------------------- boxBlur (pure)

    @Test
    fun `blurring a uniform-colour image leaves it the same colour, edges included`() {
        val color = (0xFF shl 24) or (0x40 shl 16) or (0x80 shl 8) or 0x20
        val pixels = IntArray(4 * 4) { color }

        val blurred = boxBlur(pixels, width = 4, height = 4, passes = 2)

        assertEquals(pixels.size, blurred.size)
        assertEquals(true, blurred.all { it == color })
    }

    @Test
    fun `a single bright pixel bleeds into its neighbours instead of staying isolated`() {
        val black = 0xFF000000.toInt()
        val white = 0xFFFFFFFF.toInt()
        val pixels = IntArray(3 * 3) { black }
        pixels[4] = white // dead centre of a 3x3 grid

        val blurred = boxBlur(pixels, width = 3, height = 3, passes = 1)

        // The centre no longer stands alone at full white — it's now an average with its
        // (black) neighbours — and at least one neighbour picked up some of its brightness.
        val centreRed = (blurred[4] ushr 16) and 0xFF
        val neighbourRed = (blurred[1] ushr 16) and 0xFF // directly above centre
        assertEquals(true, centreRed < 0xFF)
        assertEquals(true, neighbourRed > 0)
    }

    @Test
    fun `zero passes is a no-op`() {
        val pixels = intArrayOf(1, 2, 3, 4)
        assertEquals(pixels, boxBlur(pixels, width = 2, height = 2, passes = 0))
    }

    @Test
    fun `too small to blur returns the input unchanged rather than crashing`() {
        val pixels = intArrayOf(0xFF000000.toInt())
        assertEquals(pixels, boxBlur(pixels, width = 1, height = 1, passes = 2))
    }

    // ---------------------------------------------------------------- decodeBlurPreview

    // An 8x6 real PNG (a plain gradient, encoded once with Pillow and embedded as a literal —
    // same reasoning as `fake_agent.py`'s own fixtures: real, decodable bytes rather than
    // placeholder content standing in for them).
    private val tinyPngBase64 =
        "iVBORw0KGgoAAAANSUhEUgAAAAgAAAAGCAIAAABxZ0isAAAAGklEQVR4nGNkYGCQYxDBRCwMGiIMDFgQPSQAuoUFXOzPXEYAAAAASUVORK5CYII="

    @Test
    fun `a real blur_preview decodes to a non-null blurred placeholder of the source size`() = runTest {
        val bitmap = decodeBlurPreview(tinyPngBase64)

        assertNotNull(bitmap)
        assertEquals(8, bitmap!!.width)
        assertEquals(6, bitmap.height)
    }

    @Test
    fun `malformed base64 degrades to null rather than throwing`() = runTest {
        // "==" is invalid padding — genuinely rejected by Base64.decode (verified: it throws
        // IllegalArgumentException even under Robolectric), unlike stray punctuation, which
        // Android's own decoder silently ignores. The `runCatching` around it is what turns
        // that throw into the same degrade a missing `blur_preview` gets.
        assertNull(decodeBlurPreview("=="))
    }

    // A "valid base64, but not a real image" case belongs here too (BitmapFactory returning
    // null on undecodable bytes, matching a missing `blur_preview`'s own degrade) — not
    // asserted: Robolectric's non-native Bitmap shadow fakes a successful decode for ANY byte
    // content rather than validating the format, so this path is real on-device and covered
    // by `decodeBlurPreview`'s own null-check, but not provable in this harness.
}
