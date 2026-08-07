package com.jarvis.app.ui.apps.fitness

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.apps.AppQueryClient
import com.jarvis.app.data.apps.FitnessSessionDto
import com.jarvis.app.data.apps.FitnessTileDto
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * What the fitness screen is showing, or why it is not. The same four cases
 * [com.jarvis.app.ui.apps.travel.TravelUiState] keeps apart, and for the same reason: an
 * agent that never answered is not the same news as one that answered with an error.
 */
sealed interface FitnessUiState {
    data object Loading : FitnessUiState

    data class Loaded(val tile: FitnessTileDto) : FitnessUiState

    /** The agent never answered. Distinct from [Failed] so the screen can say which. */
    data object TimedOut : FitnessUiState

    data class Failed(val message: String) : FitnessUiState
}

/**
 * The fitness app's one query: plans, what is booked, and what has been logged.
 *
 * Shaped after [com.jarvis.app.ui.apps.travel.TravelViewModel], which is itself shaped after
 * memory's. Like travel there is no folder to descend into, so there is one load site.
 *
 * **History paging is client-side, over what one answer delivered.** The screen's "load more"
 * moves [historyShown] rather than asking again, because `tile` is a single read and a second
 * page would be a second entry. That bounds how far back this screen can ever reach to what
 * the agent chose to send — acceptable while it sends a season, and the thing to revisit
 * first when it does not.
 */
class FitnessViewModel(
    private val sessionRepository: SessionRepository,
    private val queryClient: AppQueryClient,
    private val ns: String,
) : ViewModel() {

    private val _state = MutableStateFlow<FitnessUiState>(FitnessUiState.Loading)
    val state: StateFlow<FitnessUiState> = _state.asStateFlow()

    /**
     * Whether a tile has ever arrived — what separates the wait with nothing behind it from a
     * retry after a load that already succeeded once, which has content to keep showing.
     */
    private val _everLoaded = MutableStateFlow(false)
    val everLoaded: StateFlow<Boolean> = _everLoaded.asStateFlow()

    private val _historyShown = MutableStateFlow(HISTORY_PAGE)
    val historyShown: StateFlow<Int> = _historyShown.asStateFlow()

    private var inFlight: Job? = null

    init {
        load()
    }

    fun retry() {
        if (_state.value is FitnessUiState.Loading) return
        load()
    }

    fun showMoreHistory() {
        _historyShown.value += HISTORY_PAGE
    }

    private fun load() {
        inFlight?.cancel()
        _state.value = FitnessUiState.Loading
        inFlight = viewModelScope.launch {
            val session = sessionRepository.currentSession()
            if (session == null) {
                _state.value = FitnessUiState.Failed("You are not signed in.")
                return@launch
            }
            val outcome = queryClient.get(
                baseUrl = session.connection.baseUrl,
                token = session.token,
                ns = ns,
                entryId = ENTRY_TILE,
                params = emptyMap(),
                deserializer = FitnessTileDto.serializer(),
            )
            val next = toFitnessUiState(outcome)
            // Latched before the state it describes, and with no suspension between them, so
            // the screen never observes a tile without the flag that admits it exists.
            if (next is FitnessUiState.Loaded) {
                _everLoaded.value = true
                // A fresh answer is a fresh list; keeping a deep scroll position over it would
                // page through rows that are no longer the ones that were paged to.
                _historyShown.value = HISTORY_PAGE
            }
            _state.value = next
        }
    }

    companion object {
        const val ENTRY_TILE = "tile"

        /** What the mock's own pager moves by, and what "load N more" counts out. */
        const val HISTORY_PAGE = 4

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
 * Maps one relayed answer onto what the screen shows. A pure function, not a method, so it is
 * testable with no [FitnessViewModel] and no session to fake.
 */
fun toFitnessUiState(outcome: NetworkOutcome<FitnessTileDto>): FitnessUiState = when (outcome) {
    is NetworkOutcome.Success -> FitnessUiState.Loaded(outcome.body)
    // The hub's own timeout and the socket's are the same news to a reader: the agent did not
    // answer. They differ only in whose patience ran out first.
    NetworkOutcome.Timeout -> FitnessUiState.TimedOut
    is NetworkOutcome.HttpFailure ->
        if (outcome.error?.code == CODE_AGENT_TIMEOUT) {
            FitnessUiState.TimedOut
        } else {
            FitnessUiState.Failed(outcome.error?.message ?: "Jarvis could not read your training.")
        }
    NetworkOutcome.Offline -> FitnessUiState.Failed("You are offline.")
    NetworkOutcome.Unreachable -> FitnessUiState.Failed("Jarvis is unreachable.")
    NetworkOutcome.UnexpectedBody ->
        FitnessUiState.Failed("Jarvis sent something this app could not read.")
}

/**
 * The header's second line — this week against every plan's target, in the payload's own
 * order. Empty when there are no plans, which [com.jarvis.app.ui.apps.AppHeader] already
 * reserves the space for.
 */
fun headerSubtitle(tile: FitnessTileDto): String =
    tile.plans.joinToString(" · ") { "${it.done}/${it.target} ${it.short}" }

private val TIME_ONLY = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)
private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/**
 * An upcoming session's "when" — `Today · 18:00`, `Tomorrow · 06:30`, `Fri · 07:00`.
 *
 * **Relative to the agent's [today], never the device's**, the same rule travel's status pill
 * runs on. A phone in another timezone would otherwise name a different day than the one the
 * session was booked for.
 *
 * A day too far out for a weekday to be unambiguous falls back to the date. Anything
 * unparseable returns empty rather than guessing — the row then simply carries no time.
 */
fun sessionWhenText(session: FitnessSessionDto, today: String?): String {
    val starts = session.startsAt?.let(::parseOffset) ?: return ""
    val time = starts.format(TIME_ONLY)
    val todayDate = today?.let(::parseDate) ?: return time
    return when (ChronoUnit.DAYS.between(todayDate, starts.toLocalDate())) {
        0L -> "Today · $time"
        1L -> "Tomorrow · $time"
        // Past six days a weekday name starts pointing at two different dates.
        in 2L..6L -> "${starts.format(WEEKDAY)} · $time"
        else -> "${starts.format(DAY_MONTH)} · $time"
    }
}

/** A logged session's date, as its row and its lift entries both label it: `5 Aug`. */
fun shortDateText(iso: String?): String = iso?.let(::parseDate)?.format(DAY_MONTH) ?: ""

/**
 * "Ron is booked in" · "Ron and Maya are booked in" · "Ron, Tal and Maya are booked in".
 *
 * The names are the payload's and the sentence is this side's: joining a list into English is
 * grammar, which is presentation, and an agent building the string would be deciding how the
 * client reads.
 */
fun friendsLine(names: List<String>): String = when (names.size) {
    0 -> ""
    1 -> "${names[0]} is booked in"
    else -> "${names.dropLast(1).joinToString(", ")} and ${names.last()} are booked in"
}

private fun parseOffset(value: String): OffsetDateTime? = try {
    OffsetDateTime.parse(value)
} catch (e: DateTimeParseException) {
    null
}

private fun parseDate(value: String): LocalDate? = try {
    LocalDate.parse(value)
} catch (e: DateTimeParseException) {
    null
}
