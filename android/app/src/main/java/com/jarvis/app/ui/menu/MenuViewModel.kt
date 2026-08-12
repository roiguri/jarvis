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
import com.jarvis.app.ui.apps.AppRowModel
import com.jarvis.app.ui.apps.appRows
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
    val apps: List<AppRowModel> = emptyList(),
    val appsLoaded: Boolean = false,
)

/**
 * The apps drawer's state, and the only place sign-out lives.
 *
 * `SessionRepository.signOut()` carries its own security reasoning (revoke the device on
 * the server, but never let an unreachable server trap a user signed in) — not
 * re-litigated here. [signOut] also clears the notification shade (`push.md`'s own client
 * section) — a signed-out phone showing Jarvis message content is wrong on its own merits,
 * and it is what keeps a notification tap from ever reaching an unauthenticated Chat.
 *
 * **This outlives the drawer it draws.** It is scoped to the chat screen the drawer opens over,
 * not to a destination, so it is built once per visit to chat and survives every open and close.
 * See [opened] for what that costs and who has to pay it.
 */
class MenuViewModel(
    private val sessionRepository: SessionRepository,
    private val appsCache: AppsCache,
    private val appOrderStore: AppOrderStore,
    // Defaulted, and injectable for the same reason `appRows` takes it: the shipped
    // catalog holds one app, so rearranging cannot be exercised against it at all.
    private val catalog: Map<String, AppCatalogEntry> = AppCatalog.entries,
    // A function, not `Notifier` itself, for the same reason `ChatScreen`'s own
    // `onChatForegrounded` takes one rather than the concrete class: `Notifier` needs a real
    // `Context`, which every other test here has no reason to carry. Defaulted to a no-op so
    // every existing construction of this class — none of which cares about the shade — keeps
    // compiling unchanged; [factory] below supplies the real one.
    private val cancelAllNotifications: () -> Unit = {},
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
                    apps = applySavedOrder(appRows(known, catalog), savedOrder),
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
                it.copy(apps = applySavedOrder(appRows(declared, catalog), savedOrder), appsLoaded = true)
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
            sessionRepository: SessionRepository,
            appsCache: AppsCache,
            appOrderStore: AppOrderStore,
            cancelAllNotifications: () -> Unit,
        ) = viewModelFactory {
            initializer {
                MenuViewModel(
                    sessionRepository,
                    appsCache,
                    appOrderStore,
                    cancelAllNotifications = cancelAllNotifications,
                )
            }
        }
    }
}
