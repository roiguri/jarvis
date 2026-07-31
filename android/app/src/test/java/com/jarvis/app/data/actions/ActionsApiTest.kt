package com.jarvis.app.data.actions

import com.jarvis.app.data.network.Connectivity
import com.jarvis.app.data.network.JsonHttp
import com.jarvis.app.data.network.NetworkOutcome
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `POST /v1/actions`'s request shape, and the two outcomes this app actually branches on: a
 * bare `202` (the outcome is never in this response — it arrives later over SSE) and the
 * `already_resolved` refusal, whose `detail.state` is what lets a stale tap lock to the block's
 * real outcome without a refetch (architecture §5, Conventions).
 *
 * A fake `OkHttpClient` interceptor answering every call itself, not MockWebServer — the same
 * approach [com.jarvis.app.data.chat.MessagesApiUploadAttachmentTest] already uses.
 */
class ActionsApiTest {

    private fun clientReturning(responseJson: String?, code: Int, onRequest: (Request) -> Unit = {}): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                onRequest(chain.request())
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "Accepted" else "error")
                    .body((responseJson ?: "").toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

    private fun bodyText(request: Request): String {
        val buffer = Buffer()
        request.body!!.writeTo(buffer)
        return buffer.readUtf8()
    }

    @Test
    fun `posts message_id and action_id as JSON, bearer-authorized`() = runTest {
        var captured: Request? = null
        val api = ActionsApiImpl(JsonHttp(clientReturning("", 202) { captured = it }, Connectivity { true }))

        api.post(baseUrl = "https://hub.example", token = "tok", messageId = 42, actionId = "confirm")

        val request = captured!!
        assertEquals("https://hub.example/v1/actions", request.url.toString())
        assertEquals("POST", request.method)
        assertEquals("Bearer tok", request.header("Authorization"))
        assertEquals("""{"message_id":42,"action_id":"confirm"}""", bodyText(request))
    }

    @Test
    fun `a 202 with no body is a plain success`() = runTest {
        val api = ActionsApiImpl(JsonHttp(clientReturning("", 202), Connectivity { true }))

        val outcome = api.post(baseUrl = "https://hub.example", token = "tok", messageId = 1, actionId = "cancel")

        assertEquals(NetworkOutcome.Success(Unit), outcome)
    }

    @Test
    fun `offline refuses before ever touching the network`() = runTest {
        var requestSent = false
        val api = ActionsApiImpl(JsonHttp(clientReturning("", 202) { requestSent = true }, Connectivity { false }))

        val outcome = api.post(baseUrl = "https://hub.example", token = "tok", messageId = 1, actionId = "confirm")

        assertEquals(NetworkOutcome.Offline, outcome)
        assertFalse("the offline pre-flight must never reach the interceptor", requestSent)
    }

    @Test
    fun `an already_resolved refusal carries the settled state in detail`() = runTest {
        val errorJson = """{"error":{"code":"already_resolved","message":"This block has already been resolved.","detail":{"state":"cancelled"}}}"""
        val api = ActionsApiImpl(JsonHttp(clientReturning(errorJson, 422), Connectivity { true }))

        val outcome = api.post(baseUrl = "https://hub.example", token = "tok", messageId = 1, actionId = "confirm")

        assertTrue(outcome is NetworkOutcome.HttpFailure)
        val failure = outcome as NetworkOutcome.HttpFailure
        assertEquals(422, failure.status)
        assertEquals("already_resolved", failure.error?.code)
        assertEquals("cancelled", failure.error?.detail?.get("state")?.jsonPrimitive?.content)
    }

    @Test
    fun `an unknown-action refusal carries no detail`() = runTest {
        val errorJson = """{"error":{"code":"validation_error","message":"Unknown action `confirm` for a confirmation."}}"""
        val api = ActionsApiImpl(JsonHttp(clientReturning(errorJson, 422), Connectivity { true }))

        val outcome = api.post(baseUrl = "https://hub.example", token = "tok", messageId = 1, actionId = "confirm")

        val failure = outcome as NetworkOutcome.HttpFailure
        assertEquals("validation_error", failure.error?.code)
        assertEquals(null, failure.error?.detail)
    }
}
