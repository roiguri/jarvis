package com.jarvis.app.data.apps

import com.jarvis.app.data.network.Connectivity
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.serializer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The request each verb builds. A fake `OkHttpClient` interceptor answers every call itself,
 * as [com.jarvis.app.data.actions.ActionsApiTest] does.
 */
class AppQueryClientTest {

    private fun clientReturning(body: String, code: Int = 200, onRequest: (Request) -> Unit): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                onRequest(chain.request())
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("test")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

    private fun api(body: String = "\"ok\"", code: Int = 200, onRequest: (Request) -> Unit) =
        AppQueryClientImpl(JsonHttp(clientReturning(body, code, onRequest), Connectivity { true }))

    private fun bodyText(request: Request): String {
        val buffer = Buffer()
        request.body!!.writeTo(buffer)
        return buffer.readUtf8()
    }

    @Test
    fun `a post puts its params in the query string and sends an empty body`() = runTest {
        var captured: Request? = null

        val outcome = api { captured = it }.post(
            baseUrl = "https://hub.example/",
            token = "tok",
            ns = "collections",
            entryId = "update_item",
            params = mapOf("item_id" to "7", "changes" to """{"status":"done"}"""),
            deserializer = String.serializer(),
        )

        val request = captured!!
        assertEquals("POST", request.method)
        assertEquals("/v1/apps/collections/q/update_item", request.url.encodedPath)
        assertEquals("7", request.url.queryParameter("item_id"))
        assertEquals("""{"status":"done"}""", request.url.queryParameter("changes"))
        assertEquals("Bearer tok", request.header("Authorization"))
        assertEquals("", bodyText(request))
        assertEquals(NetworkOutcome.Success("ok"), outcome)
    }

    @Test
    fun `a get builds the same URL with no body`() = runTest {
        var captured: Request? = null

        api { captured = it }.get(
            baseUrl = "https://hub.example",
            token = "tok",
            ns = "collections",
            entryId = "home",
            params = mapOf("a" to "b c"),
            deserializer = String.serializer(),
        )

        val request = captured!!
        assertEquals("GET", request.method)
        assertEquals("/v1/apps/collections/q/home", request.url.encodedPath)
        assertEquals("b c", request.url.queryParameter("a"))
        assertEquals(null, request.body)
    }

    @Test
    fun `a post is answered like a get, an error body included`() = runTest {
        val error = """{"error":{"code":"not_found","message":"Item not found"}}"""

        val outcome = api(error, 404) {}.post(
            baseUrl = "https://hub.example",
            token = "tok",
            ns = "collections",
            entryId = "update_item",
            params = emptyMap(),
            deserializer = String.serializer(),
        )

        assertTrue(outcome is NetworkOutcome.HttpFailure)
        assertEquals("not_found", (outcome as NetworkOutcome.HttpFailure).error?.code)
    }

    @Test
    fun `get caches raw JSON and peekMemory and peek decode it`() = runTest {
        val cache = InMemoryAppQueryCache()
        val now = 1_234L
        val client = AppQueryClientImpl(
            http = JsonHttp(
                client = clientReturning("""{"trip":{"destination":"Kyoto","destination_name":"Japan","position":"before","today":"2026-08-06"}}""") {},
                connectivity = Connectivity { true },
            ),
            cache = cache,
            nowMs = { now },
        )

        val outcome = client.get(
            baseUrl = "https://hub.example",
            token = "tok",
            ns = "travel",
            entryId = "tile",
            params = emptyMap(),
            deserializer = TravelTileDto.serializer(),
        )
        assertTrue(outcome is NetworkOutcome.Success)

        val expected = CachedQuery((outcome as NetworkOutcome.Success).body, 1_234L)
        assertEquals(expected, client.peekMemory("travel", "tile", emptyMap(), TravelTileDto.serializer()))
        assertEquals(expected, client.peek("travel", "tile", emptyMap(), TravelTileDto.serializer()))
    }

    @Test
    fun `peek and peekMemory evict corrupt JSON and return null`() = runTest {
        val cache = InMemoryAppQueryCache()
        val key = appQueryCacheKey("travel", "tile", emptyMap())
        cache.put(key, "{not valid json", 100L)

        val client = AppQueryClientImpl(
            http = JsonHttp(clientReturning("{}") {}, Connectivity { true }),
            cache = cache,
        )

        assertNull(client.peekMemory("travel", "tile", emptyMap(), TravelTileDto.serializer()))
        assertNull(cache.getMemory(key))

        cache.put(key, """{"trip":"wrong_type"}""", 200L)
        assertNull(client.peek("travel", "tile", emptyMap(), TravelTileDto.serializer()))
        assertNull(cache.get(key))
    }

    @Test
    fun `failed get does not write to cache`() = runTest {
        val cache = InMemoryAppQueryCache()
        val error = """{"error":{"code":"agent_timeout","message":"Timed out"}}"""
        val failingClient = AppQueryClientImpl(
            http = JsonHttp(clientReturning(error, 504) {}, Connectivity { true }),
            cache = cache,
        )
        val offlineClient = AppQueryClientImpl(
            http = JsonHttp(clientReturning("\"ok\"") {}, Connectivity { false }),
            cache = cache,
        )

        assertTrue(
            failingClient.get("https://hub.example", "tok", "travel", "tile", emptyMap(), TravelTileDto.serializer())
                is NetworkOutcome.HttpFailure,
        )
        assertEquals(
            NetworkOutcome.Offline,
            offlineClient.get("https://hub.example", "tok", "travel", "tile", emptyMap(), TravelTileDto.serializer()),
        )
        assertNull(failingClient.peek("travel", "tile", emptyMap(), TravelTileDto.serializer()))
    }

    @Test
    fun `concurrent identical gets coalesce into a single HTTP request`() = runTest {
        val cache = InMemoryAppQueryCache()
        val calls = AtomicInteger(0)
        val firstEntered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val http = JsonHttp(
            client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    calls.incrementAndGet()
                    firstEntered.complete(Unit)
                    release.await(5, TimeUnit.SECONDS)
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("ok")
                        .body("\"shared\"".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build(),
            connectivity = Connectivity { true },
        )
        val client = AppQueryClientImpl(http, cache = cache, nowMs = { 50L })

        val first = async {
            client.get("https://hub.example/", "tok", "ns", "e", mapOf("a" to "1", "b" to "2"), String.serializer())
        }
        firstEntered.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            client.get("https://hub.example", "tok", "ns", "e", mapOf("b" to "2", "a" to "1"), String.serializer())
        }
        release.countDown()

        assertEquals(NetworkOutcome.Success("shared"), first.await())
        assertEquals(NetworkOutcome.Success("shared"), second.await())
        assertEquals(1, calls.get())
    }

    @Test
    fun `cancelling first waiter while second is active still completes second waiter`() = runTest {
        val calls = AtomicInteger(0)
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CountDownLatch(1)
        val http = JsonHttp(
            client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val n = calls.incrementAndGet()
                    if (n == 1) {
                        firstEntered.complete(Unit)
                        releaseFirst.await(5, TimeUnit.SECONDS)
                    }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("ok")
                        .body("\"answer-$n\"".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build(),
            connectivity = Connectivity { true },
        )
        val client = AppQueryClientImpl(http, cache = InMemoryAppQueryCache())

        val first = async {
            client.get("https://hub.example", "tok", "ns", "e", emptyMap(), String.serializer())
        }
        firstEntered.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            client.get("https://hub.example", "tok", "ns", "e", emptyMap(), String.serializer())
        }

        first.cancel()
        releaseFirst.countDown()

        assertEquals(NetworkOutcome.Success("answer-2"), second.await())
        assertEquals(2, calls.get())
    }

    @Test
    fun `post never caches and never coalesces concurrent calls`() = runTest {
        val cache = InMemoryAppQueryCache()
        val calls = AtomicInteger(0)
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CountDownLatch(1)
        val http = JsonHttp(
            client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val n = calls.incrementAndGet()
                    if (n == 1) {
                        firstEntered.complete(Unit)
                        releaseFirst.await(5, TimeUnit.SECONDS)
                    }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("ok")
                        .body("\"post-$n\"".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build(),
            connectivity = Connectivity { true },
        )
        val client = AppQueryClientImpl(http, cache = cache)

        val first = async {
            client.post("https://hub.example", "tok", "ns", "write", emptyMap(), String.serializer())
        }
        firstEntered.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            client.post("https://hub.example", "tok", "ns", "write", emptyMap(), String.serializer())
        }
        releaseFirst.countDown()

        assertEquals(NetworkOutcome.Success("post-1"), first.await())
        assertEquals(NetworkOutcome.Success("post-2"), second.await())
        assertEquals(2, calls.get())
        assertNull(client.peek("ns", "write", emptyMap(), String.serializer()))
    }

    @Test
    fun `invalid baseUrl throws without wedging inFlight for subsequent or concurrent calls`() = runTest {
        val client = AppQueryClientImpl(
            http = JsonHttp(clientReturning("\"ok\"") {}, Connectivity { true }),
            cache = InMemoryAppQueryCache(),
        )

        val first = runCatching {
            client.get("not-a-url", "tok", "ns", "e", emptyMap(), String.serializer())
        }
        assertTrue(first.exceptionOrNull() is IllegalArgumentException)

        val second = runCatching {
            client.get("not-a-url", "tok", "ns", "e", emptyMap(), String.serializer())
        }
        assertTrue(second.exceptionOrNull() is IllegalArgumentException)
    }
}
