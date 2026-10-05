package com.jarvis.app.ui.apps.collections

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.CollectionDetailDto
import com.jarvis.app.data.apps.CollectionsHomeDto
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What the home list is showing, or why it is not.
 *
 * The failure cases are kept apart for the same reason the other apps keep them apart: an
 * agent that never answered is not the same news as one that answered with an error, and
 * folding a silent agent into [Loaded] with nothing in it would read as "you have no
 * collections".
 */
sealed interface CollectionsUiState {
    data object Loading : CollectionsUiState

    data class Loaded(val home: CollectionsHome) : CollectionsUiState

    /** The agent never answered. Distinct from [Failed] so the screen can say which. */
    data object TimedOut : CollectionsUiState

    data class Failed(val message: String) : CollectionsUiState
}

/** What one opened collection is showing, or why it is not. */
sealed interface CollectionUiState {
    data object Loading : CollectionUiState

    data class Loaded(val detail: CollectionDetailDto) : CollectionUiState

    /** The agent never answered. Distinct from [Failed] so the screen can say which. */
    data object TimedOut : CollectionUiState

    data class Failed(val message: String) : CollectionUiState

    /**
     * The agent answered that this collection no longer exists — deleted in chat while the
     * home list on screen was stale. Not a failure: retrying can never bring it back.
     */
    data object Gone : CollectionUiState
}

/**
 * The collection being looked at. [name] is what home already knew it as, so the header can
 * name it while its own answer is still on the way. [itemId] is the item whose sheet is open,
 * if any: the id and not the item, so the sheet always draws what the latest answer says.
 * [filters] are what the reader has narrowed it by; they live and die with the open collection,
 * so leaving it clears them.
 */
data class OpenCollection(
    val id: Int,
    val name: String,
    val state: CollectionUiState,
    val itemId: Int? = null,
    val filters: CollectionFilters = CollectionFilters(),
)

/**
 * The collections app's two levels: the home list, and one collection opened from it.
 *
 * **One instance spans both**, the way memory's spans its folders: the home list stays loaded
 * underneath an opened collection, so walking back out costs no wait. Which collection is open
 * is query state — opening one issues a load — so it lives here, and the screen replays it
 * across process death.
 *
 * Home's retry is reachable only from the two failure notices, which replace the whole screen,
 * so a retry never has a loaded list underneath it to keep drawing.
 */
class CollectionsViewModel(
    private val sessionRepository: SessionRepository,
    private val queryClient: AppQueryClient,
    private val ns: String,
) : ViewModel() {

    private val _state = MutableStateFlow<CollectionsUiState>(CollectionsUiState.Loading)
    val state: StateFlow<CollectionsUiState> = _state.asStateFlow()

    private val _open = MutableStateFlow<OpenCollection?>(null)
    val open: StateFlow<OpenCollection?> = _open.asStateFlow()

    private var inFlight: Job? = null
    private var collectionJob: Job? = null
    private var refreshJob: Job? = null

    init {
        load()
    }

    /** Opens [id], called [name] on the list it was tapped from. */
    fun openCollection(id: Int, name: String) {
        loadCollection(id, name)
    }

    /** Opens [itemId]'s sheet over the collection, when the collection is loaded and has it. */
    fun openItem(itemId: Int) {
        val current = _open.value ?: return
        val loaded = current.state as? CollectionUiState.Loaded ?: return
        if (loaded.detail.items.none { it.itemId == itemId }) return
        _open.value = current.copy(itemId = itemId)
    }

    /** Picks one section ([NO_SECTION_KEY] for the items with none), or every section for null. */
    fun pickSection(key: String?) {
        updateFilters { it.copy(section = key) }
    }

    /** Adds [tag] to the chosen tags, or takes it off if it is already there. */
    fun toggleTag(tag: String) {
        updateFilters { it.copy(tags = if (tag in it.tags) it.tags - tag else it.tags + tag) }
    }

    fun clearTags() {
        updateFilters { it.copy(tags = emptyList()) }
    }

    fun clearFilters() {
        updateFilters { CollectionFilters() }
    }

    private fun updateFilters(change: (CollectionFilters) -> CollectionFilters) {
        val current = _open.value ?: return
        _open.value = current.copy(filters = change(current.filters))
    }

    fun closeItem() {
        _open.value = _open.value?.copy(itemId = null)
    }

    /**
     * One step back: the sheet if one is open, otherwise the collection. A no-op when neither
     * is, so the caller can leave the gesture to the platform.
     */
    fun back() {
        if (_open.value?.itemId != null) closeItem() else closeCollection()
    }

    /** Back to the list. A no-op when nothing is open. */
    fun closeCollection() {
        if (_open.value == null) return
        collectionJob?.cancel()
        _open.value = null
        refreshHome()
    }

    fun retryCollection() {
        val current = _open.value ?: return
        if (current.state is CollectionUiState.Loading) return
        loadCollection(current.id, current.name, current.itemId, current.filters)
    }

    /** Re-enters a collection, and the sheet over it, that the screen remembered across process death. */
    fun restore(id: Int, itemId: Int?) {
        if (_open.value?.id != id) loadCollection(id, name = "", itemId = itemId)
    }

    fun retry() {
        if (_state.value is CollectionsUiState.Loading) return
        load()
    }

    private fun load() {
        inFlight?.cancel()
        _state.value = CollectionsUiState.Loading
        inFlight = viewModelScope.launch {
            val session = sessionRepository.currentSession()
            if (session == null) {
                _state.value = CollectionsUiState.Failed("You are not signed in.")
                return@launch
            }
            val outcome = queryClient.get(
                baseUrl = session.connection.baseUrl,
                token = session.token,
                ns = ns,
                entryId = ENTRY_HOME,
                params = emptyMap(),
                deserializer = CollectionsHomeDto.serializer(),
            )
            _state.value = toCollectionsUiState(outcome)
        }
    }

    private fun loadCollection(
        id: Int,
        name: String,
        itemId: Int? = null,
        filters: CollectionFilters = CollectionFilters(),
    ) {
        collectionJob?.cancel()
        _open.value = OpenCollection(id, name, CollectionUiState.Loading, itemId, filters)
        collectionJob = viewModelScope.launch {
            val session = sessionRepository.currentSession()
            if (session == null) {
                _open.value = OpenCollection(id, name, CollectionUiState.Failed("You are not signed in."), itemId, filters)
                return@launch
            }
            val outcome = queryClient.get(
                baseUrl = session.connection.baseUrl,
                token = session.token,
                ns = ns,
                entryId = ENTRY_COLLECTION,
                params = mapOf(PARAM_COLLECTION_ID to id.toString()),
                deserializer = CollectionDetailDto.serializer(),
            )
            val next = toCollectionUiState(outcome)
            // A sheet is kept through a failure so a retry can reopen it, but an answer that no
            // longer has its item closes it: the sheet would otherwise be drawing stale data.
            val keep = if (next is CollectionUiState.Loaded && next.detail.items.none { it.itemId == itemId }) null else itemId
            _open.value = OpenCollection(id, name, next, keep, _open.value?.filters ?: filters)
            // The list on screen behind it is what sent us here and it is now known to be stale.
            if (next is CollectionUiState.Gone) refreshHome()
        }
    }

    /**
     * Re-reads home **without ever blanking it**: the loaded list stays on screen while the
     * answer is on the way, and a refresh that fails changes nothing. The list was true a
     * moment ago and a failed re-read does not make it false, so replacing it with an error
     * would be the screen reporting less than it knows.
     */
    private fun refreshHome() {
        if (_state.value !is CollectionsUiState.Loaded) return
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val session = sessionRepository.currentSession() ?: return@launch
            val outcome = queryClient.get(
                baseUrl = session.connection.baseUrl,
                token = session.token,
                ns = ns,
                entryId = ENTRY_HOME,
                params = emptyMap(),
                deserializer = CollectionsHomeDto.serializer(),
            )
            if (outcome is NetworkOutcome.Success) _state.value = toCollectionsUiState(outcome)
        }
    }

    companion object {
        const val ENTRY_HOME = "home"
        const val ENTRY_COLLECTION = "collection"
        const val PARAM_COLLECTION_ID = "collection_id"

        fun factory(
            sessionRepository: SessionRepository,
            queryClient: AppQueryClient,
            ns: String,
        ) = viewModelFactory {
            initializer { CollectionsViewModel(sessionRepository, queryClient, ns) }
        }
    }
}

private const val CODE_AGENT_TIMEOUT = "agent_timeout"
private const val CODE_NOT_FOUND = "not_found"

/** Maps one relayed `collection` answer onto what its screen shows. A pure function, like the home one. */
fun toCollectionUiState(outcome: NetworkOutcome<CollectionDetailDto>): CollectionUiState =
    when (outcome) {
        is NetworkOutcome.Success -> CollectionUiState.Loaded(outcome.body)
        NetworkOutcome.Timeout -> CollectionUiState.TimedOut
        is NetworkOutcome.HttpFailure -> when (outcome.error?.code) {
            CODE_AGENT_TIMEOUT -> CollectionUiState.TimedOut
            // Matched on the agent's code rather than the 404 status: the hub answers 404 for
            // its own unknown app and entry too, and those are not a deleted collection.
            CODE_NOT_FOUND -> CollectionUiState.Gone
            else -> CollectionUiState.Failed(
                outcome.error?.message ?: "Jarvis could not read this collection.",
            )
        }
        NetworkOutcome.Offline -> CollectionUiState.Failed("You are offline.")
        NetworkOutcome.Unreachable -> CollectionUiState.Failed("Jarvis is unreachable.")
        NetworkOutcome.UnexpectedBody ->
            CollectionUiState.Failed("Jarvis sent something this app could not read.")
    }

/**
 * Maps one relayed answer onto what the screen shows. A pure function, not a method, so it
 * is testable with no [CollectionsViewModel] and no session to fake.
 */
fun toCollectionsUiState(outcome: NetworkOutcome<CollectionsHomeDto>): CollectionsUiState =
    when (outcome) {
        is NetworkOutcome.Success -> CollectionsUiState.Loaded(groupHome(outcome.body.collections))
        // The hub's own timeout and the socket's are the same news to a reader: the agent did
        // not answer. They differ only in whose patience ran out first.
        NetworkOutcome.Timeout -> CollectionsUiState.TimedOut
        is NetworkOutcome.HttpFailure ->
            if (outcome.error?.code == CODE_AGENT_TIMEOUT) {
                CollectionsUiState.TimedOut
            } else {
                CollectionsUiState.Failed(outcome.error?.message ?: "Jarvis could not read your collections.")
            }
        NetworkOutcome.Offline -> CollectionsUiState.Failed("You are offline.")
        NetworkOutcome.Unreachable -> CollectionsUiState.Failed("Jarvis is unreachable.")
        NetworkOutcome.UnexpectedBody ->
            CollectionsUiState.Failed("Jarvis sent something this app could not read.")
    }
