package com.jarvis.app.data.network

import com.jarvis.app.data.model.protocolJson
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The wire shape the client must decode: every non-2xx response nests the error
 * under a single `error` key, with `retry_after_s` inline (not an HTTP header).
 * A mismatch here would pass every hand-built [ApiError] test while silently
 * dropping the real error on every failure response, so it is pinned against
 * literal JSON rather than a constructed object.
 */
class ApiErrorEnvelopeTest {

    @Test
    fun `decodes the nested error body with an inline retry_after_s`() {
        val json = """{"error":{"code":"rate_limited","message":"Too many attempts","retry_after_s":30}}"""

        val error = protocolJson.decodeFromString(ApiErrorEnvelope.serializer(), json).error

        assertEquals("rate_limited", error.code)
        assertEquals("Too many attempts", error.message)
        assertEquals(30, error.retryAfterSeconds)
    }

    @Test
    fun `retry_after_s is absent for errors that do not carry one`() {
        val json = """{"error":{"code":"invalid_credentials","message":"Wrong username or password"}}"""

        val error = protocolJson.decodeFromString(ApiErrorEnvelope.serializer(), json).error

        assertEquals("invalid_credentials", error.code)
        assertNull(error.retryAfterSeconds)
    }

    @Test
    fun `an unknown extra field the hub may add does not fail the decode`() {
        val json = """{"error":{"code":"internal_error","message":"boom","trace_id":"abc123"}}"""

        val error = protocolJson.decodeFromString(ApiErrorEnvelope.serializer(), json).error

        assertEquals("internal_error", error.code)
    }

    @Test
    fun `already_resolved's own detail carries the settled state`() {
        val json = """{"error":{"code":"already_resolved","message":"This block has already been resolved.","detail":{"state":"confirmed"}}}"""

        val error = protocolJson.decodeFromString(ApiErrorEnvelope.serializer(), json).error

        assertEquals("confirmed", error.detail?.get("state")?.jsonPrimitive?.content)
    }

    @Test
    fun `detail is absent for a code with nothing to add`() {
        val json = """{"error":{"code":"validation_error","message":"Unknown action."}}"""

        val error = protocolJson.decodeFromString(ApiErrorEnvelope.serializer(), json).error

        assertNull(error.detail)
    }
}
