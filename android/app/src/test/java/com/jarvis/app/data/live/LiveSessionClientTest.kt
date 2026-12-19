package com.jarvis.app.data.live

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class LiveSessionClientTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    /** Server side of one socket: answers a close, and optionally closes first once open. */
    private class ServerSocket(private val closeOnOpen: Int? = null) : WebSocketListener() {
        val closed = CountDownLatch(1)

        override fun onOpen(webSocket: WebSocket, response: Response) {
            closeOnOpen?.let { webSocket.close(it, "replaced") }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            closed.countDown()
        }
    }

    @Test
    fun `a replaced socket's close never reaches the call, the current one's does`() {
        val first = ServerSocket()
        val second = ServerSocket(closeOnOpen = 4409)
        server.enqueue(MockResponse.Builder().webSocketUpgrade(first).build())
        server.enqueue(MockResponse.Builder().webSocketUpgrade(second).build())
        val client = LiveSessionClient(OkHttpClient())
        val baseUrl = server.url("/").toString()
        val staleEvents = Collections.synchronizedList(mutableListOf<String>())
        val currentClosed = CountDownLatch(1)
        var currentCode = 0

        client.connect(
            baseUrl = baseUrl,
            token = "tok",
            voice = "Charon",
            callId = "c_test_call",
            onAudioOut = {},
            onControl = {},
            onClosed = { code, _ -> staleEvents.add("closed $code") },
            onFailure = { t, _ -> staleEvents.add("failure ${t.message}") },
        )
        server.takeRequest(5, TimeUnit.SECONDS)
        // A redial replaces the first socket; its close handshake completes in the background.
        client.connect(
            baseUrl = baseUrl,
            token = "tok",
            voice = "Charon",
            callId = "c_test_call",
            onAudioOut = {},
            onControl = {},
            onClosed = { code, _ ->
                currentCode = code
                currentClosed.countDown()
            },
            onFailure = { _, _ -> },
        )

        assertTrue(first.closed.await(5, TimeUnit.SECONDS))
        assertTrue(currentClosed.await(5, TimeUnit.SECONDS))
        assertEquals(4409, currentCode)
        Thread.sleep(200)
        assertEquals(emptyList<String>(), staleEvents.toList())
    }

    @Test
    fun `HTTP 401 handshake denial surfaces status code to onFailure`() {
        server.enqueue(MockResponse.Builder().code(401).body("unauthorized").build())
        val client = LiveSessionClient(OkHttpClient())
        val failed = CountDownLatch(1)
        var capturedStatus: Int? = null

        client.connect(
            baseUrl = server.url("/").toString(),
            token = "expired",
            voice = "Charon",
            callId = "c_test_401",
            onAudioOut = {},
            onControl = {},
            onClosed = { _, _ -> },
            onFailure = { _, status ->
                capturedStatus = status
                failed.countDown()
            },
        )

        assertTrue(failed.await(5, TimeUnit.SECONDS))
        assertEquals(401, capturedStatus)
    }
}
