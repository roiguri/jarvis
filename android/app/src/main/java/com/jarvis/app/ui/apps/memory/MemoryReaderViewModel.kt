package com.jarvis.app.ui.apps.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.MemoryFileDto
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant

sealed interface MemoryFileUiState {
    data object Loading : MemoryFileUiState

    data class Loaded(
        val content: String,
        val meta: String,
    ) : MemoryFileUiState

    data object TimedOut : MemoryFileUiState

    data class Failed(val message: String) : MemoryFileUiState
}

/**
 * One memory file, rendered or raw.
 *
 * `raw` is view state rather than a second fetch: the file's text is the same either way,
 * and re-asking the agent to see it unstyled would spend a relayed round trip on a
 * decision the client already has the bytes to make.
 */
class MemoryReaderViewModel(
    private val sessionRepository: SessionRepository,
    private val queryClient: AppQueryClient,
    private val ns: String,
    private val path: String,
    private val now: () -> Instant = Instant::now,
) : ViewModel() {

    private val _state = MutableStateFlow<MemoryFileUiState>(MemoryFileUiState.Loading)
    val state: StateFlow<MemoryFileUiState> = _state.asStateFlow()

    private val _raw = MutableStateFlow(false)
    val raw: StateFlow<Boolean> = _raw.asStateFlow()

    /** The file's own name, which the screen can title itself with before anything loads. */
    val fileName: String = path.substringAfterLast('/')

    init {
        load()
    }

    fun toggleRaw() {
        _raw.value = !_raw.value
    }

    fun retry() {
        if (_state.value is MemoryFileUiState.Loading) return
        load()
    }

    private fun load() {
        _state.value = MemoryFileUiState.Loading
        viewModelScope.launch {
            val session = sessionRepository.currentSession()
            if (session == null) {
                _state.value = MemoryFileUiState.Failed("You are not signed in.")
                return@launch
            }
            val outcome = queryClient.get(
                baseUrl = session.connection.baseUrl,
                token = session.token,
                ns = ns,
                entryId = ENTRY_READ,
                params = mapOf(MemoryViewModel.PARAM_PATH to path),
                deserializer = MemoryFileDto.serializer(),
            )
            _state.value = toState(outcome)
        }
    }

    private fun toState(outcome: NetworkOutcome<MemoryFileDto>): MemoryFileUiState = when (outcome) {
        is NetworkOutcome.Success -> MemoryFileUiState.Loaded(
            content = outcome.body.content,
            meta = fileMeta(size = null, modified = outcome.body.modified, now = now())
                .ifEmpty { "" },
        )
        NetworkOutcome.Timeout -> MemoryFileUiState.TimedOut
        is NetworkOutcome.HttpFailure -> when (outcome.error?.code) {
            CODE_AGENT_TIMEOUT -> MemoryFileUiState.TimedOut
            CODE_NOT_FOUND -> MemoryFileUiState.Failed("Jarvis no longer has this file.")
            else -> MemoryFileUiState.Failed(
                outcome.error?.message ?: "Jarvis could not read this file.",
            )
        }
        NetworkOutcome.Offline -> MemoryFileUiState.Failed("You are offline.")
        NetworkOutcome.Unreachable -> MemoryFileUiState.Failed("Jarvis is unreachable.")
        NetworkOutcome.UnexpectedBody ->
            MemoryFileUiState.Failed("Jarvis sent something this app could not read.")
    }

    companion object {
        const val ENTRY_READ = "read"
        private const val CODE_AGENT_TIMEOUT = "agent_timeout"
        private const val CODE_NOT_FOUND = "not_found"

        fun factory(
            sessionRepository: SessionRepository,
            queryClient: AppQueryClient,
            ns: String,
            path: String,
        ) = viewModelFactory {
            initializer { MemoryReaderViewModel(sessionRepository, queryClient, ns, path) }
        }
    }
}
