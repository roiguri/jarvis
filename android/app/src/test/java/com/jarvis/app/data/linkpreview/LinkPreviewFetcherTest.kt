package com.jarvis.app.data.linkpreview

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * The fetch rules against a real socket. The test server is on loopback, which the production
 * gate refuses — so most tests let loopback through and keep every other address on the real
 * rule, and one test proves the real gate refuses the server outright.
 */
class LinkPreviewFetcherTest {

    private lateinit var server: MockWebServer
    private val loopbackOrPublic: (InetAddress) -> Boolean = { it.isLoopbackAddress || isPublicAddress(it) }

    private fun fetcher(gate: (InetAddress) -> Boolean = loopbackOrPublic, requireHttps: Boolean = false) =
        LinkPreviewFetcher(previewPageClient(gate), requireHttps, Dispatchers.Unconfined)

    private fun html(body: String) = MockResponse.Builder()
        .setHeader("Content-Type", "text/html; charset=utf-8")
        .body(body)
        .build()

    private fun redirect(location: String) = MockResponse.Builder().code(302).setHeader("Location", location).build()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `reads a page's preview`() = runBlocking {
        server.enqueue(html("<head><meta property=\"og:title\" content=\"Eagle\"></head>"))
        assertEquals("Eagle", fetcher().fetch(server.url("/p").toString())?.title)
    }

    @Test
    fun `sends no credential of any kind`() = runBlocking {
        server.enqueue(html("<title>t</title>"))
        fetcher().fetch(server.url("/p").toString())
        val recorded = server.takeRequest()
        assertNull(recorded.headers["Authorization"])
        assertNull(recorded.headers["Cookie"])
    }

    @Test
    fun `the production gate refuses a loopback server before a byte is sent`() = runBlocking {
        server.enqueue(html("<title>t</title>"))
        assertNull(fetcher(gate = ::isPublicAddress).fetch(server.url("/p").toString()))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `cleartext is refused when https is required`() = runBlocking {
        server.enqueue(html("<title>t</title>"))
        assertNull(fetcher(requireHttps = true).fetch(server.url("/p").toString()))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `follows up to three redirects, and no more`() = runBlocking {
        repeat(3) { server.enqueue(redirect("/hop$it")) }
        server.enqueue(html("<title>landed</title>"))
        assertEquals("landed", fetcher().fetch(server.url("/start").toString())?.title)

        repeat(4) { server.enqueue(redirect("/again$it")) }
        server.enqueue(html("<title>too far</title>"))
        assertNull(fetcher().fetch(server.url("/start").toString()))
    }

    @Test
    fun `a redirect into a refused address is stopped at connect`() = runBlocking {
        // A second server on another loopback address stands in for "inside": the gate here lets
        // the first server through and nothing else on loopback, so the redirect's target answers
        // if — and only if — the gate fails to stop it.
        val inside = MockWebServer()
        inside.start(InetAddress.getByName("127.0.0.2"), 0)
        try {
            inside.enqueue(html("<title>inside</title>"))
            server.enqueue(redirect(inside.url("/secret").toString()))
            val firstServerOnly: (InetAddress) -> Boolean = { it.hostAddress == "127.0.0.1" || isPublicAddress(it) }
            assertNull(fetcher(gate = firstServerOnly).fetch(server.url("/start").toString()))
            assertEquals(0, inside.requestCount)
        } finally {
            inside.close()
        }
    }

    @Test
    fun `the image client refuses a cleartext hop`() {
        // Only the first hop is exercised: a redirect into cleartext would need a TLS first hop.
        // The check is a network interceptor, which OkHttp runs on every hop it makes.
        val client = previewImageClient(addressAllowed = loopbackOrPublic, requireHttps = true)
        val failed = try {
            client.newCall(Request.Builder().url(server.url("/img")).build()).execute().close()
            false
        } catch (_: IOException) {
            true
        }
        assertTrue(failed)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `only the head of a page is read, up to the cap`() = runBlocking {
        val past = "<head>" + " ".repeat(PREVIEW_PAGE_MAX_BYTES.toInt() + 1_000) + "<title>late</title></head>"
        server.enqueue(html(past))
        assertNull(fetcher().fetch(server.url("/big").toString()))
    }

    @Test
    fun `a page that is not html has no preview`() = runBlocking {
        server.enqueue(MockResponse.Builder().setHeader("Content-Type", "application/pdf").body("<title>t</title>").build())
        assertNull(fetcher().fetch(server.url("/doc").toString()))
    }

    @Test
    fun `a server that never answers in time has no preview`() = runBlocking {
        server.enqueue(html("<title>slow</title>").newBuilder().headersDelay(PREVIEW_CALL_TIMEOUT_MS + 2_000, TimeUnit.MILLISECONDS).build())
        val started = System.nanoTime()
        assertNull(fetcher().fetch(server.url("/slow").toString()))
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < PREVIEW_CALL_TIMEOUT_MS + 1_500)
    }

    @Test
    fun `an IP literal is gated too — OkHttp never resolves it, so DNS could not have`() = runBlocking {
        server.enqueue(html("<title>t</title>"))
        val literal = "http://127.0.0.1:${server.port}/p"
        assertNull(fetcher(gate = ::isPublicAddress).fetch(literal))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `the socket gate refuses before connecting`() {
        val socket = GatedSocketFactory(::isPublicAddress).createSocket()
        val refused = try {
            socket.connect(java.net.InetSocketAddress("10.0.0.1", 80), 10_000)
            false
        } catch (_: IOException) {
            true
        }
        assertTrue(refused)
        assertTrue(!socket.isConnected)
    }

    @Test
    fun `image redirects stop after three`() {
        val client = previewImageClient(addressAllowed = loopbackOrPublic, requireHttps = false)
        fun load(): Boolean = try {
            client.newCall(Request.Builder().url(server.url("/i")).build()).execute().use { it.isSuccessful }
        } catch (_: IOException) {
            false
        }
        repeat(3) { server.enqueue(redirect("/hop$it")) }
        server.enqueue(MockResponse.Builder().setHeader("Content-Type", "image/jpeg").body("img").build())
        assertTrue(load())
        repeat(4) { server.enqueue(redirect("/again$it")) }
        server.enqueue(MockResponse.Builder().setHeader("Content-Type", "image/jpeg").body("img").build())
        assertTrue(!load())
    }

    @Test
    fun `a streamed image with no length fails once it passes its cap`() {
        server.enqueue(MockResponse.Builder().setHeader("Content-Type", "image/jpeg").chunkedBody("x".repeat(2_000), 100).build())
        val client = previewImageClient(addressAllowed = loopbackOrPublic, requireHttps = false, maxBytes = 1_000)
        val failed = try {
            client.newCall(Request.Builder().url(server.url("/img")).build()).execute().use { it.body.bytes() }
            false
        } catch (_: IOException) {
            true
        }
        assertTrue(failed)
    }

    @Test
    fun `an image over its cap fails rather than loading`() {
        server.enqueue(MockResponse.Builder().setHeader("Content-Type", "image/jpeg").body("x".repeat(2_000)).build())
        val client = previewImageClient(addressAllowed = loopbackOrPublic, requireHttps = false, maxBytes = 1_000)
        val failed = try {
            client.newCall(Request.Builder().url(server.url("/img")).build()).execute().use { it.body.bytes() }
            false
        } catch (_: IOException) {
            true
        }
        assertTrue(failed)
    }
}
