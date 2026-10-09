package com.jarvis.app.data.linkpreview

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [LinkPreviews]: cache first, one fetch per link at a time, and a failure not retried this run. */
class LinkPreviewsTest {

    private class FakeDao : LinkPreviewDao {
        val rows = mutableMapOf<String, LinkPreview>()
        override suspend fun get(url: String) = rows[url]
        override suspend fun put(preview: LinkPreview) { rows[preview.url] = preview }
    }

    private val url = "https://trailguide.co/x"

    @Test
    fun `a cached preview is returned without a fetch`() = runTest {
        val dao = FakeDao().apply { rows[url] = LinkPreview(url, "t", "s", null, 1) }
        var fetches = 0
        val previews = LinkPreviews(dao, { fetches++; null })
        assertEquals("t", previews.preview(url)?.title)
        assertEquals(0, fetches)
    }

    @Test
    fun `a fetched preview is cached`() = runTest {
        val dao = FakeDao()
        val previews = LinkPreviews(dao, { PageMeta("t", "s", null) }, nowMs = { 42 })
        assertEquals(LinkPreview(url, "t", "s", null, 42), previews.preview(url))
        assertEquals(LinkPreview(url, "t", "s", null, 42), dao.rows[url])
    }

    @Test
    fun `a failure is not fetched again in the same run`() = runTest {
        var fetches = 0
        val previews = LinkPreviews(FakeDao(), { fetches++; null })
        assertNull(previews.preview(url))
        assertNull(previews.preview(url))
        assertEquals(1, fetches)
    }

    @Test
    fun `two callers at once share one fetch`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var fetches = 0
        val previews = LinkPreviews(FakeDao(), { fetches++; gate.await(); PageMeta("t", "s", null) })
        val a = async { previews.preview(url) }
        val b = async { previews.preview(url) }
        testScheduler.runCurrent()
        gate.complete(Unit)
        assertEquals("t", a.await()?.title)
        assertEquals("t", b.await()?.title)
        assertEquals(1, fetches)
    }
}
