package com.jarvis.app.ui.chat.attachments

import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fullscreen viewer's zoom transform (clamp, zoom-toward-a-point, pan bounds), its tap
 * gating (retry vs. open), and the two `rememberSaveable` savers that are what keep it open —
 * and zoomed where it was — across a rotation.
 */
class FullscreenImageViewerTest {

    private val saverScope = SaverScope { true }

    // ------------------------------------------------------------------ imageCellTapAction

    @Test
    fun `an error cell retries, never opens the viewer`() {
        assertEquals(ImageCellTapAction.RETRY, imageCellTapAction(isError = true))
    }

    @Test
    fun `any non-error cell opens the viewer`() {
        assertEquals(ImageCellTapAction.OPEN_VIEWER, imageCellTapAction(isError = false))
    }

    // ------------------------------------------------------------------ clampZoomScale

    @Test
    fun `scale never drops below fit`() {
        assertEquals(VIEWER_FIT_SCALE, clampZoomScale(0.3f), 0.001f)
    }

    @Test
    fun `scale never exceeds the pinch ceiling`() {
        assertEquals(VIEWER_MAX_SCALE, clampZoomScale(10f), 0.001f)
    }

    @Test
    fun `an in-band scale passes through unchanged`() {
        assertEquals(2.5f, clampZoomScale(2.5f), 0.001f)
    }

    // ------------------------------------------------------------------ zoomToward

    @Test
    fun `zooming toward a point off-center keeps that point fixed on screen`() {
        // 400x400 viewport, center (200,200); tapping at (300,200) — 100px right of center —
        // and doubling scale from fit must shift the offset left by exactly that 100px*(scale
        // ratio - 1), or the tapped point would visibly slide instead of staying under the tap.
        val result = zoomToward(
            current = ImageZoomTransform(scale = 1f, offset = Offset.Zero),
            focalPoint = Offset(300f, 200f),
            viewportCenter = Offset(200f, 200f),
            targetScale = 2f,
        )
        assertEquals(2f, result.scale, 0.001f)
        assertEquals(-100f, result.offset.x, 0.001f)
        assertEquals(0f, result.offset.y, 0.001f)
    }

    @Test
    fun `zooming toward the viewport center adds no offset`() {
        val result = zoomToward(
            current = ImageZoomTransform(scale = 1f, offset = Offset.Zero),
            focalPoint = Offset(200f, 200f),
            viewportCenter = Offset(200f, 200f),
            targetScale = 3f,
        )
        assertEquals(Offset.Zero, result.offset)
    }

    // ------------------------------------------------------------------ clampPanOffset

    @Test
    fun `pan is zeroed at fit scale, regardless of the input offset`() {
        val result = clampPanOffset(
            ImageZoomTransform(scale = VIEWER_FIT_SCALE, offset = Offset(50f, 50f)),
            viewportSize = Size(400f, 400f),
        )
        assertEquals(Offset.Zero, result.offset)
    }

    @Test
    fun `pan is bounded to the scaled overflow once zoomed in`() {
        val result = clampPanOffset(
            ImageZoomTransform(scale = 3f, offset = Offset(1000f, 1000f)),
            viewportSize = Size(300f, 200f),
        )
        // maxPanX = 300*(3-1)/2 = 300, maxPanY = 200*(3-1)/2 = 200
        assertEquals(300f, result.offset.x, 0.001f)
        assertEquals(200f, result.offset.y, 0.001f)
    }

    // ------------------------------------------------------------------ applyPinch

    @Test
    fun `a pinch centered on the viewport plus a drag composes scale and pan`() {
        val result = applyPinch(
            current = ImageZoomTransform(),
            centroid = Offset(200f, 200f),
            panChange = Offset(10f, 5f),
            zoomChange = 1.5f,
            viewportSize = Size(400f, 400f),
        )
        assertEquals(1.5f, result.scale, 0.001f)
        assertEquals(10f, result.offset.x, 0.001f)
        assertEquals(5f, result.offset.y, 0.001f)
    }

    @Test
    fun `a pinch past the ceiling clamps scale and still bounds the pan`() {
        val result = applyPinch(
            current = ImageZoomTransform(scale = 3.5f, offset = Offset.Zero),
            centroid = Offset(200f, 200f),
            panChange = Offset(9999f, 0f),
            zoomChange = 2f,
            viewportSize = Size(400f, 400f),
        )
        assertEquals(VIEWER_MAX_SCALE, result.scale, 0.001f)
        // maxPanX at scale 4 in a 400-wide viewport = 400*(4-1)/2 = 600
        assertEquals(600f, result.offset.x, 0.001f)
    }

    // ------------------------------------------------------------------ toggleDoubleTapZoom

    @Test
    fun `double-tap from fit zooms in toward the tap point`() {
        val result = toggleDoubleTapZoom(
            current = ImageZoomTransform(),
            tapPoint = Offset(300f, 200f),
            viewportSize = Size(400f, 400f),
        )
        assertEquals(VIEWER_DOUBLE_TAP_SCALE, result.scale, 0.001f)
        assertTrue("expected some pan toward the tapped point", result.offset.x != 0f)
    }

    @Test
    fun `double-tap from any zoomed-in scale returns to fit, never to 2x`() {
        // Zoomed to 3x (past the double-tap scale) by a pinch, not a double-tap — the next
        // double-tap must still collapse all the way to fit.
        val result = toggleDoubleTapZoom(
            current = ImageZoomTransform(scale = 3f, offset = Offset(50f, 50f)),
            tapPoint = Offset(150f, 150f),
            viewportSize = Size(400f, 400f),
        )
        assertEquals(VIEWER_FIT_SCALE, result.scale, 0.001f)
        assertEquals(Offset.Zero, result.offset)
    }

    // ------------------------------------------------------------------ ViewerTargetSaver

    @Test
    fun `ViewerTargetSaver saves nothing for a closed (null) target`() {
        // listSaver returns null, not an empty list, for an empty save — a closed viewer is
        // never written to the Bundle at all (see the KDoc on ViewerTargetSaver).
        val saved = with(ViewerTargetSaver) { saverScope.save(null) }
        assertNull(saved)
    }

    @Test
    fun `ViewerTargetSaver round-trips an open target`() {
        val target = ViewerTarget(attachmentId = "att-1", imageUrl = "https://hub.example/v1/attachments/att-1")
        val saved = with(ViewerTargetSaver) { saverScope.save(target) }
        assertEquals(target, ViewerTargetSaver.restore(saved!!))
    }

    // ------------------------------------------------------------------ ImageZoomTransformSaver

    @Test
    fun `ImageZoomTransformSaver round-trips the fit transform`() {
        val saved = with(ImageZoomTransformSaver) { saverScope.save(ImageZoomTransform()) }
        assertEquals(ImageZoomTransform(), ImageZoomTransformSaver.restore(saved!!))
    }

    @Test
    fun `ImageZoomTransformSaver round-trips a zoomed, panned transform`() {
        val transform = ImageZoomTransform(scale = 2.75f, offset = Offset(-42f, 13f))
        val saved = with(ImageZoomTransformSaver) { saverScope.save(transform) }
        assertEquals(transform, ImageZoomTransformSaver.restore(saved!!))
    }
}
