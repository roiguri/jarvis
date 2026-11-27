package com.jarvis.app.ui.onboarding.connect

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.session.StartupState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ConnectConfirmViewModel(
    sessionRepository: SessionRepository,
    private val baseUrl: String,
) : ViewModel() {

    private val _target = MutableStateFlow<PairingTarget>(PairingTarget.Loading)
    val target: StateFlow<PairingTarget> = _target.asStateFlow()

    init {
        viewModelScope.launch {
            val newHost = baseUrl.host()
            _target.value = when (val startup = sessionRepository.resolveStartup()) {
                // Only a real, signed-in session is worth protecting. A stored
                // connection with no token has nothing to revoke and nothing to lose.
                is StartupState.SignedIn -> {
                    val current = startup.connection.baseUrl
                    if (current.trimEnd('/') == baseUrl.trimEnd('/')) {
                        PairingTarget.AlreadyConnected(newHost)
                    } else {
                        PairingTarget.Switch(currentHost = current.host(), newHost = newHost)
                    }
                }
                else -> PairingTarget.Fresh(newHost)
            }
        }
    }

    companion object {
        fun factory(sessionRepository: SessionRepository, baseUrl: String) = viewModelFactory {
            initializer { ConnectConfirmViewModel(sessionRepository, baseUrl) }
        }
    }
}

private fun String.host(): String = substringAfter("://").trimEnd('/').ifBlank { this }
