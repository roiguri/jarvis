package com.jarvis.app.data.connect

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * GET /v1/health response: just enough to tell "this is a Jarvis hub" from
 * anything else answering at that address, to spot a contract skew, and to tell whether this
 * is even the same hub *database* the client last synced against — a wipe-and-recreate reuses
 * ids from 1, so [historyEpoch] (not a message id) is what a rebuild cannot fake.
 */
@Serializable
data class HealthResponse(
    val service: String,
    @SerialName("contract_version") val contractVersion: String,
    @SerialName("history_epoch") val historyEpoch: String,
)
