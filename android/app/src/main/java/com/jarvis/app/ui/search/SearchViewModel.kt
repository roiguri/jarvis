package com.jarvis.app.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.jarvis.app.data.chat.SearchApi
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.SessionRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Every state the search surface can be in. Five, not four: **[Unreachable] is not
 * [NoMatch]**. Reporting a hub that never answered as "no matches" would be the app making a
 * claim about history it never reached (architecture §7b), and it is the one collapse this
 * type exists to prevent — which is why the failure cases carry a message rather than
 * folding into an empty result list.
 */
sealed interface SearchUiState {
    /** No term typed. Not a search that found nothing — a search not yet asked for. */
    data object Idle : SearchUiState

    data object InFlight : SearchUiState

    data class Results(val messages: List<Message>, val hasMore: Boolean) : SearchUiState

    /** The hub answered, and nothing matched. [term] is carried so the screen can name it. */
    data class NoMatch(val term: String) : SearchUiState

    data class Unreachable(val message: String) : SearchUiState
}

/**
 * The query half of search: what was typed, what came back, and nothing drawn.
 *
 * **Typing is debounced into one request, and a new term cancels the one in flight.** Both
 * halves are needed and they are not the same guard. Without the debounce every keystroke is
 * a query; without the cancel, two queries race and the slower one wins by landing last —
 * which puts the results for `lisb` under the word `lisbon`. Cancelling is what makes the
 * ordering irrelevant rather than merely unlikely: a cancelled coroutine never reaches its
 * assignment, so a stale answer has no path to the state at all.
 */
class SearchViewModel(
    private val sessionRepository: SessionRepository,
    private val searchApi: SearchApi,
) : ViewModel() {

    private val _term = MutableStateFlow("")
    val term: StateFlow<String> = _term.asStateFlow()

    private val _state = MutableStateFlow<SearchUiState>(SearchUiState.Idle)
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    private var inFlight: Job? = null

    /**
     * A term is blank when it holds no non-whitespace character. Such a term is [Idle] rather
     * than a search returning nothing: the hub refuses an empty `q` outright, and asking it
     * to say so is a round trip to learn what is already known here.
     */
    fun onTermChanged(term: String) {
        if (term == _term.value) return
        _term.value = term

        inFlight?.cancel()
        if (term.isBlank()) {
            _state.value = SearchUiState.Idle
            return
        }

        _state.value = SearchUiState.InFlight
        inFlight = viewModelScope.launch {
            // The debounce lives inside the cancellable job, so a keystroke during the wait
            // cancels the wait rather than queueing a second one behind it.
            delay(DEBOUNCE_MS)
            _state.value = fetch(term)
        }
    }

    /** Re-runs the current term — the retry an [SearchUiState.Unreachable] screen offers. */
    fun retry() {
        val term = _term.value
        if (term.isBlank()) return
        inFlight?.cancel()
        _state.value = SearchUiState.InFlight
        inFlight = viewModelScope.launch { _state.value = fetch(term) }
    }

    private suspend fun fetch(term: String): SearchUiState {
        val session = sessionRepository.currentSession()
            ?: return SearchUiState.Unreachable("You are not signed in.")

        val outcome = searchApi.search(
            baseUrl = session.connection.baseUrl,
            token = session.token,
            term = term,
        )
        return when (outcome) {
            is NetworkOutcome.Success ->
                if (outcome.body.messages.isEmpty()) {
                    SearchUiState.NoMatch(term)
                } else {
                    SearchUiState.Results(outcome.body.messages, outcome.body.hasMore)
                }
            NetworkOutcome.Offline -> SearchUiState.Unreachable("You are offline.")
            NetworkOutcome.Timeout -> SearchUiState.Unreachable("Jarvis didn't answer.")
            NetworkOutcome.Unreachable -> SearchUiState.Unreachable("Jarvis is unreachable.")
            NetworkOutcome.UnexpectedBody ->
                SearchUiState.Unreachable("Jarvis sent something this app could not read.")
            is NetworkOutcome.HttpFailure -> SearchUiState.Unreachable(
                outcome.error?.message ?: "Jarvis could not search.",
            )
        }
    }

    companion object {
        /**
         * Long enough that an ordinary typing rhythm produces one query rather than one per
         * letter, short enough that a pause reads as the screen keeping up.
         */
        const val DEBOUNCE_MS = 300L

        fun factory(sessionRepository: SessionRepository, searchApi: SearchApi) =
            viewModelFactory { initializer { SearchViewModel(sessionRepository, searchApi) } }
    }
}
