package com.jarvis.app.ui.apps.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.MemoryEntryDto
import com.jarvis.app.data.apps.MemoryListingDto
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.ui.apps.appRefreshErrorMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * What the listing screen is showing, or why it is not.
 *
 * The failure cases are separate states rather than one error string because they are not
 * the same news: an empty folder is a fact about the memory store, and a silent agent is a
 * fact about the agent. Collapsing them would let "nothing here" stand in for "nobody
 * answered", which is the specific lie this screen must not tell.
 */
sealed interface MemoryUiState {
    data object Loading : MemoryUiState

    data class Loaded(val rows: List<MemoryRow>) : MemoryUiState {
        val isEmpty: Boolean get() = rows.isEmpty()
    }

    /** The agent never answered. Distinct from [Failed] so the screen can say which. */
    data object TimedOut : MemoryUiState

    data class Failed(val message: String) : MemoryUiState
}

/**
 * The memory app's file picker: where you are in the tree, and what is there.
 *
 * **One instance spans the whole tree**, rather than one per folder. The pinned row is
 * built from the *root* listing and stays on screen while you browse, so a folder that was
 * its own destination would need either its own copy of that listing or a second query to
 * rebuild it. Holding both here costs one object and removes the question.
 *
 * The price is that walking back out is this class's job rather than the platform's, and
 * [up] is the whole of it.
 */
class MemoryViewModel(
    private val sessionRepository: SessionRepository,
    private val queryClient: AppQueryClient,
    private val ns: String,
    private val now: () -> Instant = Instant::now,
) : ViewModel() {

    private val _state = MutableStateFlow<MemoryUiState>(MemoryUiState.Loading)
    val state: StateFlow<MemoryUiState> = _state.asStateFlow()

    /**
     * Whether a listing has ever arrived — which is what separates the two waits that look
     * alike and are not. Arriving at the app there is no listing and no pinned row behind
     * the wait, so the chrome of a listing would be furniture for one that has not come;
     * moving between folders that chrome is true and already on screen. It stays false
     * through a retry that has never succeeded, because what decides is whether anything
     * was ever shown, not how many requests preceded this one.
     */
    private val _everLoaded = MutableStateFlow(false)
    val everLoaded: StateFlow<Boolean> = _everLoaded.asStateFlow()

    /** `""` is the root. Segments are joined with `/`, as the agent addresses them. */
    private val _path = MutableStateFlow("")
    val path: StateFlow<String> = _path.asStateFlow()

    /**
     * The pinned row, from the root listing alone — which is why it survives descending
     * into a folder, and why this class owns the whole tree instead of one level of it.
     */
    private val _pinned = MutableStateFlow<List<PinnedFile>>(emptyList())
    val pinned: StateFlow<List<PinnedFile>> = _pinned.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _refreshErrors = Channel<String>(Channel.BUFFERED)
    val refreshErrors: Flow<String> = _refreshErrors.receiveAsFlow()

    private var inFlight: Job? = null
    private var loadedPath: String? = null
    private var lastFetchedAtMs: Long? = null

    init {
        load("")
    }

    /** Descends into [name], relative to wherever we are now. */
    fun open(name: String) {
        load(if (_path.value.isEmpty()) name else "${_path.value}/$name")
    }

    /**
     * Walks out one level. Returns false at the root, where there is nothing to pop and
     * the caller should let the gesture do whatever it would have done anyway.
     */
    fun up(): Boolean {
        val current = _path.value
        if (current.isEmpty()) return false
        load(current.substringBeforeLast('/', missingDelimiterValue = ""))
        return true
    }

    /** Straight back to the top, which is the one jump the back-pill offers. */
    fun goToRoot() {
        if (_path.value.isNotEmpty()) load("")
    }

    fun retry() {
        if (_refreshing.value || _state.value is MemoryUiState.Loading) return
        if (_state.value is MemoryUiState.Loaded && loadedPath == _path.value) {
            fetch(path = _path.value, preserveLoaded = true)
        } else {
            load(_path.value)
        }
    }

    /**
     * Re-enters a folder the screen remembered across process death. A no-op when it names
     * where we already are, so a rotation does not cost a second query.
     */
    fun restore(path: String) {
        if (path != _path.value) load(path)
    }

    // The root is the absent parameter, not an empty one: the agent treats
    // absent and "" alike, and sending nothing says it more plainly.
    private fun paramsFor(path: String): Map<String, String> =
        if (path.isEmpty()) emptyMap() else mapOf(PARAM_PATH to path)

    private fun load(path: String) {
        // Cancel any previous folder load synchronously before seeding the next path so
        // an earlier query cannot overwrite the next folder's cached or loading state.
        inFlight?.cancel()
        _path.value = path
        val cached = queryClient.peekMemory(
            ns = ns,
            entryId = ENTRY_LIST,
            params = paramsFor(path),
            deserializer = MemoryListingDto.serializer(),
        )
        if (cached != null) {
            applyLoaded(cached.value.entries, path, cached.fetchedAtMs)
            _refreshing.value = true
        } else {
            // Never leave rows from a different folder on screen while an uncached folder loads.
            _state.value = MemoryUiState.Loading
            loadedPath = null
            lastFetchedAtMs = null
            _refreshing.value = false
        }
        fetch(path = path, preserveLoaded = false)
    }

    private fun fetch(path: String, preserveLoaded: Boolean) {
        inFlight?.cancel()
        if (preserveLoaded) {
            _refreshing.value = true
        }
        inFlight = viewModelScope.launch {
            if (loadedPath != path || _state.value !is MemoryUiState.Loaded) {
                queryClient.peek(
                    ns = ns,
                    entryId = ENTRY_LIST,
                    params = paramsFor(path),
                    deserializer = MemoryListingDto.serializer(),
                )?.let { cached ->
                    applyLoaded(cached.value.entries, path, cached.fetchedAtMs)
                    _refreshing.value = true
                }
            } else {
                _refreshing.value = true
            }

            val session = sessionRepository.currentSession()
            if (session == null) {
                _refreshing.value = false
                if (_state.value !is MemoryUiState.Loaded || loadedPath != path) {
                    _state.value = MemoryUiState.Failed("You are not signed in.")
                }
                return@launch
            }
            val outcome = queryClient.get(
                baseUrl = session.connection.baseUrl,
                token = session.token,
                ns = ns,
                entryId = ENTRY_LIST,
                params = paramsFor(path),
                deserializer = MemoryListingDto.serializer(),
            )
            _refreshing.value = false

            when (outcome) {
                is NetworkOutcome.Success -> {
                    applyLoaded(outcome.body.entries, path, now().toEpochMilli())
                }
                else -> {
                    if (outcome is NetworkOutcome.HttpFailure && outcome.error?.code == CODE_NOT_FOUND) {
                        queryClient.evict(ns, ENTRY_LIST, paramsFor(path))
                        loadedPath = null
                        lastFetchedAtMs = null
                        _state.value = toState(outcome, path)
                    } else if (_state.value is MemoryUiState.Loaded && loadedPath == path) {
                        _refreshErrors.trySend(appRefreshErrorMessage(outcome, lastFetchedAtMs, now()))
                    } else {
                        _state.value = toState(outcome, path)
                    }
                }
            }
        }
    }

    private fun applyLoaded(
        entries: List<MemoryEntryDto>,
        path: String,
        fetchedAtMs: Long,
    ) {
        if (path.isEmpty()) {
            _pinned.value = pinnedFrom(entries, atRoot = true)
        }
        val loaded = toLoadedState(entries, path)
        // Latched before the state it describes, and with no suspension between them, so
        // the screen never observes a listing without the flag that admits it exists.
        _everLoaded.value = true
        loadedPath = path
        lastFetchedAtMs = fetchedAtMs
        _state.value = loaded
    }

    private fun toLoadedState(
        entries: List<MemoryEntryDto>,
        path: String,
    ): MemoryUiState.Loaded = MemoryUiState.Loaded(
        rows = rowsFrom(
            entries = entries,
            // Only the root hides its pinned files: the same filename deeper in the
            // tree is a different file, and hiding it from its own folder is a lie.
            pinned = if (path.isEmpty()) _pinned.value else emptyList(),
            formatMeta = { fileMeta(it.size, it.modified, now()) },
        ),
    )

    private fun toState(outcome: NetworkOutcome<MemoryListingDto>, path: String): MemoryUiState =
        when (outcome) {
            is NetworkOutcome.Success -> toLoadedState(outcome.body.entries, path)
            // The hub's own timeout and the socket's are the same news to a reader: the
            // agent did not answer. They differ only in whose patience ran out first.
            NetworkOutcome.Timeout -> MemoryUiState.TimedOut
            is NetworkOutcome.HttpFailure ->
                if (outcome.error?.code == CODE_AGENT_TIMEOUT) {
                    MemoryUiState.TimedOut
                } else {
                    MemoryUiState.Failed(
                        outcome.error?.message ?: "Jarvis could not read its memory.",
                    )
                }
            NetworkOutcome.Offline -> MemoryUiState.Failed("You are offline.")
            NetworkOutcome.Unreachable -> MemoryUiState.Failed("Jarvis is unreachable.")
            NetworkOutcome.UnexpectedBody ->
                MemoryUiState.Failed("Jarvis sent something this app could not read.")
        }

    companion object {
        const val ENTRY_LIST = "list"
        const val PARAM_PATH = "path"
        private const val CODE_AGENT_TIMEOUT = "agent_timeout"
        private const val CODE_NOT_FOUND = "not_found"

        fun factory(
            sessionRepository: SessionRepository,
            queryClient: AppQueryClient,
            ns: String,
        ) = viewModelFactory {
            initializer { MemoryViewModel(sessionRepository, queryClient, ns) }
        }
    }
}
