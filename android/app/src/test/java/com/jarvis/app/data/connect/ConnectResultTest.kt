package com.jarvis.app.data.connect

import com.jarvis.app.data.network.ApiError
import com.jarvis.app.data.network.NetworkOutcome
import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectResultTest {

    private fun health(service: String = "jarvis-app-hub") = HealthResponse(
        service = service,
        contractVersion = "1.0.0",
        historyEpoch = "epoch-1",
    )

    @Test
    fun `matching service is Ok`() {
        val h = health()
        assertEquals(ConnectResult.Ok(h), NetworkOutcome.Success(h).toConnectResult())
    }

    @Test
    fun `a different service is NotJarvis`() {
        val h = health(service = "some-other-service")
        assertEquals(ConnectResult.NotJarvis, NetworkOutcome.Success(h).toConnectResult())
    }

    @Test
    fun `an empty service is NotJarvis`() {
        val h = health(service = "")
        assertEquals(ConnectResult.NotJarvis, NetworkOutcome.Success(h).toConnectResult())
    }

    @Test
    fun `offline, timeout, unreachable pass through`() {
        assertEquals(ConnectResult.Offline, NetworkOutcome.Offline.toConnectResult())
        assertEquals(ConnectResult.Timeout, NetworkOutcome.Timeout.toConnectResult())
        assertEquals(ConnectResult.Unreachable, NetworkOutcome.Unreachable.toConnectResult())
    }

    @Test
    fun `a 200 that does not parse is NotJarvis`() {
        assertEquals(ConnectResult.NotJarvis, NetworkOutcome.UnexpectedBody.toConnectResult())
    }

    @Test
    fun `an HTTP error from something else is NotJarvis`() {
        val outcome = NetworkOutcome.HttpFailure(404, ApiError("x", "y"))
        assertEquals(ConnectResult.NotJarvis, outcome.toConnectResult())
    }
}
