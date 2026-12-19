package com.jarvis.app.data.actions

import com.jarvis.app.data.network.NetworkOutcome
import com.jarvis.app.data.session.SessionRepository
import com.jarvis.app.ui.chat.blocks.BlockTapState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * App-scoped coordinator for interactive block taps (`POST /v1/actions`) shared across
 * surfaces outside `ChatScreen` (e.g. `LiveElementDock` in Live Mode and future PiP/widgets).
 *
 * Tracks per-message [BlockTapState] transitions (`Committed` → `Awaiting` → `TimedOut`,
 * `Failed`, `OfflineRefused`, `ResolvedElsewhere`) so `ConfirmationBlockCard` and
 * `FormBlockCard` render identically in Live Mode as they do in the chat thread.
 */
class BlockActionCoordinator(
    private val actionsApi: ActionsApi,
    private val sessionRepository: SessionRepository,
    private val scope: CoroutineScope,
) {
    private val _tapStates = MutableStateFlow<Map<Int, BlockTapState>>(emptyMap())
    val tapStates: StateFlow<Map<Int, BlockTapState>> = _tapStates.asStateFlow()

    private val graceJobs = ConcurrentHashMap<Int, Job>()
    private val timeoutJobs = ConcurrentHashMap<Int, Job>()

    fun tap(messageId: Int, actionId: String, values: JsonObject? = null) {
        val current = _tapStates.value[messageId]
        if (current is BlockTapState.Committed || current is BlockTapState.Awaiting) return

        _tapStates.update { it + (messageId to BlockTapState.Committed(actionId)) }
        startAwaitingGrace(messageId, actionId)

        scope.launch {
            try {
                val active = sessionRepository.currentSession() ?: run {
                    settle(messageId, BlockTapState.Failed)
                    return@launch
                }
                when (
                    val outcome = actionsApi.post(
                        active.connection.baseUrl,
                        active.token,
                        messageId,
                        actionId,
                        values,
                    )
                ) {
                    is NetworkOutcome.Success -> Unit
                    is NetworkOutcome.HttpFailure -> {
                        val resolvedState = outcome.error
                            ?.takeIf { it.code == "already_resolved" }
                            ?.detail?.get("state")
                            ?.let { it as? JsonPrimitive }
                            ?.contentOrNull
                        val next = when {
                            resolvedState != null -> BlockTapState.ResolvedElsewhere(resolvedState)
                            outcome.error?.code == "already_pending" -> BlockTapState.Awaiting(actionId)
                            else -> BlockTapState.Failed
                        }
                        settle(messageId, next)
                        if (next is BlockTapState.Awaiting) startAwaitingTimeout(messageId)
                    }
                    NetworkOutcome.Timeout,
                    NetworkOutcome.Unreachable,
                    NetworkOutcome.UnexpectedBody,
                    -> settle(messageId, BlockTapState.Failed)
                    NetworkOutcome.Offline -> settle(messageId, BlockTapState.OfflineRefused)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                settle(messageId, BlockTapState.Failed)
            }
        }
    }

    private fun startAwaitingGrace(messageId: Int, actionId: String) {
        graceJobs.remove(messageId)?.cancel()
        graceJobs[messageId] = scope.launch {
            delay(AWAITING_GRACE_MS)
            if (_tapStates.value[messageId] is BlockTapState.Committed) {
                _tapStates.update { it + (messageId to BlockTapState.Awaiting(actionId)) }
                startAwaitingTimeout(messageId)
            }
        }
    }

    private fun startAwaitingTimeout(messageId: Int) {
        timeoutJobs.remove(messageId)?.cancel()
        timeoutJobs[messageId] = scope.launch {
            delay(AWAITING_TIMEOUT_MS)
            if (_tapStates.value[messageId] is BlockTapState.Awaiting) {
                _tapStates.update { it + (messageId to BlockTapState.TimedOut) }
            }
        }
    }

    private fun settle(messageId: Int, state: BlockTapState) {
        graceJobs.remove(messageId)?.cancel()
        timeoutJobs.remove(messageId)?.cancel()
        _tapStates.update { it + (messageId to state) }
    }

    companion object {
        private const val AWAITING_GRACE_MS = 650L
        private const val AWAITING_TIMEOUT_MS = 30_000L
    }
}
