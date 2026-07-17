package com.jarvis.app.domain

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class RetryCountdownTest {

    // The tick is a finite cold flow, so toList() collects it to completion under
    // runTest's virtual time — the one-second delays are advanced instantly.

    @Test
    fun `counts down to zero inclusive then completes`() = runTest {
        assertEquals(listOf(3, 2, 1, 0), RetryCountdown.tick(3).toList())
    }

    @Test
    fun `zero emits once and completes`() = runTest {
        assertEquals(listOf(0), RetryCountdown.tick(0).toList())
    }

    @Test
    fun `a negative total is clamped to a single zero`() = runTest {
        assertEquals(listOf(0), RetryCountdown.tick(-5).toList())
    }
}
