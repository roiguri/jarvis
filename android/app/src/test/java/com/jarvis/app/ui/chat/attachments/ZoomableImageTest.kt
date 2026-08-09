package com.jarvis.app.ui.chat.attachments

import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The savers behind a zoomable pager's rotation round trip — one page's transform, and the map of
 * every page that has been zoomed. Both are shared by every surface that pages zoomable images,
 * so these hold regardless of what a given surface keys its pages by.
 */
class ZoomableImageTest {

    private val saverScope = SaverScope { true }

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
}
