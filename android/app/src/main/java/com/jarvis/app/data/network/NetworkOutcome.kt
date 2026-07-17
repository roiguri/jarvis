package com.jarvis.app.data.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The uniform error body the hub returns for every non-2xx JSON response. */
@Serializable
data class ApiError(
    val code: String,
    val message: String,
    @SerialName("retry_after_s") val retryAfterSeconds: Int? = null,
)

/** The envelope every non-2xx response nests [ApiError] inside: `{"error": {...}}`. */
@Serializable
internal data class ApiErrorEnvelope(val error: ApiError)

/**
 * The generic outcome of one HTTP call, before it's mapped to a screen-facing
 * result. Distinguishes the failure causes the UI treats differently:
 *
 *  - [Offline]        — the device has no network transport (decided by a
 *                       pre-flight, so it resolves instantly instead of waiting
 *                       out a doomed connect).
 *  - [Timeout]        — a connect/read/call timeout (the host may exist but
 *                       isn't answering in time).
 *  - [Unreachable]    — DNS failure / connection refused with a network present.
 *  - [UnexpectedBody] — a 2xx whose body doesn't parse as the expected type
 *                       (something is there, but it isn't speaking our protocol).
 *  - [HttpFailure]    — a non-2xx status, with the parsed [ApiError] when the
 *                       body decoded.
 */
sealed interface NetworkOutcome<out T> {
    data class Success<T>(val body: T) : NetworkOutcome<T>
    data class HttpFailure(
        val status: Int,
        val error: ApiError?,
    ) : NetworkOutcome<Nothing>

    data object Offline : NetworkOutcome<Nothing>
    data object Timeout : NetworkOutcome<Nothing>
    data object Unreachable : NetworkOutcome<Nothing>
    data object UnexpectedBody : NetworkOutcome<Nothing>
}
