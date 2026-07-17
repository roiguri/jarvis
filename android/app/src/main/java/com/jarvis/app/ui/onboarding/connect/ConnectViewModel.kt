package com.jarvis.app.ui.onboarding.connect

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.connect.ConnectResult
import com.jarvis.app.data.connect.HealthApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the verify screen shows while probing a server and once it settles. */
sealed interface ConnectVerifyUiState {
    data object Verifying : ConnectVerifyUiState
    data class Failed(val reason: ConnectResult) : ConnectVerifyUiState
    data class Verified(val baseUrl: String) : ConnectVerifyUiState
}

/**
 * Runs the connect-time health check and holds its result across a rotation, so
 * turning the phone mid-verify doesn't re-fire the request. [retry] re-runs it in
 * place (the "Try again" affordance).
 */
class ConnectViewModel(
    private val healthApi: HealthApi,
    private val baseUrl: String,
) : ViewModel() {

    private val _state = MutableStateFlow<ConnectVerifyUiState>(ConnectVerifyUiState.Verifying)
    val state: StateFlow<ConnectVerifyUiState> = _state.asStateFlow()

    val displayUrl: String get() = baseUrl

    init {
        verify()
    }

    fun retry() = verify()

    private fun verify() {
        _state.value = ConnectVerifyUiState.Verifying
        viewModelScope.launch {
            _state.value = when (val result = healthApi.check(baseUrl)) {
                is ConnectResult.Ok -> ConnectVerifyUiState.Verified(baseUrl)
                ConnectResult.NotJarvis,
                ConnectResult.Unreachable,
                ConnectResult.Timeout,
                ConnectResult.Offline,
                -> ConnectVerifyUiState.Failed(result)
            }
        }
    }

    companion object {
        fun factory(healthApi: HealthApi, baseUrl: String) = viewModelFactory {
            initializer { ConnectViewModel(healthApi, baseUrl) }
        }
    }
}
