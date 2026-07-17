package com.jarvis.app.data.connect

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * GET /v1/health response: just enough to tell "this is a Jarvis hub" from
 * anything else answering at that address, and to spot a contract skew.
 */
@Serializable
data class HealthResponse(
    val service: String,
    @SerialName("contract_version") val contractVersion: String,
)
