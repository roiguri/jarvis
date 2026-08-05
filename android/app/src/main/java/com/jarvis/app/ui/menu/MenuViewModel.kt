package com.jarvis.app.ui.menu

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.apps.AppOrderStore
import com.jarvis.app.data.apps.AppsCache
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.ui.apps.AppCatalog
import com.jarvis.app.ui.apps.AppCatalogEntry
import com.jarvis.app.ui.apps.AppTileModel
import com.jarvis.app.ui.apps.appTiles
import com.jarvis.app.ui.apps.applySavedOrder
import com.jarvis.app.ui.apps.moveItem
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
    val editingApps: Boolean = false,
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
    private val appOrderStore: AppOrderStore,
    // Defaulted, and injectable for the same reason `appTiles` takes it: the shipped
    // catalog holds one app, so rearranging cannot be exercised against it at all.
    private val catalog: Map<String, AppCatalogEntry> = AppCatalog.entries,
) : ViewModel() {

    private val _state = MutableStateFlow(MenuUiState())
    val state: StateFlow<MenuUiState> = _state.asStateFlow()

    /** The owner's arrangement, as read from disk and then as they rearrange it. */
    private var savedOrder: List<String> = emptyList()

    init {
        // Whatever was seen last, drawn before the network is asked, so re-opening the
        // menu does not blink through an empty grid on the way to the same content.
        val known = appsCache.lastKnown()
        _state.update { it.copy(apps = appTiles(known, catalog), appsLoaded = known.isNotEmpty()) }

        viewModelScope.launch {
            savedOrder = appOrderStore.order()
            _state.update { it.copy(apps = applySavedOrder(it.apps, savedOrder)) }

            val session = sessionRepository.currentSession()
            _state.update {
                it.copy(displayName = session?.connection?.displayName.orEmpty())
            }
            if (session == null) {
                _state.update { it.copy(appsLoaded = true) }
                return@launch
            }
            val declared = appsCache.refresh(session.connection.baseUrl, session.token)
            _state.update {
                it.copy(apps = applySavedOrder(appTiles(declared, catalog), savedOrder), appsLoaded = true)
            }
        }
    }

    fun enterEditMode() {
        _state.update { it.copy(editingApps = true) }
    }

    fun exitEditMode() {
        _state.update { it.copy(editingApps = false) }
    }

    /**
     * Applies one completed drag, and writes it out immediately.
     *
     * Persisting here rather than on Done keeps Done a way to leave rather than a commit:
     * backing out of the menu, or the process dying mid-arrangement, loses nothing.
     */
    fun moveApp(from: Int, to: Int) {
        val reordered = moveItem(_state.value.apps, from, to)
        if (reordered === _state.value.apps) return
        _state.update { it.copy(apps = reordered) }
        savedOrder = reordered.map { it.ns }
        viewModelScope.launch { appOrderStore.store(savedOrder) }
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
        fun factory(
            sessionRepository: SessionRepository,
            appsCache: AppsCache,
            appOrderStore: AppOrderStore,
        ) = viewModelFactory {
            initializer { MenuViewModel(sessionRepository, appsCache, appOrderStore) }
        }
    }
}
