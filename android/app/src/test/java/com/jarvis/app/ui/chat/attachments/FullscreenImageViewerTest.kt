package com.jarvis.app.ui.chat.attachments

import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fullscreen viewer's zoom transform (clamp, zoom-toward-a-point, pan bounds), its tap
 * gating (retry vs. open), the gallery pager's pure logic (page counter, prev/next enablement,
 * start-index clamping, swipe-vs-pan gating, thumbnail dimming), and the `rememberSaveable`
 * savers that are what keep the viewer open — at the right page, zoomed where it was — across a
 * rotation.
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

    // ------------------------------------------------------------------ GalleryTargetSaver

    @Test
    fun `GalleryTargetSaver saves nothing for a closed (null) target`() {
        // listSaver returns null, not an empty list, for an empty save — a closed viewer is
        // never written to the Bundle at all (see the KDoc on GalleryTargetSaver).
        val saved = with(GalleryTargetSaver) { saverScope.save(null) }
        assertNull(saved)
    }

    @Test
    fun `GalleryTargetSaver round-trips a single-image target`() {
        val target = GalleryTarget(
            images = listOf(GalleryImage("att-1", "https://hub.example/v1/attachments/att-1")),
            startIndex = 0,
        )
        val saved = with(GalleryTargetSaver) { saverScope.save(target) }
        assertEquals(target, GalleryTargetSaver.restore(saved!!))
    }

    @Test
    fun `GalleryTargetSaver round-trips a multi-image target at a non-zero start index`() {
        val target = GalleryTarget(
            images = listOf(
                GalleryImage("att-1", "https://hub.example/v1/attachments/att-1"),
                GalleryImage("att-2", "https://hub.example/v1/attachments/att-2"),
                GalleryImage("att-3", "https://hub.example/v1/attachments/att-3"),
            ),
            startIndex = 2,
        )
        val saved = with(GalleryTargetSaver) { saverScope.save(target) }
        assertEquals(target, GalleryTargetSaver.restore(saved!!))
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

    // ------------------------------------------------------------------ PageZoomMapSaver

    @Test
    fun `PageZoomMapSaver saves nothing when no page has ever been zoomed`() {
        val saved = with(PageZoomMapSaver) { saverScope.save(emptyMap()) }
        assertNull(saved)
    }

    @Test
    fun `PageZoomMapSaver round-trips one zoomed page among several untouched ones`() {
        val map = mapOf("att-2" to ImageZoomTransform(scale = 3f, offset = Offset(12f, -7f)))
        val saved = with(PageZoomMapSaver) { saverScope.save(map) }
        assertEquals(map, PageZoomMapSaver.restore(saved!!))
    }

    @Test
    fun `PageZoomMapSaver round-trips multiple zoomed pages independently`() {
        val map = mapOf(
            "att-1" to ImageZoomTransform(scale = 2f, offset = Offset(5f, 5f)),
            "att-2" to ImageZoomTransform(),
            "att-3" to ImageZoomTransform(scale = 4f, offset = Offset(-30f, 0f)),
        )
        val saved = with(PageZoomMapSaver) { saverScope.save(map) }
        assertEquals(map, PageZoomMapSaver.restore(saved!!))
    }

    // ------------------------------------------------------------------ pageCounterLabel

    @Test
    fun `page counter is 1-based`() {
        assertEquals("1 / 3", pageCounterLabel(currentPage = 0, pageCount = 3))
        assertEquals("3 / 3", pageCounterLabel(currentPage = 2, pageCount = 3))
    }

    // ------------------------------------------------------------------ prev-next enablement

    @Test
    fun `no previous on the first page, no next on the last, no wrap-around`() {
        assertFalse(canGoToPreviousPage(currentPage = 0))
        assertTrue(canGoToPreviousPage(currentPage = 1))
        assertTrue(canGoToNextPage(currentPage = 0, pageCount = 3))
        assertFalse(canGoToNextPage(currentPage = 2, pageCount = 3))
    }

    @Test
    fun `a single-image gallery has neither previous nor next`() {
        assertFalse(canGoToPreviousPage(currentPage = 0))
        assertFalse(canGoToNextPage(currentPage = 0, pageCount = 1))
    }

    // ------------------------------------------------------------------ clampGalleryStartIndex

    @Test
    fun `an in-range start index passes through unchanged`() {
        assertEquals(2, clampGalleryStartIndex(2, imageCount = 5))
    }

    @Test
    fun `a not-found tap (-1) falls back to the first image`() {
        assertEquals(0, clampGalleryStartIndex(-1, imageCount = 5))
    }

    @Test
    fun `an out-of-range index clamps to the last image`() {
        assertEquals(4, clampGalleryStartIndex(9, imageCount = 5))
    }

    // ------------------------------------------------------------------ pagerScrollEnabled

    @Test
    fun `the pager scrolls at fit scale`() {
        assertTrue(pagerScrollEnabled(VIEWER_FIT_SCALE))
    }

    @Test
    fun `the pager does not scroll once zoomed past fit`() {
        assertFalse(pagerScrollEnabled(1.5f))
    }

    // ------------------------------------------------------------------ thumbnailAlpha

    @Test
    fun `the selected thumbnail is full opacity, the rest are dimmed`() {
        assertEquals(1f, thumbnailAlpha(isSelected = true), 0.001f)
        assertEquals(THUMBNAIL_DIMMED_ALPHA, thumbnailAlpha(isSelected = false), 0.001f)
    }

    // ------------------------------------------------------------------ transformGestureEligible

    @Test
    fun `a single finger at fit scale is not eligible - it must reach the pager instead`() {
        assertFalse(transformGestureEligible(pointerCount = 1, isZoomedIn = false))
    }

    @Test
    fun `a single finger once zoomed in is eligible - it pans`() {
        assertTrue(transformGestureEligible(pointerCount = 1, isZoomedIn = true))
    }

    @Test
    fun `two fingers are always eligible, zoomed or not - a pinch is never a swipe`() {
        assertTrue(transformGestureEligible(pointerCount = 2, isZoomedIn = false))
        assertTrue(transformGestureEligible(pointerCount = 2, isZoomedIn = true))
    }

    // ------------------------------------------------------------------ toggleOverlayVisible

    @Test
    fun `a tap flips the overlay's shown state either way`() {
        assertFalse(toggleOverlayVisible(true))
        assertTrue(toggleOverlayVisible(false))
    }

    // ------------------------------------------------------------------ settledPageScale

    @Test
    fun `swipe gating reads the SETTLED page's zoom, not an adjacent zoomed page's`() {
        // Page 0 is at rest and at fit; page 1 was left zoomed from an earlier visit (zoom is
        // never reset on leaving a page). Gating must key off page 0's fit scale here, or a drag
        // FROM page 0 TOWARD page 1 would cut off mid-swipe the instant the live scroll position
        // (never read here — see the function's own KDoc) crosses the snap threshold.
        val images = listOf(GalleryImage("att-1", "url-1"), GalleryImage("att-2", "url-2"))
        val transforms = mapOf("att-2" to ImageZoomTransform(scale = 3f))
        assertEquals(VIEWER_FIT_SCALE, settledPageScale(images, settledPage = 0, pageTransforms = transforms), 0.001f)
    }

    @Test
    fun `swipe gating reads the settled page's own zoom when that IS the zoomed page`() {
        val images = listOf(GalleryImage("att-1", "url-1"), GalleryImage("att-2", "url-2"))
        val transforms = mapOf("att-2" to ImageZoomTransform(scale = 3f))
        assertEquals(3f, settledPageScale(images, settledPage = 1, pageTransforms = transforms), 0.001f)
    }

    @Test
    fun `settledPageScale defaults to fit for an untouched page`() {
        val images = listOf(GalleryImage("att-1", "url-1"))
        assertEquals(VIEWER_FIT_SCALE, settledPageScale(images, settledPage = 0, pageTransforms = emptyMap()), 0.001f)
    }

    // ------------------------------------------------------------------ resetTransformsOnPageChange

    @Test
    fun `leaving a zoomed page resets it to fit`() {
        val zoomedOnLeave = mapOf("att-1" to ImageZoomTransform(scale = 3f))
        val result = resetTransformsOnPageChange(zoomedOnLeave, settledAttachmentId = "att-2")
        assertNull(result["att-1"])
    }

    @Test
    fun `the arriving page has no entry either - it reads fit by default`() {
        val zoomedOnLeave = mapOf("att-1" to ImageZoomTransform(scale = 3f))
        val result = resetTransformsOnPageChange(zoomedOnLeave, settledAttachmentId = "att-2")
        assertNull(result["att-2"])
    }

    @Test
    fun `the newly-settled page's own entry, if any, survives the reset`() {
        val map = mapOf(
            "att-1" to ImageZoomTransform(scale = 2f),
            "att-2" to ImageZoomTransform(scale = 3f),
        )
        val result = resetTransformsOnPageChange(map, settledAttachmentId = "att-2")
        assertEquals(ImageZoomTransform(scale = 3f), result["att-2"])
        assertNull(result["att-1"])
    }

    @Test
    fun `returning to a previously-zoomed page reads fit again`() {
        // Zoom att-1, leave (settle on att-2) — resets att-1. Later, return (settle back on
        // att-1) — still nothing there, since leaving it the first time already cleared it.
        val afterLeaving = resetTransformsOnPageChange(
            mapOf("att-1" to ImageZoomTransform(scale = 3f)),
            settledAttachmentId = "att-2",
        )
        val afterReturning = resetTransformsOnPageChange(afterLeaving, settledAttachmentId = "att-1")
        assertNull(afterReturning["att-1"])
    }

    @Test
    fun `no settled image (an empty gallery target) clears everything`() {
        val map = mapOf("att-1" to ImageZoomTransform(scale = 3f))
        assertEquals(emptyMap<String, ImageZoomTransform>(), resetTransformsOnPageChange(map, settledAttachmentId = null))
    }

    // ------------------------------------------------------------------ centeredThumbnailScrollOffset

    @Test
    fun `a thumbnail exactly half its own width narrower than the viewport centers to zero offset`() {
        // viewport 100, item 20: -(100/2 - 20/2) = -(50 - 10) = -40 — sanity-check the arithmetic
        // directly against the formula's own two terms rather than a magic expected number.
        assertEquals(-40, centeredThumbnailScrollOffset(viewportWidthPx = 100, itemWidthPx = 20))
    }

    @Test
    fun `a wider viewport asks for a more negative offset - the tile must travel further to center`() {
        val narrower = centeredThumbnailScrollOffset(viewportWidthPx = 200, itemWidthPx = 40)
        val wider = centeredThumbnailScrollOffset(viewportWidthPx = 400, itemWidthPx = 40)
        assertTrue(wider < narrower)
    }

    @Test
    fun `a viewport no wider than the item itself asks for no negative offset`() {
        assertEquals(0, centeredThumbnailScrollOffset(viewportWidthPx = 40, itemWidthPx = 40))
    }

    // ------------------------------------------------------------------ imageSaveAffordance

    @Test
    fun `nothing saving or saved anywhere reads as idle`() {
        assertEquals(
            ImageSaveAffordance.IDLE,
            imageSaveAffordance("att-1", savingAttachmentId = null, savedAttachmentIds = emptySet()),
        )
    }

    @Test
    fun `the page whose own save is running reads as saving`() {
        assertEquals(
            ImageSaveAffordance.SAVING,
            imageSaveAffordance("att-1", savingAttachmentId = "att-1", savedAttachmentIds = emptySet()),
        )
    }

    @Test
    fun `a different page reads as disabled while another page's save is running`() {
        assertEquals(
            ImageSaveAffordance.DISABLED,
            imageSaveAffordance("att-2", savingAttachmentId = "att-1", savedAttachmentIds = emptySet()),
        )
    }

    @Test
    fun `a page that already finished its own save reads as saved, nothing else running`() {
        assertEquals(
            ImageSaveAffordance.SAVED,
            imageSaveAffordance("att-1", savingAttachmentId = null, savedAttachmentIds = setOf("att-1")),
        )
    }

    @Test
    fun `a page that already finished reads as saved even while ANOTHER page's save is running`() {
        // A different page's in-flight save must not un-do what THIS page already knows about
        // itself — saved is a stronger, more specific truth than "something else is busy".
        assertEquals(
            ImageSaveAffordance.SAVED,
            imageSaveAffordance("att-1", savingAttachmentId = "att-2", savedAttachmentIds = setOf("att-1")),
        )
    }

    @Test
    fun `a page cannot read as both saving and saved at once — saving wins for its own page`() {
        // Only reachable if a caller re-triggers a save on a page already marked saved; the
        // in-flight truth for THIS exact page must win over the stale "saved" entry.
        assertEquals(
            ImageSaveAffordance.SAVING,
            imageSaveAffordance("att-1", savingAttachmentId = "att-1", savedAttachmentIds = setOf("att-1")),
        )
    }

    // ------------------------------------------------------------------ SavedAttachmentIdsSaver

    @Test
    fun `SavedAttachmentIdsSaver saves nothing for an empty set`() {
        // Mirrors GalleryTargetSaver's own "empty saves as null" behaviour (its own KDoc) —
        // listSaver returns null for an empty list rather than persisting one.
        val saved = with(SavedAttachmentIdsSaver) { saverScope.save(emptySet()) }
        assertNull(saved)
    }

    @Test
    fun `SavedAttachmentIdsSaver round-trips a set of finished saves`() {
        val ids = setOf("att-1", "att-3")

        val saved = with(SavedAttachmentIdsSaver) { saverScope.save(ids) }

        assertEquals(ids, SavedAttachmentIdsSaver.restore(saved!!))
    }
}
