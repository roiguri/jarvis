package com.jarvis.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.data.theme.ThemeChoice
import com.jarvis.app.data.theme.ThemePreferenceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val displayName: String = "",
    val signingOut: Boolean = false,
    val signedOut: Boolean = false,
)

/**
 * The Settings screen's state: the stored theme choice and the one way to change it, and
 * sign-out.
 *
 * The choice is read straight from the store rather than held here, so what the tiles show is
 * what is persisted — a write that failed leaves the old tile selected instead of a lie.
 *
 * `SessionRepository.signOut()` carries its own security reasoning (revoke the device on the
 * server, but never let an unreachable server trap a user signed in) — not re-litigated here.
 * [signOut] also clears the notification shade (`push.md`'s own client section): a signed-out
 * phone showing Jarvis message content is wrong on its own merits, and it is what keeps a
 * notification tap from ever reaching an unauthenticated Chat.
 */
class SettingsViewModel(
    private val themeStore: ThemePreferenceStore,
    private val sessionRepository: SessionRepository,
    // A function, not `Notifier` itself: `Notifier` needs a real `Context`, which a view-model
    // test has no reason to carry.
    private val cancelAllNotifications: () -> Unit,
) : ViewModel() {

    /** `null` only until the store has answered, so no tile is drawn selected on a guess. */
    val theme: StateFlow<ThemeChoice?> =
        themeStore.choice.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val name = sessionRepository.currentSession()?.connection?.displayName.orEmpty()
            _state.update { it.copy(displayName = name) }
        }
    }

    fun selectTheme(choice: ThemeChoice) {
        viewModelScope.launch { themeStore.set(choice) }
    }

    /**
     * `sessionRepository.signOut()` never leaves the local session half-cleared — it revokes the
     * device on the server best-effort, but the token, the connection and the message cache are
     * always cleared regardless of whether that reached the server (its own doc: "never let an
     * unreachable server trap a user signed in"). [cancelAllNotifications] rides after it for the
     * same reason: a signed-out phone still showing Jarvis message content in the shade is wrong
     * regardless of what the server saw, so it belongs beside every other thing this call already
     * clears unconditionally, not gated on the server call's own outcome.
     */
    fun signOut() {
        if (_state.value.signingOut || _state.value.signedOut) return
        _state.update { it.copy(signingOut = true) }
        viewModelScope.launch {
            sessionRepository.signOut()
            cancelAllNotifications()
            _state.update { it.copy(signingOut = false, signedOut = true) }
        }
    }

    companion object {
        fun factory(
            themeStore: ThemePreferenceStore,
            sessionRepository: SessionRepository,
            cancelAllNotifications: () -> Unit,
        ) = viewModelFactory {
            initializer { SettingsViewModel(themeStore, sessionRepository, cancelAllNotifications) }
        }
    }
}
