package com.jarvis.app.ui.menu

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MenuUiState(
    val displayName: String = "",
    val signingOut: Boolean = false,
    val signedOut: Boolean = false,
)

/**
 * The menu panel's state, and the only place sign-out lives.
 *
 * `SessionRepository.signOut()` carries its own security reasoning (revoke the device on
 * the server, but never let an unreachable server trap a user signed in) — not
 * re-litigated here.
 */
class MenuViewModel(
    private val sessionRepository: SessionRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(MenuUiState())
    val state: StateFlow<MenuUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val session = sessionRepository.currentSession()
            _state.update {
                it.copy(displayName = session?.connection?.displayName.orEmpty())
            }
        }
    }

    fun signOut() {
        if (_state.value.signingOut || _state.value.signedOut) return
        _state.update { it.copy(signingOut = true) }
        viewModelScope.launch {
            sessionRepository.signOut()
            _state.update { it.copy(signingOut = false, signedOut = true) }
        }
    }

    companion object {
        fun factory(sessionRepository: SessionRepository) = viewModelFactory {
            initializer { MenuViewModel(sessionRepository) }
        }
    }
}
