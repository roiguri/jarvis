package com.jarvis.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [OrbitCore] is otherwise a Canvas of animated floats — there is no `compose-ui-test`
 * dependency in this module (see [com.jarvis.app.ui.richtext.RichTextTest]'s own note), so the
 * four drawn layers reading correctly and a frame holding across a real reduce-motion toggle are
 * glass, not unit, verification. What is pure here is [scaledMillis] — the "one clock" speed
 * multiplier every duration in the glyph goes through — and the exact values
 * [ORBIT_CORE_STATIC_FRAME] freezes on, so a future edit can't silently zero out a layer the
 * reduced-motion glyph depends on to still look like something.
 */
class OrbitCoreTest {

    @Test
    fun `speed 1x leaves a duration unchanged`() {
        assertEquals(2400, scaledMillis(2400, speed = 1f))
    }

    @Test
    fun `speed below 1 scales a duration down proportionally`() {
        assertEquals(1200, scaledMillis(2400, speed = 0.5f))
        assertEquals(1992, scaledMillis(2400, speed = 0.83f))
    }

    @Test
    fun `speed above 1 scales a duration up proportionally for slower tiers`() {
        // Decision: every duration in the glyph shares one clock. A slower tier (e.g. Stuck at
        // 1.43f, ~0.7x rate) lengthens every layer's cycle together.
        assertEquals(3432, scaledMillis(2400, speed = 1.43f))
    }

    @Test
    fun `a non-positive speed never yields a zero or negative duration`() {
        // infiniteRepeatable requires durationMillis greater than zero; nothing today passes
        // zero, but a future tier misconfigured to 0x must not crash the composition.
        assertTrue(scaledMillis(1000, speed = 0f) > 0)
    }

    @Test
    fun `the static frame holds the orbit ring at its starting angle`() {
        assertEquals(0f, ORBIT_CORE_STATIC_FRAME.orbitRingAngle)
    }

    @Test
    fun `the static frame holds the heart at its fullest beat`() {
        assertEquals(1f, ORBIT_CORE_STATIC_FRAME.heartScale)
        assertEquals(1f, ORBIT_CORE_STATIC_FRAME.heartAlpha)
    }

    @Test
    fun `the static frame keeps the expanding pulse ring visible at its start state`() {
        assertTrue(ORBIT_CORE_STATIC_FRAME.haloScale > 0f)
        assertTrue(ORBIT_CORE_STATIC_FRAME.haloAlpha > 0f)
    }
}
