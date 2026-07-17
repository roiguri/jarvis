package com.jarvis.app.data.connect

import com.jarvis.app.data.network.NetworkOutcome

/** The hub's own service name, as reported on `/v1/health`. */
private const val HUB_SERVICE = "jarvis-app-hub"

/** The verify outcome as the Connect screen sees it. */
sealed interface ConnectResult {
    data class Ok(val health: HealthResponse) : ConnectResult
    data object NotJarvis : ConnectResult    // reachable, wrong shape
    data object Unreachable : ConnectResult  // wrong address / refused
    data object Timeout : ConnectResult      // no reply in time
    data object Offline : ConnectResult      // device has no network
}

fun NetworkOutcome<HealthResponse>.toConnectResult(): ConnectResult = when (this) {
    is NetworkOutcome.Success ->
        if (body.service == HUB_SERVICE) ConnectResult.Ok(body) else ConnectResult.NotJarvis
    NetworkOutcome.Offline -> ConnectResult.Offline
    NetworkOutcome.Timeout -> ConnectResult.Timeout
    NetworkOutcome.Unreachable -> ConnectResult.Unreachable
    // A 200 that doesn't parse, or any HTTP status from something that isn't the
    // hub, both mean "something is there, but it isn't Jarvis".
    NetworkOutcome.UnexpectedBody -> ConnectResult.NotJarvis
    is NetworkOutcome.HttpFailure -> ConnectResult.NotJarvis
}
