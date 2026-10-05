package com.jarvis.app.ui.apps.collections

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.apps.AppQueryClient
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

/**
 * The collections app's home read.
 *
 * Retry is reachable only from the two failure notices, which replace the whole screen, so
 * there is never a loaded list underneath a reload to keep drawing.
 */
class CollectionsViewModel(
    private val sessionRepository: SessionRepository,
    private val queryClient: AppQueryClient,
    private val ns: String,
) : ViewModel() {

    private val _state = MutableStateFlow<CollectionsUiState>(CollectionsUiState.Loading)
    val state: StateFlow<CollectionsUiState> = _state.asStateFlow()

    private var inFlight: Job? = null

    init {
        load()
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

    companion object {
        const val ENTRY_HOME = "home"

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
