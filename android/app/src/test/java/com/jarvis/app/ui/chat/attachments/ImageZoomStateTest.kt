package com.jarvis.app.ui.chat.attachments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The zoom module's page gating — which raw gestures a zoomable page may claim, when the pager
 * above it may still scroll, and how leaving a page returns it to fit. Keyed by a page's own
 * identity rather than its index, so these hold for any surface that pages zoomable images.
 */
class ImageZoomStateTest {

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

    // ------------------------------------------------------------------ pagerScrollEnabled

    @Test
    fun `the pager scrolls at fit scale`() {
        assertTrue(pagerScrollEnabled(VIEWER_FIT_SCALE))
    }

    @Test
    fun `the pager does not scroll once zoomed past fit`() {
        assertFalse(pagerScrollEnabled(1.5f))
    }

    // ------------------------------------------------------------------ settledPageScale

    @Test
    fun `swipe gating reads the SETTLED page's zoom, not an adjacent zoomed page's`() {
        // Page 0 is at rest and at fit; page 1 was left zoomed from an earlier visit (zoom is
        // never reset on leaving a page). Gating must key off page 0's fit scale here, or a drag
        // FROM page 0 TOWARD page 1 would cut off mid-swipe the instant the live scroll position
        // (never read here — see the function's own KDoc) crosses the snap threshold.
        val pageKeys = listOf("att-1", "att-2")
        val transforms = mapOf("att-2" to ImageZoomTransform(scale = 3f))
        assertEquals(VIEWER_FIT_SCALE, settledPageScale(pageKeys, settledPage = 0, pageTransforms = transforms), 0.001f)
    }

    @Test
    fun `swipe gating reads the settled page's own zoom when that IS the zoomed page`() {
        val pageKeys = listOf("att-1", "att-2")
        val transforms = mapOf("att-2" to ImageZoomTransform(scale = 3f))
        assertEquals(3f, settledPageScale(pageKeys, settledPage = 1, pageTransforms = transforms), 0.001f)
    }

    @Test
    fun `settledPageScale defaults to fit for an untouched page`() {
        assertEquals(
            VIEWER_FIT_SCALE,
            settledPageScale(listOf("att-1"), settledPage = 0, pageTransforms = emptyMap()),
            0.001f,
        )
    }

    @Test
    fun `a settled page past the end of the key list reads fit rather than throwing`() {
        val transforms = mapOf("att-1" to ImageZoomTransform(scale = 3f))
        assertEquals(
            VIEWER_FIT_SCALE,
            settledPageScale(listOf("att-1"), settledPage = 5, pageTransforms = transforms),
            0.001f,
        )
    }

    // ------------------------------------------------------------------ resetTransformsOnPageChange

    @Test
    fun `leaving a zoomed page resets it to fit`() {
        val zoomedOnLeave = mapOf("att-1" to ImageZoomTransform(scale = 3f))
        val result = resetTransformsOnPageChange(zoomedOnLeave, settledKey = "att-2")
        assertNull(result["att-1"])
    }

    @Test
    fun `the arriving page has no entry either - it reads fit by default`() {
        val zoomedOnLeave = mapOf("att-1" to ImageZoomTransform(scale = 3f))
        val result = resetTransformsOnPageChange(zoomedOnLeave, settledKey = "att-2")
        assertNull(result["att-2"])
    }

    @Test
    fun `the newly-settled page's own entry, if any, survives the reset`() {
        val map = mapOf(
            "att-1" to ImageZoomTransform(scale = 2f),
            "att-2" to ImageZoomTransform(scale = 3f),
        )
        val result = resetTransformsOnPageChange(map, settledKey = "att-2")
        assertEquals(ImageZoomTransform(scale = 3f), result["att-2"])
        assertNull(result["att-1"])
    }

    @Test
    fun `returning to a previously-zoomed page reads fit again`() {
        // Zoom att-1, leave (settle on att-2) — resets att-1. Later, return (settle back on
        // att-1) — still nothing there, since leaving it the first time already cleared it.
        val afterLeaving = resetTransformsOnPageChange(
            mapOf("att-1" to ImageZoomTransform(scale = 3f)),
            settledKey = "att-2",
        )
        val afterReturning = resetTransformsOnPageChange(afterLeaving, settledKey = "att-1")
        assertNull(afterReturning["att-1"])
    }

    @Test
    fun `no settled page (an empty pager) clears everything`() {
        val map = mapOf("att-1" to ImageZoomTransform(scale = 3f))
        assertEquals(emptyMap<String, ImageZoomTransform>(), resetTransformsOnPageChange(map, settledKey = null))
    }
}
