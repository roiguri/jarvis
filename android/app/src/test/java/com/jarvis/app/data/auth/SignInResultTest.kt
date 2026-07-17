package com.jarvis.app.data.auth

import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.NetworkOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInResultTest {

    private fun httpFailure(status: Int, code: String? = null, retryAfter: Int? = null) =
        NetworkOutcome.HttpFailure(
            status = status,
            error = code?.let { ApiError(code = it, message = "x", retryAfterSeconds = retryAfter) },
        )

    private val session = SignInResponse(
        deviceId = "d_1",
        deviceToken = "tok",
        user = UserInfo(userId = "alex", displayName = "Alex"),
    )

    @Test
    fun `success carries the session`() {
        val result = NetworkOutcome.Success(session).toSignInResult()
        assertEquals(SignInResult.Ok(session), result)
    }

    @Test
    fun `401 invalid_credentials maps to InvalidCredentials`() {
        assertEquals(
            SignInResult.InvalidCredentials,
            httpFailure(401, "invalid_credentials").toSignInResult(),
        )
    }

    @Test
    fun `a 401 with no code still reads as invalid credentials`() {
        assertEquals(SignInResult.InvalidCredentials, httpFailure(401).toSignInResult())
    }

    @Test
    fun `429 carries the retry-after seconds from the error body`() {
        assertEquals(
            SignInResult.RateLimited(47),
            httpFailure(429, "rate_limited", retryAfter = 47).toSignInResult(),
        )
    }

    @Test
    fun `429 without a retry-after in the body falls back, does not crash`() {
        val result = httpFailure(429, "rate_limited").toSignInResult()
        assertTrue(result is SignInResult.RateLimited && result.retryAfterSeconds > 0)
    }

    @Test
    fun `503 maps to Busy`() {
        assertEquals(SignInResult.Busy, httpFailure(503, "service_unavailable").toSignInResult())
    }

    @Test
    fun `400 maps to MalformedRequest`() {
        assertEquals(SignInResult.MalformedRequest, httpFailure(400, "bad_request").toSignInResult())
    }

    @Test
    fun `transport failures all map to NetworkError`() {
        val outcomes = listOf(
            NetworkOutcome.Offline,
            NetworkOutcome.Timeout,
            NetworkOutcome.Unreachable,
            NetworkOutcome.UnexpectedBody,
        )
        outcomes.forEach { outcome ->
            assertEquals(SignInResult.NetworkError, outcome.toSignInResult())
        }
    }

    @Test
    fun `an unexpected status maps to NetworkError`() {
        assertEquals(SignInResult.NetworkError, httpFailure(500).toSignInResult())
    }
}
