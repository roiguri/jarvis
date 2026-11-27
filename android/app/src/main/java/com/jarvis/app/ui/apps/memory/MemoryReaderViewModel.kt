package com.jarvis.app.ui.apps.memory

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.MemoryFileDto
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

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _refreshErrors = Channel<String>(Channel.BUFFERED)
    val refreshErrors: Flow<String> = _refreshErrors.receiveAsFlow()

    /** The file's own name, which the screen can title itself with before anything loads. */
    val fileName: String = path.substringAfterLast('/')

    private var lastFetchedAtMs: Long? = null
    private var inFlight: Job? = null

    init {
        queryClient.peekMemory(
            ns = ns,
            entryId = ENTRY_READ,
            params = readParams(),
            deserializer = MemoryFileDto.serializer(),
        )?.let { cached ->
            _state.value = toLoadedState(cached.value)
            lastFetchedAtMs = cached.fetchedAtMs
            _refreshing.value = true
        }
        load()
    }

    fun toggleRaw() {
        _raw.value = !_raw.value
    }

    fun retry() {
        if (_refreshing.value || _state.value is MemoryFileUiState.Loading) return
        if (_state.value !is MemoryFileUiState.Loaded) {
            _state.value = MemoryFileUiState.Loading
        }
        load()
    }

    private fun readParams(): Map<String, String> = mapOf(MemoryViewModel.PARAM_PATH to path)

    private fun load() {
        inFlight?.cancel()
        if (_state.value is MemoryFileUiState.Loaded) {
            _refreshing.value = true
        }
        inFlight = viewModelScope.launch {
            if (_state.value !is MemoryFileUiState.Loaded) {
                queryClient.peek(
                    ns = ns,
                    entryId = ENTRY_READ,
                    params = readParams(),
                    deserializer = MemoryFileDto.serializer(),
                )?.let { cached ->
                    _state.value = toLoadedState(cached.value)
                    lastFetchedAtMs = cached.fetchedAtMs
                    _refreshing.value = true
                }
            } else {
                _refreshing.value = true
            }

            val session = sessionRepository.currentSession()
            if (session == null) {
                _refreshing.value = false
                if (_state.value !is MemoryFileUiState.Loaded) {
                    _state.value = MemoryFileUiState.Failed("You are not signed in.")
                }
                return@launch
            }
            val outcome = queryClient.get(
                baseUrl = session.connection.baseUrl,
                token = session.token,
                ns = ns,
                entryId = ENTRY_READ,
                params = readParams(),
                deserializer = MemoryFileDto.serializer(),
            )
            _refreshing.value = false

            when (outcome) {
                is NetworkOutcome.Success -> {
                    lastFetchedAtMs = now().toEpochMilli()
                    _state.value = toState(outcome)
                }
                else -> {
                    if (outcome is NetworkOutcome.HttpFailure && outcome.error?.code == CODE_NOT_FOUND) {
                        queryClient.evict(ns, ENTRY_READ, readParams())
                        lastFetchedAtMs = null
                        _state.value = toState(outcome)
                    } else if (_state.value is MemoryFileUiState.Loaded) {
                        _refreshErrors.trySend(appRefreshErrorMessage(outcome, lastFetchedAtMs, now()))
                    } else {
                        _state.value = toState(outcome)
                    }
                }
            }
        }
    }

    private fun toLoadedState(file: MemoryFileDto): MemoryFileUiState.Loaded =
        MemoryFileUiState.Loaded(
            content = file.content,
            meta = fileMeta(size = null, modified = file.modified, now = now()).ifEmpty { "" },
        )

    private fun toState(outcome: NetworkOutcome<MemoryFileDto>): MemoryFileUiState = when (outcome) {
        is NetworkOutcome.Success -> toLoadedState(outcome.body)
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
