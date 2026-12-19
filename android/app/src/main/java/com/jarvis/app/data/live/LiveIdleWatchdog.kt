package com.jarvis.app.data.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Hangs up a Live call nobody is using, with a warning first.
 *
 * After [idleMs] without [touch] (speech from either side, a running tool, a "Keep going") it
 * counts down [graceMs] in whole seconds through [onWarning], then calls [onExpired]. A [touch]
 * during the countdown cancels it (`onWarning(null)`). While [pause]d — the call is on hold for a
 * phone call — the clock does not run at all, so a long phone call never ends Live behind it.
 *
 * [touch] only stamps a time, so it is cheap enough to call per audio chunk.
 */
class LiveIdleWatchdog(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onWarning: (secondsLeft: Int?) -> Unit,
    private val onExpired: () -> Unit,
    private val idleMs: Long = IDLE_MS,
    private val graceMs: Long = GRACE_MS,
) {
    @Volatile private var lastActivity = 0L
    @Volatile private var paused = false
    private var job: Job? = null

    fun start() {
        job?.cancel()
        lastActivity = now()
        paused = false
        job = scope.launch { watch() }
    }

    fun touch() {
        lastActivity = now()
    }

    fun pause() {
        paused = true
    }

    fun resume() {
        lastActivity = now()
        paused = false
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun watch() {
        while (scope.isActive) {
            if (paused) {
                delay(POLL_MS)
                continue
            }
            val dueIn = lastActivity + idleMs - now()
            if (dueIn > 0) {
                delay(dueIn)
                continue
            }
            if (countDown()) {
                onExpired()
                return
            }
        }
    }

    /** True when the countdown ran out; false when activity or a hold cut it short. */
    private suspend fun countDown(): Boolean {
        val warnedAt = now()
        var left = (graceMs / 1000).toInt()
        while (left > 0) {
            onWarning(left)
            delay(1000)
            if (paused || lastActivity >= warnedAt) {
                onWarning(null)
                return false
            }
            left--
        }
        onWarning(null)
        return true
    }

    companion object {
        const val IDLE_MS = 5 * 60_000L
        const val GRACE_MS = 30_000L
        private const val POLL_MS = 1_000L
    }
}
