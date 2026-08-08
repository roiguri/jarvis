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
)

/**
 * The apps drawer's state, and the only place sign-out lives.
 *
 * `SessionRepository.signOut()` carries its own security reasoning (revoke the device on
 * the server, but never let an unreachable server trap a user signed in) — not
 * re-litigated here.
 *
 * **This outlives the drawer it draws.** It is scoped to the chat screen the drawer opens over,
 * not to a destination, so it is built once per visit to chat and survives every open and close.
 * See [opened] for what that costs and who has to pay it.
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
        opened()
    }

    /**
     * Re-reads the app list. **Called every single time the drawer is opened, and that call is
     * the invariant** — `apps.md` requires it, because the hub forgets its registry on restart
     * and a list that is merely old would draw a working row for an agent that has gone away.
     *
     * It used to cost nothing to honour: the menu was a destination, so every open built a new
     * view-model and this ran in `init`. The drawer is state inside the chat screen, so this
     * view-model now outlives every open and **nothing re-runs unless the caller asks**. A
     * `MenuViewModel` that quietly stopped refreshing would look completely normal right up
     * until an agent disappeared, which is why `MenuViewModelTest` opens twice and counts.
     */
    fun opened() {
        // Whatever was seen last, drawn before the network is asked, so opening does not blink
        // through an empty list on the way to the same content.
        //
        // **Seeded only when there is nothing drawn yet, and in the owner's order.** Re-seeding on
        // every open used to rebuild the list in CATALOG order and let the coroutine below re-sort
        // it a frame later, so every open visibly flashed the rows back to their original
        // positions and then shuffled them. A list already on screen is already right — the
        // refresh below is what corrects it, and it replaces the list without an empty state in
        // between.
        if (_state.value.apps.isEmpty()) {
            val known = appsCache.lastKnown()
            _state.update {
                it.copy(
                    apps = applySavedOrder(appTiles(known, catalog), savedOrder),
                    appsLoaded = known.isNotEmpty(),
                )
            }
        }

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

    /**
     * Applies one completed drag, and writes it out immediately.
     *
     * Written on every swap rather than at the end of some arrangement session, because there is
     * no session to end: backing out of the menu, or the process dying mid-drag, loses nothing.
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
