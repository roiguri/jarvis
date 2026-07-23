package com.jarvis.app.data.network

import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The header logic behind [AttachmentImageLoaderFactory]'s auth interceptor — pulled out as a
 * pure function so it is tested without standing up `okhttp3.Interceptor.Chain`.
 */
class AttachmentAuthTest {

    private fun request(url: String = "https://hub.example/v1/attachments/att_1") =
        Request.Builder().url(url).build()

    @Test
    fun `attaches the device token when the request host matches the signed-in hub`() {
        val authorized = withAttachmentAuth(request(), token = "secret-token", expectedHost = "hub.example")

        assertEquals("Bearer secret-token", authorized.header("Authorization"))
    }

    @Test
    fun `no active session leaves the request untouched`() {
        val original = request()
        val result = withAttachmentAuth(original, token = null, expectedHost = "hub.example")

        assertNull(result.header("Authorization"))
    }

    @Test
    fun `a request to a different host never gets the token, even with one in hand`() {
        // Not exploitable today (this loader only ever fetches hub attachment URLs) — this is
        // the backstop for the day it fetches anything else.
        val elsewhere = request(url = "https://not-the-hub.example/v1/attachments/att_1")

        val result = withAttachmentAuth(elsewhere, token = "secret-token", expectedHost = "hub.example")

        assertNull(result.header("Authorization"))
    }

    @Test
    fun `no resolvable hub host (session present but base_url unparsable) withholds the token`() {
        val result = withAttachmentAuth(request(), token = "secret-token", expectedHost = null)

        assertNull(result.header("Authorization"))
    }
}
