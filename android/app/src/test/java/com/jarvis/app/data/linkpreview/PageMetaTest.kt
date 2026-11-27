package com.jarvis.app.data.linkpreview

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [parsePageMeta]: what a preview reads out of the start of a page. */
class PageMetaTest {

    private val page = "https://www.trailguide.co/hikes/eagle".toHttpUrl()

    @Test
    fun `reads og tags, in either attribute order and quote style`() {
        val html = """<html><head>
            <meta property="og:title" content="Eagle Ridge Loop">
            <meta content='Trail Guide' property='og:site_name'>
            <meta property=og:image content=https://cdn.trailguide.co/e.jpg>
            </head>"""
        assertEquals(PageMeta("Eagle Ridge Loop", "Trail Guide", "https://cdn.trailguide.co/e.jpg"), parsePageMeta(html, page))
    }

    @Test
    fun `falls back to the title tag and the host without www`() {
        val html = "<head><title>\n  Eagle   Ridge\n</title></head>"
        assertEquals(PageMeta("Eagle Ridge", "trailguide.co", null), parsePageMeta(html, page))
    }

    @Test
    fun `og title wins over the title tag`() {
        val html = "<title>Page</title><meta property=\"og:title\" content=\"Card\">"
        assertEquals("Card", parsePageMeta(html, page)?.title)
    }

    @Test
    fun `a relative image resolves against the page, and a cleartext one is dropped`() {
        assertEquals(
            "https://www.trailguide.co/img/e.jpg",
            parsePageMeta("<title>t</title><meta property=\"og:image\" content=\"/img/e.jpg\">", page)?.imageUrl,
        )
        assertNull(parsePageMeta("<title>t</title><meta property=\"og:image\" content=\"http://x.co/e.jpg\">", page)?.imageUrl)
        assertNull(parsePageMeta("<title>t</title><meta property=\"og:image\" content=\"javascript:alert(1)\">", page)?.imageUrl)
    }

    @Test
    fun `entities decode to plain text`() {
        val html = "<meta property=\"og:title\" content=\"Fish &amp; Chips &#8212; &quot;best&quot; &#x5D0; &lt;b&gt;\">"
        assertEquals("Fish & Chips — \"best\" א <b>", parsePageMeta(html, page)?.title)
    }

    @Test
    fun `a page with no title has no preview`() {
        assertNull(parsePageMeta("<html><head><meta name=\"description\" content=\"x\"></head>", page))
        assertNull(parsePageMeta("<title>   </title>", page))
        assertNull(parsePageMeta("", page))
    }

    @Test
    fun `a huge title is clipped`() {
        val html = "<title>" + "x".repeat(5_000) + "</title>"
        assertEquals(300, parsePageMeta(html, page)?.title?.length)
    }

    @Test
    fun `a single tag built to stall a parser is read in one quick pass`() {
        for (hostile in listOf(
            "<meta " + "a".repeat(250_000) + ">",
            "<meta " + "a= ".repeat(80_000) + ">",
            "<meta content=\"" + "x".repeat(250_000),
        )) {
            val started = System.nanoTime()
            assertNull(parsePageMeta(hostile, page))
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue("took $ms ms", ms < 1_000)
        }
    }

    @Test
    fun `bare and repeated attributes read as a browser would`() {
        val html = "<meta itemprop property=\"og:title\" property=\"ignored\" content=\"First\" content=\"Second\"/>"
        assertEquals("First", parsePageMeta(html, page)?.title)
    }

    @Test
    fun `a page built to stall a parser is read in one quick pass`() {
        val hostile = "<meta ".repeat(43_000) + "<title>".repeat(30_000)
        val started = System.nanoTime()
        assertNull(parsePageMeta(hostile, page))
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $ms ms", ms < 1_000)
    }
}
