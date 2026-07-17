package com.jarvis.app.domain

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * A pure one-second ticker for the rate-limit countdown: emits [totalSeconds]
 * down to 0 inclusive, one per second. Framework-free (no CountDownTimer, no
 * wall-clock) so it's testable under runTest's virtual time.
 */
object RetryCountdown {
    fun tick(totalSeconds: Int): Flow<Int> = flow {
        var remaining = totalSeconds.coerceAtLeast(0)
        while (true) {
            emit(remaining)
            if (remaining <= 0) break
            delay(1_000)
            remaining -= 1
        }
    }
}
