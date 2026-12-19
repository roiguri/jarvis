package com.jarvis.app.data.live

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveIdleWatchdogTest {

    private class Harness(scope: TestScope) {
        val warnings = mutableListOf<Int?>()
        var expired = false
        val dog = LiveIdleWatchdog(
            scope = scope.backgroundScope,
            now = { scope.testScheduler.currentTime },
            onWarning = { warnings += it },
            onExpired = { expired = true },
            idleMs = 10_000,
            graceMs = 3_000,
        )
    }

    @Test
    fun warnsAfterIdleThenExpiresAfterGrace() = runTest {
        val h = Harness(this)
        h.dog.start()

        advanceTimeBy(9_999); runCurrent()
        assertTrue(h.warnings.isEmpty())

        advanceTimeBy(1); runCurrent()
        assertEquals(listOf<Int?>(3), h.warnings)

        advanceTimeBy(3_000); runCurrent()
        assertEquals(listOf<Int?>(3, 2, 1, null), h.warnings)
        assertTrue(h.expired)
    }

    @Test
    fun activityDuringWarningCancelsItAndRestartsTheClock() = runTest {
        val h = Harness(this)
        h.dog.start()
        advanceTimeBy(11_000); runCurrent()
        h.dog.touch()

        advanceTimeBy(1_000); runCurrent()
        assertEquals(null, h.warnings.last())
        assertFalse(h.expired)

        // A full idle period from the touch, not from the start, before the next warning.
        advanceTimeBy(8_500); runCurrent()
        assertEquals(null, h.warnings.last())
        advanceTimeBy(600); runCurrent()
        assertEquals(3, h.warnings.last())
    }

    @Test
    fun holdFreezesTheClockAndResumeStartsAFreshPeriod() = runTest {
        val h = Harness(this)
        h.dog.start()
        advanceTimeBy(5_000); runCurrent()
        h.dog.pause()

        advanceTimeBy(60 * 60_000L); runCurrent()
        assertTrue(h.warnings.isEmpty())
        assertFalse(h.expired)

        h.dog.resume()
        advanceTimeBy(9_999); runCurrent()
        assertTrue(h.warnings.isEmpty())
        advanceTimeBy(1); runCurrent()
        assertEquals(3, h.warnings.last())
    }
}
