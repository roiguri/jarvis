package com.jarvis.app.ui.apps.travel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.TravelTileDto
import com.jarvis.app.data.apps.TravelTripDto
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
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * What the trip screen is showing, or why it is not.
 *
 * The failure cases are kept apart for the same reason [com.jarvis.app.ui.apps.memory.MemoryUiState]
 * keeps them apart: an agent that never answered is not the same news as one that answered
 * with an error, and folding them into one string would let a silent agent read as "you
 * have no trip" — the exact conflation this split exists to prevent, once the screen has a
 * no-trip state of its own.
 */
sealed interface TravelUiState {
    data object Loading : TravelUiState

    data class Loaded(val tile: TravelTileDto) : TravelUiState

    /** The agent never answered. Distinct from [Failed] so the screen can say which. */
    data object TimedOut : TravelUiState

    data class Failed(val message: String) : TravelUiState
}

/**
 * The travel app's one query: the current trip, as `tile` answers it.
 *
 * Shaped after [com.jarvis.app.ui.apps.memory.MemoryViewModel]'s load/retry/everLoaded
 * split rather than promoted alongside it — travel has no folder to descend into, so
 * there is only one load site here where memory has several, and a shared base would be
 * abstracting over a single caller on each side.
 */
class TravelViewModel(
    private val sessionRepository: SessionRepository,
    private val queryClient: AppQueryClient,
    private val ns: String,
    private val now: () -> Instant = Instant::now,
) : ViewModel() {

    private val _state = MutableStateFlow<TravelUiState>(TravelUiState.Loading)
    val state: StateFlow<TravelUiState> = _state.asStateFlow()

    /**
     * Whether a tile has ever arrived — what separates the wait with nothing behind it
     * (which takes the whole area under the app header) from a retry after a load that
     * already succeeded once, which has real content to keep showing around it.
     */
    private val _everLoaded = MutableStateFlow(false)
    val everLoaded: StateFlow<Boolean> = _everLoaded.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _refreshErrors = Channel<String>(Channel.BUFFERED)
    val refreshErrors: Flow<String> = _refreshErrors.receiveAsFlow()

    private var lastFetchedAtMs: Long? = null
    private var inFlight: Job? = null

    init {
        queryClient.peekMemory(
            ns = ns,
            entryId = ENTRY_TILE,
            params = emptyMap(),
            deserializer = TravelTileDto.serializer(),
        )?.let { cached ->
            // Latched before the state it describes so observers never see Loaded with everLoaded false.
            _everLoaded.value = true
            _state.value = TravelUiState.Loaded(cached.value)
            lastFetchedAtMs = cached.fetchedAtMs
            _refreshing.value = true
        }
        load()
    }

    fun retry() {
        if (_refreshing.value || _state.value is TravelUiState.Loading) return
        if (_state.value !is TravelUiState.Loaded) {
            _state.value = TravelUiState.Loading
        }
        load()
    }

    private fun load() {
        inFlight?.cancel()
        inFlight = viewModelScope.launch {
            if (_state.value !is TravelUiState.Loaded) {
                queryClient.peek(
                    ns = ns,
                    entryId = ENTRY_TILE,
                    params = emptyMap(),
                    deserializer = TravelTileDto.serializer(),
                )?.let { cached ->
                    _everLoaded.value = true
                    _state.value = TravelUiState.Loaded(cached.value)
                    lastFetchedAtMs = cached.fetchedAtMs
                    _refreshing.value = true
                }
            } else {
                _refreshing.value = true
            }

            val session = sessionRepository.currentSession()
            if (session == null) {
                _refreshing.value = false
                if (_state.value !is TravelUiState.Loaded) {
                    _state.value = TravelUiState.Failed("You are not signed in.")
                }
                return@launch
            }
            val outcome = queryClient.get(
                baseUrl = session.connection.baseUrl,
                token = session.token,
                ns = ns,
                entryId = ENTRY_TILE,
                params = emptyMap(),
                deserializer = TravelTileDto.serializer(),
            )
            _refreshing.value = false

            when (outcome) {
                is NetworkOutcome.Success -> {
                    // Latched before the state it describes, and with no suspension between them,
                    // so the screen never observes a tile without the flag that admits it exists.
                    _everLoaded.value = true
                    lastFetchedAtMs = now().toEpochMilli()
                    _state.value = TravelUiState.Loaded(outcome.body)
                }
                else -> {
                    if (_state.value is TravelUiState.Loaded) {
                        _refreshErrors.trySend(appRefreshErrorMessage(outcome, lastFetchedAtMs, now()))
                    } else {
                        _state.value = toTravelUiState(outcome)
                    }
                }
            }
        }
    }

    companion object {
        const val ENTRY_TILE = "tile"

        fun factory(
            sessionRepository: SessionRepository,
            queryClient: AppQueryClient,
            ns: String,
        ) = viewModelFactory {
            initializer { TravelViewModel(sessionRepository, queryClient, ns) }
        }
    }
}

private const val CODE_AGENT_TIMEOUT = "agent_timeout"

/**
 * Maps one relayed answer onto what the screen shows. A pure function, not a method, so it
 * is testable with no [TravelViewModel] and no session to fake.
 */
fun toTravelUiState(outcome: NetworkOutcome<TravelTileDto>): TravelUiState = when (outcome) {
    is NetworkOutcome.Success -> TravelUiState.Loaded(outcome.body)
    // The hub's own timeout and the socket's are the same news to a reader: the agent did
    // not answer. They differ only in whose patience ran out first.
    NetworkOutcome.Timeout -> TravelUiState.TimedOut
    is NetworkOutcome.HttpFailure ->
        if (outcome.error?.code == CODE_AGENT_TIMEOUT) {
            TravelUiState.TimedOut
        } else {
            TravelUiState.Failed(outcome.error?.message ?: "Jarvis could not read your trip.")
        }
    NetworkOutcome.Offline -> TravelUiState.Failed("You are offline.")
    NetworkOutcome.Unreachable -> TravelUiState.Failed("Jarvis is unreachable.")
    NetworkOutcome.UnexpectedBody ->
        TravelUiState.Failed("Jarvis sent something this app could not read.")
}

/**
 * The status pill's text, over its four states. Derived entirely from the payload —
 * [TravelTripDto.today] is the agent's own clock, computed in the trip's timezone, so no
 * device clock is read anywhere in this file.
 */
fun statusPillText(trip: TravelTripDto): String = when (trip.position) {
    TravelTripDto.POSITION_DURING -> dayOfTotalText(trip)
    TravelTripDto.POSITION_BEFORE -> daysUntilText(trip)
    TravelTripDto.POSITION_AFTER -> "Finished"
    TravelTripDto.POSITION_UNDATED -> "Someday"
    // `position` is a closed set enforced agent-side; an unrecognised value has nowhere
    // honest to point, so the pill draws nothing rather than a guess.
    else -> ""
}

private fun dayOfTotalText(trip: TravelTripDto): String {
    val start = trip.startDate?.let(LocalDate::parse) ?: return ""
    val end = trip.endDate?.let(LocalDate::parse) ?: return ""
    val today = LocalDate.parse(trip.today)
    val total = ChronoUnit.DAYS.between(start, end) + 1
    val current = ChronoUnit.DAYS.between(start, today) + 1
    return "Day $current of $total"
}

private fun daysUntilText(trip: TravelTripDto): String {
    val start = trip.startDate?.let(LocalDate::parse) ?: return ""
    val today = LocalDate.parse(trip.today)
    val days = ChronoUnit.DAYS.between(today, start)
    return if (days == 1L) "in 1 day" else "in $days days"
}

private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val DAY_MONTH_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val MONTH_ONLY = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)

/**
 * The trip card's second line: the date range and how long the trip runs, or — for a trip
 * with no dates at all — the one honest thing there is to say about it. `destinationName`
 * only appears when it differs from [TravelTripDto.destination]; an untitled trip carries
 * the same value in both and would otherwise state its destination twice.
 */
fun tripSubtitle(trip: TravelTripDto): String {
    val start = trip.startDate?.let(LocalDate::parse)
    val end = trip.endDate?.let(LocalDate::parse)
    val leading = if (start != null && end != null) {
        "${formatDateRange(start, end)} · ${durationText(start, end)}"
    } else {
        "No dates yet"
    }
    return if (trip.destinationName == trip.destination) {
        leading
    } else {
        "$leading · ${trip.destinationName}"
    }
}

private fun formatDateRange(start: LocalDate, end: LocalDate): String = when {
    start == end -> start.format(DAY_MONTH)
    start.year != end.year -> "${start.format(DAY_MONTH_YEAR)} – ${end.format(DAY_MONTH_YEAR)}"
    start.month != end.month -> "${start.format(DAY_MONTH)} – ${end.format(DAY_MONTH)}"
    else -> "${start.dayOfMonth}–${end.dayOfMonth} ${end.format(MONTH_ONLY)}"
}

private fun durationText(start: LocalDate, end: LocalDate): String {
    val days = ChronoUnit.DAYS.between(start, end) + 1
    return if (days == 1L) "1 day" else "$days days"
}
