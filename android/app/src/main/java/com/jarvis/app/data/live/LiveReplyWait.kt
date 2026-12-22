package com.jarvis.app.data.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Notices when the user has finished asking and Jarvis has not started answering.
 *
 * Gemini Live sends nothing between the end of the user's turn and the first word of the reply, so
 * the pause is inferred: after [expect], once the mic has been quiet for [quietMs], [onWaiting]
 * turns true. Speaking again turns it off until the next quiet spell, and [giveUpMs] after the last
 * [expect] it turns off for good, because Gemini may decide a remark needs no reply.
 *
 * [expect] and [cancel] belong to the main thread. [heardVoice] only stamps a time, so the mic
 * thread can call it per chunk.
 */
class LiveReplyWait(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onWaiting: (Boolean) -> Unit,
    private val quietMs: Long = QUIET_MS,
    private val giveUpMs: Long = GIVE_UP_MS,
) {
    @Volatile private var lastVoiceAt = Long.MIN_VALUE / 2
    private var expectedAt = 0L
    private var job: Job? = null

    /** A reply is due: the user said something, or a tool handed its result back. */
    fun expect() {
        expectedAt = now()
        if (job?.isActive != true) job = scope.launch { watch() }
    }

    fun heardVoice() {
        lastVoiceAt = now()
    }

    /** The reply started, or none is due any more. The caller sets the next state itself. */
    fun cancel() {
        job?.cancel()
        job = null
    }

    private suspend fun watch() {
        var waiting = false
        while (now() - expectedAt < giveUpMs) {
            val quiet = now() - lastVoiceAt >= quietMs
            if (quiet != waiting) {
                waiting = quiet
                onWaiting(waiting)
            }
            delay(POLL_MS)
        }
        if (waiting) onWaiting(false)
    }

    companion object {
        /** Longer than a normal reply gap, so quick answers never flash the thinking pose. */
        const val QUIET_MS = 1_200L
        const val GIVE_UP_MS = 12_000L
        private const val POLL_MS = 100L
    }
}
