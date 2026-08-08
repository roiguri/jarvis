package com.jarvis.app.ui.apps.fitness

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.FitnessDashboardDto
import com.jarvis.app.data.apps.FitnessExerciseDto
import com.jarvis.app.data.apps.FitnessExerciseLogDto
import com.jarvis.app.data.apps.FitnessExercisesDto
import com.jarvis.app.data.apps.FitnessHistoryDto
import com.jarvis.app.data.apps.FitnessLogEntryDto
import com.jarvis.app.data.apps.FitnessSessionDetailDto
import com.jarvis.app.data.apps.FitnessSessionDto
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.DeserializationStrategy

/** What the Progress screen is showing, or why it is not. */
sealed interface FitnessUiState {
    data object Loading : FitnessUiState

    data class Loaded(val dashboard: FitnessDashboardDto) : FitnessUiState

    /** The agent never answered. Distinct from [Failed] so the screen can say which. */
    data object TimedOut : FitnessUiState

    data class Failed(val message: String) : FitnessUiState
}

/**
 * History accumulates across pages rather than replacing, because the cursor only moves forward.
 * [nextBefore] null with [loaded] true is the last page; null with [loaded] false is "not asked
 * yet", which is why the flag exists rather than being inferred from an empty list.
 */
data class FitnessHistoryState(
    val sessions: List<FitnessSessionDto> = emptyList(),
    val nextBefore: String? = null,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
)

data class FitnessExercisesState(
    val exercises: List<FitnessExerciseDto> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
)

data class FitnessLogState(
    val entries: List<FitnessLogEntryDto> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

/**
 * The fitness app's three reads, and one more per exercise opened.
 *
 * **Each tab loads on first sight rather than all three at open.** Every entry is a relay hop —
 * the hub parks the request and waits on the agent's own round trip — so opening the screen
 * would otherwise cost three of them to draw one. It also matches why the agent split the
 * entries at all: paging history should not re-fetch the header.
 *
 * **History pages on the agent's cursor, never an offset.** A session logged between two page
 * loads cannot shift the second page, which an offset would allow.
 */
class FitnessViewModel(
    private val sessionRepository: SessionRepository,
    private val queryClient: AppQueryClient,
    private val ns: String,
) : ViewModel() {

    private val _state = MutableStateFlow<FitnessUiState>(FitnessUiState.Loading)
    val state: StateFlow<FitnessUiState> = _state.asStateFlow()

    private val _everLoaded = MutableStateFlow(false)
    val everLoaded: StateFlow<Boolean> = _everLoaded.asStateFlow()

    private val _history = MutableStateFlow(FitnessHistoryState())
    val history: StateFlow<FitnessHistoryState> = _history.asStateFlow()

    private val _exercises = MutableStateFlow(FitnessExercisesState())
    val exercises: StateFlow<FitnessExercisesState> = _exercises.asStateFlow()

    /** The exercise whose log is open, and that log. One at a time — this is disclosure in
     * place, not navigation, so a second open closes the first. */
    private val _openExercise = MutableStateFlow<String?>(null)
    val openExercise: StateFlow<String?> = _openExercise.asStateFlow()

    private val _log = MutableStateFlow(FitnessLogState())
    val log: StateFlow<FitnessLogState> = _log.asStateFlow()

    /** The open session sheet, or null. Its heading is carried from the row that opened it, so
     * the drawer can name the session before the answer arrives. */
    private val _detail = MutableStateFlow<FitnessDetailState?>(null)
    val detail: StateFlow<FitnessDetailState?> = _detail.asStateFlow()

    private var dashboardJob: Job? = null
    private var historyJob: Job? = null
    private var exercisesJob: Job? = null
    private var logJob: Job? = null
    private var detailJob: Job? = null

    init {
        loadDashboard()
    }

    fun retry() {
        if (_state.value is FitnessUiState.Loading) return
        loadDashboard()
    }

    private fun loadDashboard() {
        dashboardJob?.cancel()
        _state.value = FitnessUiState.Loading
        dashboardJob = viewModelScope.launch {
            val outcome = query(ENTRY_DASHBOARD, emptyMap(), FitnessDashboardDto.serializer())
            val next = toDashboardState(outcome)
            // Latched before the state it describes, with no suspension between them, so the
            // screen never observes a dashboard without the flag that admits it exists.
            if (next is FitnessUiState.Loaded) _everLoaded.value = true
            _state.value = next
        }
    }

    /** Called when the history tab is first shown, and by its retry. */
    fun ensureHistory() {
        if (_history.value.loaded || _history.value.loading) return
        loadHistoryPage(before = null)
    }

    fun retryHistory() {
        if (_history.value.loading) return
        loadHistoryPage(before = _history.value.nextBefore.takeIf { _history.value.loaded })
    }

    fun loadMoreHistory() {
        val cursor = _history.value.nextBefore ?: return
        if (_history.value.loading) return
        loadHistoryPage(before = cursor)
    }

    private fun loadHistoryPage(before: String?) {
        historyJob?.cancel()
        _history.value = _history.value.copy(loading = true, error = null)
        historyJob = viewModelScope.launch {
            val params = if (before != null) mapOf("before" to before) else emptyMap()
            val outcome = query(ENTRY_HISTORY, params, FitnessHistoryDto.serializer())
            _history.value = when (outcome) {
                is NetworkOutcome.Success -> _history.value.copy(
                    // Appended, because a page is the continuation of the cursor rather than a
                    // fresh answer; a first page arrives with the list already empty.
                    sessions = _history.value.sessions + outcome.body.sessions,
                    nextBefore = outcome.body.nextBefore,
                    loading = false,
                    loaded = true,
                    error = null,
                )
                else -> _history.value.copy(loading = false, error = messageFor(outcome))
            }
        }
    }

    fun ensureExercises() {
        if (_exercises.value.loaded || _exercises.value.loading) return
        loadExercises()
    }

    fun retryExercises() {
        if (_exercises.value.loading) return
        loadExercises()
    }

    private fun loadExercises() {
        exercisesJob?.cancel()
        _exercises.value = _exercises.value.copy(loading = true, error = null)
        exercisesJob = viewModelScope.launch {
            val outcome = query(ENTRY_EXERCISES, emptyMap(), FitnessExercisesDto.serializer())
            _exercises.value = when (outcome) {
                is NetworkOutcome.Success -> FitnessExercisesState(
                    exercises = outcome.body.exercises,
                    loaded = true,
                )
                else -> _exercises.value.copy(loading = false, error = messageFor(outcome))
            }
        }
    }

    /** Opens one exercise's log, or closes it if it is the one already open. */
    fun toggleExercise(name: String) {
        if (_openExercise.value == name) {
            _openExercise.value = null
            logJob?.cancel()
            _log.value = FitnessLogState()
            return
        }
        _openExercise.value = name
        loadLog(name)
    }

    fun retryLog() {
        _openExercise.value?.let(::loadLog)
    }

    private fun loadLog(name: String) {
        logJob?.cancel()
        _log.value = FitnessLogState(loading = true)
        logJob = viewModelScope.launch {
            // The name came from an `exercises` row, so it is already the canonical spelling the
            // agent matches on exactly — nothing here re-types or normalises it.
            val outcome = query(
                ENTRY_EXERCISE_LOG,
                mapOf("exercise_name" to name),
                FitnessExerciseLogDto.serializer(),
            )
            _log.value = when (outcome) {
                is NetworkOutcome.Success -> FitnessLogState(entries = outcome.body.entries)
                else -> FitnessLogState(error = messageFor(outcome))
            }
        }
    }

    /**
     * Opens one session's sheet. [heading] and [subheading] come from the tapped row rather than
     * the answer — they are already known, and waiting for the payload to name the sheet would
     * leave it blank and then make it jump.
     */
    fun openSession(workoutId: Int, heading: String, subheading: String) {
        _detail.value = FitnessDetailState(
            workoutId = workoutId,
            heading = heading,
            subheading = subheading,
            loading = true,
        )
        loadDetail(workoutId)
    }

    fun closeSession() {
        detailJob?.cancel()
        _detail.value = null
    }

    fun retryDetail() {
        val current = _detail.value ?: return
        _detail.value = current.copy(loading = true, error = null)
        loadDetail(current.workoutId)
    }

    private fun loadDetail(workoutId: Int) {
        detailJob?.cancel()
        detailJob = viewModelScope.launch {
            val outcome = query(
                ENTRY_SESSION,
                mapOf("workout_id" to workoutId.toString()),
                FitnessSessionDetailDto.serializer(),
            )
            // Dropped if the sheet was dismissed while the answer was in flight — reopening it
            // behind the user's back would be the app deciding it knew better.
            val open = _detail.value ?: return@launch
            _detail.value = when (outcome) {
                is NetworkOutcome.Success ->
                    open.copy(detail = outcome.body, loading = false, error = null)
                else -> open.copy(loading = false, error = messageFor(outcome))
            }
        }
    }

    private suspend fun <T> query(
        entryId: String,
        params: Map<String, String>,
        deserializer: DeserializationStrategy<T>,
    ): NetworkOutcome<T> {
        val session = sessionRepository.currentSession()
            ?: return NetworkOutcome.Unreachable
        return queryClient.get(
            baseUrl = session.connection.baseUrl,
            token = session.token,
            ns = ns,
            entryId = entryId,
            params = params,
            deserializer = deserializer,
        )
    }

    companion object {
        const val ENTRY_DASHBOARD = "dashboard"
        const val ENTRY_HISTORY = "history"
        const val ENTRY_EXERCISES = "exercises"
        const val ENTRY_EXERCISE_LOG = "exercise_log"
        const val ENTRY_SESSION = "session"

        fun factory(
            sessionRepository: SessionRepository,
            queryClient: AppQueryClient,
            ns: String,
        ) = viewModelFactory {
            initializer { FitnessViewModel(sessionRepository, queryClient, ns) }
        }
    }
}

private const val CODE_AGENT_TIMEOUT = "agent_timeout"

/**
 * Maps one relayed answer onto what the Progress screen shows. A pure function, not a method, so
 * it is testable with no [FitnessViewModel] and no session to fake.
 */
fun toDashboardState(outcome: NetworkOutcome<FitnessDashboardDto>): FitnessUiState =
    when (outcome) {
        is NetworkOutcome.Success -> FitnessUiState.Loaded(outcome.body)
        // The hub's own timeout and the socket's are the same news to a reader: the agent did
        // not answer. They differ only in whose patience ran out first.
        NetworkOutcome.Timeout -> FitnessUiState.TimedOut
        is NetworkOutcome.HttpFailure ->
            if (outcome.error?.code == CODE_AGENT_TIMEOUT) {
                FitnessUiState.TimedOut
            } else {
                FitnessUiState.Failed(messageFor(outcome))
            }
        else -> FitnessUiState.Failed(messageFor(outcome))
    }

/**
 * The one sentence a failed read gets. Shared by all four entries because the failure is the
 * relay's rather than any one entry's — what differs is which part of the screen shows it.
 */
fun messageFor(outcome: NetworkOutcome<*>): String = when (outcome) {
    is NetworkOutcome.Success -> ""
    NetworkOutcome.Timeout -> "Jarvis didn't answer in time."
    is NetworkOutcome.HttpFailure ->
        outcome.error?.message ?: "Jarvis could not read your training."
    NetworkOutcome.Offline -> "You are offline."
    NetworkOutcome.Unreachable -> "Jarvis is unreachable."
    NetworkOutcome.UnexpectedBody -> "Jarvis sent something this app could not read."
}
