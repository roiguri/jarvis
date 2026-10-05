package com.jarvis.app.data.apps

import com.jarvis.app.data.network.Connectivity
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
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
import org.junit.Assert.assertTrue
import org.junit.Test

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
}
