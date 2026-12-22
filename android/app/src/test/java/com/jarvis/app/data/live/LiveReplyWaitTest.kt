package com.jarvis.app.data.live

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveReplyWaitTest {

    private class Harness(scope: TestScope) {
        val changes = mutableListOf<Boolean>()
        val wait = LiveReplyWait(
            scope = scope.backgroundScope,
            now = { scope.testScheduler.currentTime },
            onWaiting = { changes += it },
            quietMs = 1_000,
            giveUpMs = 10_000,
        )
    }

    @Test
    fun waitsOnlyAfterTheUserGoesQuiet() = runTest {
        val h = Harness(this)
        h.wait.heardVoice()
        h.wait.expect()

        advanceTimeBy(900); runCurrent()
        assertTrue(h.changes.isEmpty())

        advanceTimeBy(200); runCurrent()
        assertEquals(listOf(true), h.changes)
    }

    @Test
    fun aQuickReplyNeverShowsTheWait() = runTest {
        val h = Harness(this)
        h.wait.heardVoice()
        h.wait.expect()
        advanceTimeBy(800); runCurrent()
        h.wait.cancel()

        advanceTimeBy(20_000); runCurrent()
        assertTrue(h.changes.isEmpty())
    }

    @Test
    fun speakingAgainStopsTheWaitUntilTheNextQuietSpell() = runTest {
        val h = Harness(this)
        h.wait.heardVoice()
        h.wait.expect()
        advanceTimeBy(2_000); runCurrent()
        h.wait.heardVoice()

        advanceTimeBy(200); runCurrent()
        assertEquals(listOf(true, false), h.changes)

        advanceTimeBy(1_000); runCurrent()
        assertEquals(listOf(true, false, true), h.changes)
    }

    @Test
    fun givesUpWhenNoReplyComes() = runTest {
        val h = Harness(this)
        h.wait.expect()

        advanceTimeBy(9_000); runCurrent()
        assertEquals(listOf(true), h.changes)

        advanceTimeBy(1_100); runCurrent()
        assertEquals(listOf(true, false), h.changes)
    }
}
