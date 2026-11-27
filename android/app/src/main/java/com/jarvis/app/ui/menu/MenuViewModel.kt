package com.jarvis.app.ui.menu

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.apps.AppDto
import com.jarvis.app.data.apps.AppOrderStore
import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.AppsCache
import com.jarvis.app.data.session.ActiveSession
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.ui.apps.AppCatalog
import com.jarvis.app.ui.apps.AppCatalogEntry
import com.jarvis.app.ui.apps.AppRowModel
import com.jarvis.app.ui.apps.appRows
import com.jarvis.app.ui.apps.applySavedOrder
import com.jarvis.app.ui.apps.moveItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

data class MenuUiState(
    val apps: List<AppRowModel> = emptyList(),
    val appsLoaded: Boolean = false,
)

/**
 * The apps drawer's state: the app list and the owner's arrangement of it.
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
    private val queryClient: AppQueryClient? = null,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val _state = MutableStateFlow(MenuUiState())
    val state: StateFlow<MenuUiState> = _state.asStateFlow()

    /** The owner's arrangement, as read from disk and then as they rearrange it. */
    private var savedOrder: List<String> = emptyList()
    private var prefetchJob: Job? = null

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
            if (_state.value.apps.isEmpty()) {
                val persisted = appsCache.loadPersisted()
                if (persisted.isNotEmpty()) {
                    _state.update {
                        it.copy(
                            apps = applySavedOrder(appRows(persisted, catalog), savedOrder),
                            appsLoaded = true,
                        )
                    }
                }
            } else {
                _state.update { it.copy(apps = applySavedOrder(it.apps, savedOrder)) }
            }

            val session = sessionRepository.currentSession()
            if (session == null) {
                _state.update { it.copy(appsLoaded = true) }
                return@launch
            }
            val declared = appsCache.refresh(session.connection.baseUrl, session.token)
            val orderedRows = applySavedOrder(appRows(declared, catalog), savedOrder)
            _state.update {
                it.copy(apps = orderedRows, appsLoaded = true)
            }
            maybePrefetchTopApp(session, declared, orderedRows)
        }
    }

    private fun maybePrefetchTopApp(
        session: ActiveSession,
        declared: List<AppDto>,
        orderedRows: List<AppRowModel>,
    ) {
        val client = queryClient ?: return
        val topNs = orderedRows.firstOrNull()?.ns ?: return
        val entryId = rootEntryIdFor(topNs) ?: return
        val declaredGet = declared
            .firstOrNull { it.ns == topNs }
            ?.entries
            ?.any { it.id == entryId && it.method == "GET" } == true
        if (!declaredGet) return
        if (prefetchJob?.isActive == true) return

        prefetchJob = viewModelScope.launch {
            val cached = client.peek(topNs, entryId, emptyMap(), JsonElement.serializer())
            if (cached != null && nowMs() - cached.fetchedAtMs < PREFETCH_TTL_MS) {
                return@launch
            }
            client.get(
                baseUrl = session.connection.baseUrl,
                token = session.token,
                ns = topNs,
                entryId = entryId,
                params = emptyMap(),
                deserializer = JsonElement.serializer(),
            )
        }
    }

    private fun rootEntryIdFor(ns: String): String? = when (ns) {
        "travel" -> "tile"
        "memory" -> "list"
        "fitness" -> "dashboard"
        "collections" -> "home"
        else -> null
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

    companion object {
        const val PREFETCH_TTL_MS = 60_000L

        fun factory(
            sessionRepository: SessionRepository,
            appsCache: AppsCache,
            appOrderStore: AppOrderStore,
            queryClient: AppQueryClient? = null,
        ) = viewModelFactory {
            initializer {
                MenuViewModel(
                    sessionRepository = sessionRepository,
                    appsCache = appsCache,
                    appOrderStore = appOrderStore,
                    queryClient = queryClient,
                )
            }
        }
    }
}
