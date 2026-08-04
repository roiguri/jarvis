package com.jarvis.app.ui.menu

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.apps.AppsCache
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.ui.apps.AppTileModel
import com.jarvis.app.ui.apps.appTiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MenuUiState(
    val displayName: String = "",
    val signingOut: Boolean = false,
    val signedOut: Boolean = false,
    val apps: List<AppTileModel> = emptyList(),
    val appsLoaded: Boolean = false,
)

/**
 * The menu panel's state, and the only place sign-out lives.
 *
 * `SessionRepository.signOut()` carries its own security reasoning (revoke the device on
 * the server, but never let an unreachable server trap a user signed in) — not
 * re-litigated here.
 *
 * The app list is re-read every time this panel is opened rather than held for the
 * process: the server forgets its registry on restart and an app is drawn as unavailable
 * exactly when the agent is not offering it, so a list that is merely old would draw a
 * working tile for an agent that has gone away.
 */
class MenuViewModel(
    private val sessionRepository: SessionRepository,
    private val appsCache: AppsCache,
) : ViewModel() {

    private val _state = MutableStateFlow(MenuUiState())
    val state: StateFlow<MenuUiState> = _state.asStateFlow()

    init {
        // Whatever was seen last, drawn before the network is asked, so re-opening the
        // menu does not blink through an empty grid on the way to the same content.
        val known = appsCache.lastKnown()
        _state.update { it.copy(apps = appTiles(known), appsLoaded = known.isNotEmpty()) }

        viewModelScope.launch {
            val session = sessionRepository.currentSession()
            _state.update {
                it.copy(displayName = session?.connection?.displayName.orEmpty())
            }
            if (session == null) {
                _state.update { it.copy(appsLoaded = true) }
                return@launch
            }
            val declared = appsCache.refresh(session.connection.baseUrl, session.token)
            _state.update { it.copy(apps = appTiles(declared), appsLoaded = true) }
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
        fun factory(sessionRepository: SessionRepository, appsCache: AppsCache) = viewModelFactory {
            initializer { MenuViewModel(sessionRepository, appsCache) }
        }
    }
}
