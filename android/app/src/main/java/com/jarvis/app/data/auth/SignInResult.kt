package com.jarvis.app.data.auth

import com.jarvis.app.data.network.NetworkOutcome

/**
 * The sign-in outcome as the Sign-in screen sees it. Pure mapping over a
 * [NetworkOutcome] — the single highest-value unit-test target in the feature,
 * so it stays Android-free.
 */
sealed interface SignInResult {
    data class Ok(val session: SignInResponse) : SignInResult

    /** 401 invalid_credentials — one message; never reveals which field. */
    data object InvalidCredentials : SignInResult

    /** 429 rate_limited — [retryAfterSeconds] drives the live countdown. */
    data class RateLimited(val retryAfterSeconds: Int) : SignInResult

    /** 503 service_unavailable — transient argon2 load; brief auto-retry, not a countdown. */
    data object Busy : SignInResult

    /** Offline / unreachable / timeout — "your details weren't sent". */
    data object NetworkError : SignInResult

    /** 400 bad_request — defensive; rendered with the generic invalid message. */
    data object MalformedRequest : SignInResult
}

/** Default countdown if a 429 somehow arrives without a retry-after in its body. */
private const val RATE_LIMIT_FALLBACK_SECONDS = 60

fun NetworkOutcome<SignInResponse>.toSignInResult(): SignInResult = when (this) {
    is NetworkOutcome.Success -> SignInResult.Ok(body)
    NetworkOutcome.Offline,
    NetworkOutcome.Timeout,
    NetworkOutcome.Unreachable,
    NetworkOutcome.UnexpectedBody,
    -> SignInResult.NetworkError
    is NetworkOutcome.HttpFailure -> when (status) {
        401 -> SignInResult.InvalidCredentials
        429 -> SignInResult.RateLimited(error?.retryAfterSeconds ?: RATE_LIMIT_FALLBACK_SECONDS)
        503 -> SignInResult.Busy
        400 -> SignInResult.MalformedRequest
        else -> SignInResult.NetworkError
    }
}
