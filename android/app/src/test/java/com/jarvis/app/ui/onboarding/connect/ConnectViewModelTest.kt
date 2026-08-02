package com.jarvis.app.ui.onboarding.connect

import com.jarvis.app.data.connect.ConnectResult
import com.jarvis.app.data.connect.HealthApi
import com.jarvis.app.data.connect.HealthResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectViewModelTest {

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun health() = HealthResponse(
        service = "jarvis-app-hub",
        contractVersion = "1.0.0",
        historyEpoch = "epoch-1",
    )

    private fun vmWith(result: ConnectResult) = ConnectViewModel(
        healthApi = object : HealthApi {
            override suspend fun check(baseUrl: String) = result
        },
        baseUrl = "https://jarvis.home.lan",
    )

    @Test
    fun `ok advances to Verified with the base url`() = runTest {
        val vm = vmWith(ConnectResult.Ok(health()))
        advanceUntilIdle()
        assertEquals(
            ConnectVerifyUiState.Verified("https://jarvis.home.lan"),
            vm.state.value,
        )
    }

    @Test
    fun `a reachability failure surfaces as Failed with the reason`() = runTest {
        val vm = vmWith(ConnectResult.Unreachable)
        advanceUntilIdle()
        assertEquals(
            ConnectVerifyUiState.Failed(ConnectResult.Unreachable),
            vm.state.value,
        )
    }

    @Test
    fun `not jarvis surfaces as Failed with the reason`() = runTest {
        val vm = vmWith(ConnectResult.NotJarvis)
        advanceUntilIdle()
        assertEquals(
            ConnectVerifyUiState.Failed(ConnectResult.NotJarvis),
            vm.state.value,
        )
    }

    @Test
    fun `retry re-runs verification and can flip the outcome`() = runTest {
        var result: ConnectResult = ConnectResult.Unreachable
        val vm = ConnectViewModel(
            healthApi = object : HealthApi {
                override suspend fun check(baseUrl: String) = result
            },
            baseUrl = "https://jarvis.home.lan",
        )
        advanceUntilIdle()
        assertTrue(vm.state.value is ConnectVerifyUiState.Failed)

        result = ConnectResult.Ok(health())
        vm.retry()
        advanceUntilIdle()
        assertEquals(
            ConnectVerifyUiState.Verified("https://jarvis.home.lan"),
            vm.state.value,
        )
    }
}
