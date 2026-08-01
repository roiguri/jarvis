package com.jarvis.app.data.push

import com.jarvis.app.data.network.Connectivity
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `POST /v1/push/register`'s request shape (`docs/CONTRACT.md`, `PushRegisterRequest`):
 * the const `platform`, the FCM token in `token_or_topic`, and the bearer header carrying
 * device identity instead of the body naming it.
 *
 * A fake `OkHttpClient` interceptor answering every call itself, the same approach
 * [com.jarvis.app.data.actions.ActionsApiTest] uses.
 */
class PushApiTest {

    private fun clientReturning(code: Int, onRequest: (Request) -> Unit = {}): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                onRequest(chain.request())
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "OK" else "error")
                    .body("".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

    private fun bodyText(request: Request): String {
        val buffer = Buffer()
        request.body!!.writeTo(buffer)
        return buffer.readUtf8()
    }

    @Test
    fun `posts platform and token_or_topic as JSON, bearer-authorized`() = runTest {
        var captured: Request? = null
        val api = PushApiImpl(JsonHttp(clientReturning(200) { captured = it }, Connectivity { true }))

        api.register(baseUrl = "https://hub.example", token = "tok", fcmToken = "fcm-token-abc")

        val request = captured!!
        assertEquals("https://hub.example/v1/push/register", request.url.toString())
        assertEquals("POST", request.method)
        assertEquals("Bearer tok", request.header("Authorization"))
        assertEquals("""{"platform":"android","token_or_topic":"fcm-token-abc"}""", bodyText(request))
    }

    @Test
    fun `trims a trailing slash off the base URL`() = runTest {
        var captured: Request? = null
        val api = PushApiImpl(JsonHttp(clientReturning(200) { captured = it }, Connectivity { true }))

        api.register(baseUrl = "https://hub.example/", token = "tok", fcmToken = "fcm-token-abc")

        assertEquals("https://hub.example/v1/push/register", captured!!.url.toString())
    }

    @Test
    fun `a 2xx with no body is a plain success`() = runTest {
        val api = PushApiImpl(JsonHttp(clientReturning(200), Connectivity { true }))

        val outcome = api.register(baseUrl = "https://hub.example", token = "tok", fcmToken = "fcm-token-abc")

        assertEquals(NetworkOutcome.Success(Unit), outcome)
    }

    @Test
    fun `offline refuses before ever touching the network`() = runTest {
        var requestSent = false
        val api = PushApiImpl(JsonHttp(clientReturning(200) { requestSent = true }, Connectivity { false }))

        val outcome = api.register(baseUrl = "https://hub.example", token = "tok", fcmToken = "fcm-token-abc")

        assertEquals(NetworkOutcome.Offline, outcome)
        assertEquals(false, requestSent)
    }
}
