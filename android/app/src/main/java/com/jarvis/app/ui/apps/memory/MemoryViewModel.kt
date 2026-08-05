package com.jarvis.app.ui.apps.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.MemoryListingDto
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    data class Loaded(
        val pinned: List<PinnedFile>,
        val rows: List<MemoryRow>,
    ) : MemoryUiState {
        val isEmpty: Boolean get() = pinned.isEmpty() && rows.isEmpty()
    }

    /** The agent never answered. Distinct from [Failed] so the screen can say which. */
    data object TimedOut : MemoryUiState

    data class Failed(val message: String) : MemoryUiState
}

/**
 * One directory of the agent's memory.
 *
 * The path is fixed for the lifetime of this ViewModel — descending into a folder is a
 * new destination with a new instance, so there is no "go up" here. Back is the platform's
 * job, and duplicating it in state is how the two get out of step.
 */
class MemoryViewModel(
    private val sessionRepository: SessionRepository,
    private val queryClient: AppQueryClient,
    private val ns: String,
    private val path: String,
    private val now: () -> Instant = Instant::now,
) : ViewModel() {

    private val _state = MutableStateFlow<MemoryUiState>(MemoryUiState.Loading)
    val state: StateFlow<MemoryUiState> = _state.asStateFlow()

    val atRoot: Boolean get() = path.isEmpty()

    init {
        load()
    }

    fun retry() {
        if (_state.value is MemoryUiState.Loading) return
        load()
    }

    private fun load() {
        _state.value = MemoryUiState.Loading
        viewModelScope.launch {
            val session = sessionRepository.currentSession()
            if (session == null) {
                _state.value = MemoryUiState.Failed("You are not signed in.")
                return@launch
            }
            val outcome = queryClient.get(
                baseUrl = session.connection.baseUrl,
                token = session.token,
                ns = ns,
                entryId = ENTRY_LIST,
                // The root is the absent parameter, not an empty one: the agent treats
                // absent and "" alike, and sending nothing says it more plainly.
                params = if (path.isEmpty()) emptyMap() else mapOf(PARAM_PATH to path),
                deserializer = MemoryListingDto.serializer(),
            )
            _state.value = toState(outcome)
        }
    }

    private fun toState(outcome: NetworkOutcome<MemoryListingDto>): MemoryUiState = when (outcome) {
        is NetworkOutcome.Success -> {
            val pinned = pinnedFrom(outcome.body.entries, atRoot)
            MemoryUiState.Loaded(
                pinned = pinned,
                rows = rowsFrom(outcome.body.entries, pinned) { fileMeta(it.size, it.modified, now()) },
            )
        }
        // The hub's own timeout and the socket's are the same news to a reader: the agent
        // did not answer. They are only different in whose patience ran out first.
        NetworkOutcome.Timeout -> MemoryUiState.TimedOut
        is NetworkOutcome.HttpFailure ->
            if (outcome.error?.code == CODE_AGENT_TIMEOUT) {
                MemoryUiState.TimedOut
            } else {
                MemoryUiState.Failed(outcome.error?.message ?: "Jarvis could not read its memory.")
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

        fun factory(
            sessionRepository: SessionRepository,
            queryClient: AppQueryClient,
            ns: String,
            path: String,
        ) = viewModelFactory {
            initializer { MemoryViewModel(sessionRepository, queryClient, ns, path) }
        }
    }
}
