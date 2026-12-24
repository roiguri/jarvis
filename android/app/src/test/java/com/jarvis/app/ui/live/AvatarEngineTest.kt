package com.jarvis.app.ui.live

import com.jarvis.app.data.live.ProsodySnapshot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class AvatarEngineTest {

    @Test
    fun thinkingModeLiftsGazeUpRightAndTiltsHead() {
        val engine = AvatarEngine(Random(42))
        var frame = engine.step(0.016f, AvatarMode.IDLE)
        repeat(40) {
            frame = engine.step(0.016f, AvatarMode.THINKING)
        }
        assertTrue("Expected up-right eyeOx > 4, got ${frame.eyeOx}", frame.eyeOx > 4f)
        assertTrue("Expected upward eyeOy < -3, got ${frame.eyeOy}", frame.eyeOy < -3f)
        assertTrue("Expected thinking headTiltRad > 0.10, got ${frame.headTiltRad}", frame.headTiltRad > 0.10f)
        assertTrue("Expected chin-ponder forearm fold < -1.2, got ${frame.armLF}", frame.armLF < -1.2f)
    }

    @Test
    fun waveGestureRaisesLeftArmShowsWaveHandAndReturnsToRest() {
        val engine = AvatarEngine(Random(7))
        engine.triggerGesture(AvatarGesture.WAVE)

        var sawWaveHand = false
        var peakArmLU = -10f
        var frame = engine.step(0.016f, AvatarMode.SPEAKING)
        repeat(120) {
            frame = engine.step(0.016f, AvatarMode.SPEAKING)
            if (frame.showWaveHand) sawWaveHand = true
            if (frame.armLU > peakArmLU) peakArmLU = frame.armLU
        }
        assertTrue("Expected wave hand sprite during wave", sawWaveHand)
        assertTrue("Expected left upper arm lift > 0.9 rad, got $peakArmLU", peakArmLU > 0.9f)
        assertFalse("Expected wave hand cleared after wave finishes", frame.showWaveHand)
    }

    @Test
    fun cancelGestureStopsWaveImmediately() {
        val engine = AvatarEngine(Random(7))
        engine.triggerGesture(AvatarGesture.WAVE)
        var frame = engine.step(0.016f, AvatarMode.SPEAKING)
        repeat(25) {
            frame = engine.step(0.016f, AvatarMode.SPEAKING)
        }
        assertTrue("Expected wave active mid-gesture", frame.showWaveHand)

        engine.triggerGesture(AvatarGesture.NONE_CANCEL)
        frame = engine.step(0.016f, AvatarMode.LISTENING)
        assertFalse("Expected wave cancelled immediately", frame.showWaveHand)
    }

    @Test
    fun speakingEnergyOpensMouthAndZeroEnergyClosesCleanly() {
        val engine = AvatarEngine(Random(1))
        var frame = engine.step(0.016f, AvatarMode.IDLE)
        repeat(15) {
            frame = engine.step(
                dtSec = 0.016f,
                mode = AvatarMode.SPEAKING,
                prosody = ProsodySnapshot(energy = 85f, widthBias = 0.7f, pitchNorm = 0.4f),
            )
        }
        assertTrue("Expected mouthOpen > 0.75, got ${frame.mouthOpen}", frame.mouthOpen > 0.75f)
        assertTrue("Expected speakingW > 0.85, got ${frame.speakingW}", frame.speakingW > 0.85f)

        repeat(40) {
            frame = engine.step(
                dtSec = 0.016f,
                mode = AvatarMode.LISTENING,
                prosody = ProsodySnapshot(energy = 0f, widthBias = 0.5f, pitchNorm = 0f),
            )
        }
        assertTrue("Expected mouthOpen near 0 at rest, got ${frame.mouthOpen}", frame.mouthOpen < 0.02f)
    }

    @Test
    fun listeningEarGlowReactsToUserMicLevel() {
        val engineQuiet = AvatarEngine(Random(3))
        val engineLoud = AvatarEngine(Random(3))
        val quiet = engineQuiet.step(0.016f, AvatarMode.LISTENING, userMicLevel = 0f)
        val loud = engineLoud.step(0.016f, AvatarMode.LISTENING, userMicLevel = 0.8f)
        assertTrue("Expected earGlow to boost on user mic speech", loud.earGlow > quiet.earGlow + 0.2f)
    }

    @Test
    fun faceChangesOnlyWhileTheEyesAreShutAndReturnsToNeutral() {
        val engine = AvatarEngine(Random(3))
        repeat(10) { engine.step(0.016f, AvatarMode.SPEAKING) }
        for (next in listOf(AvatarExpression.HAPPY, AvatarExpression.UNSURE, AvatarExpression.NEUTRAL)) {
            var previous = engine.step(0.016f, AvatarMode.SPEAKING, next)
            var changedAt = -1
            for (i in 0 until 60) {
                val frame = engine.step(0.016f, AvatarMode.SPEAKING, next)
                if (frame.face != previous.face) {
                    changedAt = i
                    assertTrue("Expected shut eyes at the change, got ${frame.eyeSy}", frame.eyeSy < 0.35f)
                }
                previous = frame
            }
            assertTrue("Expected the change within 0.3 s, got frame $changedAt", changedAt in 0..18)
            assertTrue("Expected $next, got ${previous.face}", previous.face == next)
        }
    }
}
