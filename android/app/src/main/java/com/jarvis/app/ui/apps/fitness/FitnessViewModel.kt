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
import com.jarvis.app.ui.apps.appRefreshErrorMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.DeserializationStrategy
import java.time.Instant

/** Which cached fitness view failed background revalidation, so retry refreshes that source. */
enum class FitnessRefreshTarget { DASHBOARD, HISTORY, EXERCISES, EXERCISE_LOG, SESSION_DETAIL }

/** A background refresh failure message paired with the fitness read path that emitted it. */
data class FitnessRefreshError(val message: String, val target: FitnessRefreshTarget)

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
    private val now: () -> Instant = Instant::now,
) : ViewModel() {

    private val _state = MutableStateFlow<FitnessUiState>(FitnessUiState.Loading)
    val state: StateFlow<FitnessUiState> = _state.asStateFlow()

    private val _everLoaded = MutableStateFlow(false)
    val everLoaded: StateFlow<Boolean> = _everLoaded.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _refreshErrors = Channel<FitnessRefreshError>(Channel.BUFFERED)
    val refreshErrors: Flow<FitnessRefreshError> = _refreshErrors.receiveAsFlow()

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

    private var dashboardRefreshing = false
    private var historyRefreshing = false
    private var exercisesRefreshing = false
    private var logRefreshing = false
    private var detailRefreshing = false

    private var dashboardFetchedAtMs: Long? = null
    private var historyFetchedAtMs: Long? = null
    private var exercisesFetchedAtMs: Long? = null
    private var logFetchedAtMs: Long? = null
    private var detailFetchedAtMs: Long? = null

    // Tracks which exercise currently owns `_log` so an empty cached log stays distinct from uncached.
    private var logLoadedForExercise: String? = null

    init {
        queryClient.peekMemory(
            ns = ns,
            entryId = ENTRY_DASHBOARD,
            params = emptyMap(),
            deserializer = FitnessDashboardDto.serializer(),
        )?.let { cached ->
            // Latched before the state it describes so observers never see Loaded with everLoaded false.
            _everLoaded.value = true
            dashboardFetchedAtMs = cached.fetchedAtMs
            _state.value = FitnessUiState.Loaded(cached.value)
            dashboardRefreshing = true
            updateRefreshing()
        }
        loadDashboard()
    }

    fun retry() {
        if (dashboardRefreshing || _state.value is FitnessUiState.Loading) return
        if (_state.value !is FitnessUiState.Loaded) {
            _state.value = FitnessUiState.Loading
        }
        loadDashboard()
    }

    private fun loadDashboard() {
        dashboardJob?.cancel()
        dashboardJob = viewModelScope.launch {
            if (_state.value !is FitnessUiState.Loaded) {
                queryClient.peek(
                    ns = ns,
                    entryId = ENTRY_DASHBOARD,
                    params = emptyMap(),
                    deserializer = FitnessDashboardDto.serializer(),
                )?.let { cached ->
                    _everLoaded.value = true
                    dashboardFetchedAtMs = cached.fetchedAtMs
                    _state.value = FitnessUiState.Loaded(cached.value)
                    dashboardRefreshing = true
                    updateRefreshing()
                }
            } else {
                dashboardRefreshing = true
                updateRefreshing()
            }

            val outcome = query(ENTRY_DASHBOARD, emptyMap(), FitnessDashboardDto.serializer())
            if (!isActive) return@launch
            dashboardRefreshing = false
            updateRefreshing()

            when (outcome) {
                is NetworkOutcome.Success -> {
                    // Latched before the state it describes, with no suspension between them, so the
                    // screen never observes a dashboard without the flag that admits it exists.
                    _everLoaded.value = true
                    dashboardFetchedAtMs = now().toEpochMilli()
                    _state.value = FitnessUiState.Loaded(outcome.body)
                }
                else -> {
                    if (_state.value is FitnessUiState.Loaded) {
                        emitRefreshError(outcome, dashboardFetchedAtMs, FitnessRefreshTarget.DASHBOARD)
                    } else {
                        _state.value = toDashboardState(outcome)
                    }
                }
            }
        }
    }

    /** Called when the history tab is first shown, and by its retry. */
    fun ensureHistory() {
        if (_history.value.loaded || _history.value.loading) return
        loadHistoryPage(before = null)
    }

    fun retryHistory() {
        if (historyRefreshing || _history.value.loading) return
        if (_history.value.loaded && _history.value.error == null) {
            loadHistoryPage(before = null)
        } else {
            loadHistoryPage(before = _history.value.nextBefore.takeIf { _history.value.loaded })
        }
    }

    fun loadMoreHistory() {
        val cursor = _history.value.nextBefore ?: return
        if (_history.value.loading) return
        loadHistoryPage(before = cursor)
    }

    private fun loadHistoryPage(before: String?) {
        historyJob?.cancel()
        if (before == null) {
            if (!_history.value.loaded) {
                queryClient.peekMemory(
                    ns = ns,
                    entryId = ENTRY_HISTORY,
                    params = emptyMap(),
                    deserializer = FitnessHistoryDto.serializer(),
                )?.let { cached ->
                    historyFetchedAtMs = cached.fetchedAtMs
                    _history.value = FitnessHistoryState(
                        sessions = cached.value.sessions,
                        nextBefore = cached.value.nextBefore,
                        loading = false,
                        loaded = true,
                        error = null,
                    )
                    historyRefreshing = true
                    updateRefreshing()
                } ?: run {
                    _history.value = _history.value.copy(loading = true, error = null)
                    historyRefreshing = false
                    updateRefreshing()
                }
            } else {
                _history.value = _history.value.copy(loading = false, error = null)
                historyRefreshing = true
                updateRefreshing()
            }
        } else {
            historyRefreshing = false
            updateRefreshing()
            _history.value = _history.value.copy(loading = true, error = null)
        }

        historyJob = viewModelScope.launch {
            if (before == null && !_history.value.loaded) {
                queryClient.peek(
                    ns = ns,
                    entryId = ENTRY_HISTORY,
                    params = emptyMap(),
                    deserializer = FitnessHistoryDto.serializer(),
                )?.let { cached ->
                    historyFetchedAtMs = cached.fetchedAtMs
                    _history.value = FitnessHistoryState(
                        sessions = cached.value.sessions,
                        nextBefore = cached.value.nextBefore,
                        loading = false,
                        loaded = true,
                        error = null,
                    )
                    historyRefreshing = true
                    updateRefreshing()
                }
            }

            val params = if (before != null) mapOf("before" to before) else emptyMap()
            val outcome = query(ENTRY_HISTORY, params, FitnessHistoryDto.serializer())
            if (!isActive) return@launch
            if (before == null) {
                historyRefreshing = false
                updateRefreshing()
            }

            when (outcome) {
                is NetworkOutcome.Success -> {
                    if (before == null) {
                        historyFetchedAtMs = now().toEpochMilli()
                        // Page 1 replaces any cached page 1 rather than appending onto it.
                        _history.value = FitnessHistoryState(
                            sessions = outcome.body.sessions,
                            nextBefore = outcome.body.nextBefore,
                            loading = false,
                            loaded = true,
                            error = null,
                        )
                    } else {
                        _history.value = _history.value.copy(
                            // Appended, because a later page continues the cursor rather than replacing page 1.
                            sessions = _history.value.sessions + outcome.body.sessions,
                            nextBefore = outcome.body.nextBefore,
                            loading = false,
                            loaded = true,
                            error = null,
                        )
                    }
                }
                else -> {
                    if (before == null && _history.value.loaded) {
                        _history.value = _history.value.copy(loading = false, error = null)
                        emitRefreshError(outcome, historyFetchedAtMs, FitnessRefreshTarget.HISTORY)
                    } else {
                        _history.value = _history.value.copy(loading = false, error = messageFor(outcome))
                    }
                }
            }
        }
    }

    fun ensureExercises() {
        if (_exercises.value.loaded || _exercises.value.loading) return
        loadExercises()
    }

    fun retryExercises() {
        if (exercisesRefreshing || _exercises.value.loading) return
        loadExercises()
    }

    private fun loadExercises() {
        exercisesJob?.cancel()
        if (!_exercises.value.loaded) {
            queryClient.peekMemory(
                ns = ns,
                entryId = ENTRY_EXERCISES,
                params = emptyMap(),
                deserializer = FitnessExercisesDto.serializer(),
            )?.let { cached ->
                exercisesFetchedAtMs = cached.fetchedAtMs
                _exercises.value = FitnessExercisesState(
                    exercises = cached.value.exercises,
                    loading = false,
                    loaded = true,
                    error = null,
                )
                exercisesRefreshing = true
                updateRefreshing()
            } ?: run {
                _exercises.value = _exercises.value.copy(loading = true, error = null)
                exercisesRefreshing = false
                updateRefreshing()
            }
        } else {
            _exercises.value = _exercises.value.copy(loading = false, error = null)
            exercisesRefreshing = true
            updateRefreshing()
        }

        exercisesJob = viewModelScope.launch {
            if (!_exercises.value.loaded) {
                queryClient.peek(
                    ns = ns,
                    entryId = ENTRY_EXERCISES,
                    params = emptyMap(),
                    deserializer = FitnessExercisesDto.serializer(),
                )?.let { cached ->
                    exercisesFetchedAtMs = cached.fetchedAtMs
                    _exercises.value = FitnessExercisesState(
                        exercises = cached.value.exercises,
                        loading = false,
                        loaded = true,
                        error = null,
                    )
                    exercisesRefreshing = true
                    updateRefreshing()
                }
            }

            val outcome = query(ENTRY_EXERCISES, emptyMap(), FitnessExercisesDto.serializer())
            if (!isActive) return@launch
            exercisesRefreshing = false
            updateRefreshing()

            when (outcome) {
                is NetworkOutcome.Success -> {
                    exercisesFetchedAtMs = now().toEpochMilli()
                    _exercises.value = FitnessExercisesState(
                        exercises = outcome.body.exercises,
                        loaded = true,
                    )
                }
                else -> {
                    if (_exercises.value.loaded) {
                        _exercises.value = _exercises.value.copy(loading = false, error = null)
                        emitRefreshError(outcome, exercisesFetchedAtMs, FitnessRefreshTarget.EXERCISES)
                    } else {
                        _exercises.value = _exercises.value.copy(loading = false, error = messageFor(outcome))
                    }
                }
            }
        }
    }

    /** Opens one exercise's log, or closes it if it is the one already open. */
    fun toggleExercise(name: String) {
        if (_openExercise.value == name) {
            _openExercise.value = null
            logJob?.cancel()
            logLoadedForExercise = null
            logFetchedAtMs = null
            logRefreshing = false
            updateRefreshing()
            _log.value = FitnessLogState()
            return
        }
        _openExercise.value = name
        loadLog(name)
    }

    fun retryLog() {
        val name = _openExercise.value ?: return
        if (logRefreshing || _log.value.loading) return
        loadLog(name)
    }

    private fun loadLog(name: String) {
        logJob?.cancel()
        val params = mapOf("exercise_name" to name)
        if (logLoadedForExercise != name) {
            logLoadedForExercise = null
            logFetchedAtMs = null
            queryClient.peekMemory(
                ns = ns,
                entryId = ENTRY_EXERCISE_LOG,
                params = params,
                deserializer = FitnessExerciseLogDto.serializer(),
            )?.let { cached ->
                if (_openExercise.value == name) {
                    logLoadedForExercise = name
                    logFetchedAtMs = cached.fetchedAtMs
                    _log.value = FitnessLogState(entries = cached.value.entries)
                    logRefreshing = true
                    updateRefreshing()
                }
            } ?: run {
                _log.value = FitnessLogState(loading = true)
                logRefreshing = false
                updateRefreshing()
            }
        } else {
            _log.value = _log.value.copy(loading = false, error = null)
            logRefreshing = true
            updateRefreshing()
        }

        logJob = viewModelScope.launch {
            if (logLoadedForExercise != name) {
                queryClient.peek(
                    ns = ns,
                    entryId = ENTRY_EXERCISE_LOG,
                    params = params,
                    deserializer = FitnessExerciseLogDto.serializer(),
                )?.let { cached ->
                    if (!isActive || _openExercise.value != name) return@launch
                    logLoadedForExercise = name
                    logFetchedAtMs = cached.fetchedAtMs
                    _log.value = FitnessLogState(entries = cached.value.entries)
                    logRefreshing = true
                    updateRefreshing()
                }
            }

            // The name came from an `exercises` row, so it is already the canonical spelling the
            // agent matches on exactly — nothing here re-types or normalises it.
            val outcome = query(
                ENTRY_EXERCISE_LOG,
                params,
                FitnessExerciseLogDto.serializer(),
            )
            if (!isActive || _openExercise.value != name) return@launch
            logRefreshing = false
            updateRefreshing()

            when (outcome) {
                is NetworkOutcome.Success -> {
                    logLoadedForExercise = name
                    logFetchedAtMs = now().toEpochMilli()
                    _log.value = FitnessLogState(entries = outcome.body.entries)
                }
                else -> {
                    if (logLoadedForExercise == name) {
                        _log.value = _log.value.copy(loading = false, error = null)
                        emitRefreshError(outcome, logFetchedAtMs, FitnessRefreshTarget.EXERCISE_LOG)
                    } else {
                        _log.value = FitnessLogState(error = messageFor(outcome))
                    }
                }
            }
        }
    }

    /**
     * Opens one session's sheet. [heading] and [subheading] come from the tapped row rather than
     * the answer — they are already known, and waiting for the payload to name the sheet would
     * leave it blank and then make it jump.
     */
    fun openSession(workoutId: Int, heading: String, subheading: String) {
        detailJob?.cancel()
        detailFetchedAtMs = null
        detailRefreshing = false
        updateRefreshing()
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
        detailFetchedAtMs = null
        detailRefreshing = false
        updateRefreshing()
        _detail.value = null
    }

    fun retryDetail() {
        val current = _detail.value ?: return
        if (detailRefreshing || current.loading) return
        if (current.detail == null) {
            _detail.value = current.copy(loading = true, error = null)
        }
        loadDetail(current.workoutId)
    }

    /** Revalidates the fitness view identified by [target] without blanking cached content. */
    fun retryRefresh(target: FitnessRefreshTarget) {
        when (target) {
            FitnessRefreshTarget.DASHBOARD -> retry()
            FitnessRefreshTarget.HISTORY -> retryHistory()
            FitnessRefreshTarget.EXERCISES -> retryExercises()
            FitnessRefreshTarget.EXERCISE_LOG -> retryLog()
            FitnessRefreshTarget.SESSION_DETAIL -> retryDetail()
        }
    }

    private fun loadDetail(workoutId: Int) {
        detailJob?.cancel()
        val params = mapOf("workout_id" to workoutId.toString())
        val initialOpen = _detail.value
        if (initialOpen == null || initialOpen.workoutId != workoutId) {
            detailRefreshing = false
            updateRefreshing()
            return
        }
        if (initialOpen.detail == null) {
            queryClient.peekMemory(
                ns = ns,
                entryId = ENTRY_SESSION,
                params = params,
                deserializer = FitnessSessionDetailDto.serializer(),
            )?.let { cached ->
                detailFetchedAtMs = cached.fetchedAtMs
                _detail.value = initialOpen.copy(detail = cached.value, loading = false, error = null)
                detailRefreshing = true
                updateRefreshing()
            } ?: run {
                _detail.value = initialOpen.copy(loading = true, error = null)
                detailRefreshing = false
                updateRefreshing()
            }
        } else {
            _detail.value = initialOpen.copy(loading = false, error = null)
            detailRefreshing = true
            updateRefreshing()
        }

        detailJob = viewModelScope.launch {
            val openBeforePeek = _detail.value
            if (openBeforePeek == null || openBeforePeek.workoutId != workoutId) return@launch
            if (openBeforePeek.detail == null) {
                queryClient.peek(
                    ns = ns,
                    entryId = ENTRY_SESSION,
                    params = params,
                    deserializer = FitnessSessionDetailDto.serializer(),
                )?.let { cached ->
                    val openAfterPeek = _detail.value
                    if (!isActive || openAfterPeek == null || openAfterPeek.workoutId != workoutId) {
                        return@launch
                    }
                    detailFetchedAtMs = cached.fetchedAtMs
                    _detail.value = openAfterPeek.copy(
                        detail = cached.value,
                        loading = false,
                        error = null,
                    )
                    detailRefreshing = true
                    updateRefreshing()
                }
            }

            val outcome = query(
                ENTRY_SESSION,
                params,
                FitnessSessionDetailDto.serializer(),
            )
            // Dropped if the sheet was dismissed while the answer was in flight — reopening it
            // behind the user's back would be the app deciding it knew better.
            val open = _detail.value
            if (!isActive || open == null || open.workoutId != workoutId) return@launch
            detailRefreshing = false
            updateRefreshing()

            when (outcome) {
                is NetworkOutcome.Success -> {
                    detailFetchedAtMs = now().toEpochMilli()
                    _detail.value = open.copy(detail = outcome.body, loading = false, error = null)
                }
                else -> {
                    if (open.detail != null) {
                        _detail.value = open.copy(loading = false, error = null)
                        emitRefreshError(outcome, detailFetchedAtMs, FitnessRefreshTarget.SESSION_DETAIL)
                    } else {
                        _detail.value = open.copy(loading = false, error = messageFor(outcome))
                    }
                }
            }
        }
    }

    private fun updateRefreshing() {
        _refreshing.value =
            dashboardRefreshing ||
            historyRefreshing ||
            exercisesRefreshing ||
            logRefreshing ||
            detailRefreshing
    }

    private fun emitRefreshError(
        outcome: NetworkOutcome<*>,
        fetchedAtMs: Long?,
        target: FitnessRefreshTarget,
    ) {
        _refreshErrors.trySend(
            FitnessRefreshError(
                message = appRefreshErrorMessage(outcome, fetchedAtMs, now()),
                target = target,
            ),
        )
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
