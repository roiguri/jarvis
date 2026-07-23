package com.jarvis.app.data.network

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A fake [OkHttpClient] whose single interceptor answers every call itself — no MockWebServer
 * (not a dependency this app already carries), no real socket, but the same
 * [okhttp3.Interceptor.Chain] contract [AttachmentFileDownloader] actually runs its request
 * through. `enqueue`d rather than `execute`d by [AttachmentFileDownloader] itself, so the
 * interceptor still runs on OkHttp's own background dispatcher, same as a real call.
 */
class AttachmentFileDownloaderTest {

    private fun clientReturning(body: String?, code: Int = 200): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                if (body == null) throw IOException("offline")
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "OK" else "error")
                    .body(body.toResponseBody("application/octet-stream".toMediaType()))
                    .build()
            }
            .build()

    /** A response body that never reports a length — the chunked-transfer / "the uploader
     * didn't say" case progress reporting must degrade for (no percentage to compute at all). */
    private fun clientReturningUnknownLength(body: String): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val unknownLengthBody = object : ResponseBody() {
                    private val buffer = Buffer().apply { writeUtf8(body) }
                    override fun contentType() = "application/octet-stream".toMediaType()
                    override fun contentLength() = -1L
                    override fun source(): BufferedSource = buffer
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(unknownLengthBody)
                    .build()
            }
            .build()

    private fun freshTempFile(): File = File.createTempFile("attachment", ".tmp").apply { delete() }

    @Test
    fun `a successful fetch writes the response body to the destination file`() = runTest {
        val destination = freshTempFile()
        val downloader = AttachmentFileDownloader(clientReturning("hello world"))

        val ok = downloader.download("https://hub.example/v1/attachments/att_1", destination)

        assertTrue(ok)
        assertEquals("hello world", destination.readText())
        destination.delete()
    }

    @Test
    fun `a non-2xx response fails and leaves no partial file`() = runTest {
        val destination = freshTempFile()
        val downloader = AttachmentFileDownloader(clientReturning("not found", code = 404))

        val ok = downloader.download("https://hub.example/v1/attachments/att_1", destination)

        assertFalse(ok)
        assertFalse(destination.exists())
    }

    @Test
    fun `a transport failure (offline) fails rather than throwing`() = runTest {
        val destination = freshTempFile()
        val downloader = AttachmentFileDownloader(clientReturning(null))

        val ok = downloader.download("https://hub.example/v1/attachments/att_1", destination)

        assertFalse(ok)
        assertFalse(destination.exists())
    }

    @Test
    fun `progress reports a real fraction when the response carries a Content-Length`() = runTest {
        val destination = freshTempFile()
        val downloader = AttachmentFileDownloader(clientReturning("hello world"))
        val fractions = mutableListOf<Float>()

        val ok = downloader.download("https://hub.example/v1/attachments/att_1", destination) { fraction ->
            fractions.add(fraction)
        }

        assertTrue(ok)
        assertTrue("expected at least one progress callback", fractions.isNotEmpty())
        assertEquals(1f, fractions.last())
        destination.delete()
    }

    @Test
    fun `no Content-Length means no progress callback — never a faked percentage`() = runTest {
        val destination = freshTempFile()
        val downloader = AttachmentFileDownloader(clientReturningUnknownLength("hello world"))
        val fractions = mutableListOf<Float>()

        val ok = downloader.download("https://hub.example/v1/attachments/att_1", destination) { fraction ->
            fractions.add(fraction)
        }

        assertTrue(ok)
        assertTrue("an unknown length must never synthesize a percentage", fractions.isEmpty())
        destination.delete()
    }

    @Test
    fun `cancelling mid-flight leaves no partial file and the job ends up cancelled`() = runTest {
        val destination = freshTempFile()
        // The latch is what makes this deterministic rather than a race: `download` dispatches
        // onto Dispatchers.IO (a REAL thread pool `runTest` does not virtualize), so without a
        // real hand-off the test could cancel before OkHttp's own background thread ever starts
        // — a vacuous pass that would go green whether or not cancellation actually works.
        val requestStarted = CountDownLatch(1)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestStarted.countDown()
                Thread.sleep(500) // stays "in flight" well past the cancel below
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("hello world".toResponseBody("application/octet-stream".toMediaType()))
                    .build()
            }
            .build()
        val downloader = AttachmentFileDownloader(client)

        // UNDISPATCHED: runTest's own TestDispatcher only runs a plain `launch` when the test
        // body later suspends (never — the next line is a real, blocking CountDownLatch.await,
        // not a suspend call), so a DEFAULT-started child would simply never run and the latch
        // below would time out regardless of whether cancellation works. UNDISPATCHED runs the
        // child synchronously up to its first genuine suspension — `withContext(Dispatchers.IO)`
        // — which is exactly the hand-off to a real thread the latch then waits on for real.
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            downloader.download("https://hub.example/v1/attachments/att_1", destination)
        }
        assertTrue(
            "the fake request never started — this run cannot prove cancellation happened",
            requestStarted.await(2, TimeUnit.SECONDS),
        )
        job.cancel()
        job.join()

        assertTrue(job.isCancelled)
        assertFalse(destination.exists())
    }
}
