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
    fun thinkingAndPointingDrive25dYawPitchAndTorsoCoupling() {
        val thinkEngine = AvatarEngine(Random(11))
        var thinkFrame = thinkEngine.step(0.016f, AvatarMode.IDLE)
        val restYaw = thinkFrame.headYaw
        repeat(45) {
            thinkFrame = thinkEngine.step(0.016f, AvatarMode.THINKING)
        }
        assertTrue("Expected thinking headYaw > restYaw, got ${thinkFrame.headYaw} vs $restYaw", thinkFrame.headYaw > restYaw + 0.25f)
        assertTrue("Expected thinking headPitch upward (< -0.2), got ${thinkFrame.headPitch}", thinkFrame.headPitch < -0.2f)
        assertTrue("Expected coupled torsoYaw > 0.2, got ${thinkFrame.torsoYaw}", thinkFrame.torsoYaw > 0.2f)

        val pointEngine = AvatarEngine(Random(12))
        pointEngine.triggerGesture(AvatarGesture.POINT)
        var peakPointMorph = 0f
        var sawIntermediateMorph = false
        var pointFrame = pointEngine.step(0.016f, AvatarMode.SPEAKING)
        repeat(70) {
            pointFrame = pointEngine.step(0.016f, AvatarMode.SPEAKING)
            if (pointFrame.pointHandMorph in 0.1f..0.85f) sawIntermediateMorph = true
            if (pointFrame.pointHandMorph > peakPointMorph) peakPointMorph = pointFrame.pointHandMorph
        }
        assertTrue("Expected smooth intermediate pointHandMorph", sawIntermediateMorph)
        assertTrue("Expected peak pointHandMorph > 0.85, got $peakPointMorph", peakPointMorph > 0.85f)
        assertTrue("Expected pointing headYaw > 0.45, got ${pointFrame.headYaw}", pointFrame.headYaw > 0.45f)
    }

    @Test
    fun waveHandMorphsSmoothlyAndBargeInSettlesWithSprings() {
        val engine = AvatarEngine(Random(9))
        engine.triggerGesture(AvatarGesture.WAVE)
        var sawIntermediate = false
        var peakMorph = 0f
        var frame = engine.step(0.016f, AvatarMode.SPEAKING)
        repeat(35) {
            frame = engine.step(0.016f, AvatarMode.SPEAKING)
            if (frame.waveHandMorph in 0.1f..0.85f) sawIntermediate = true
            if (frame.waveHandMorph > peakMorph) peakMorph = frame.waveHandMorph
        }
        assertTrue("Expected smooth intermediate waveHandMorph", sawIntermediate)
        assertTrue("Expected peak waveHandMorph > 0.85, got $peakMorph", peakMorph > 0.85f)

        // Barge-in interruption: immediate gesture cancel, smooth spring settle of arm & hand morph.
        val armAtCancel = frame.armLU
        engine.triggerGesture(AvatarGesture.NONE_CANCEL)
        val firstAfterCancel = engine.step(0.016f, AvatarMode.LISTENING)
        assertFalse("Expected wave flag cleared immediately", firstAfterCancel.showWaveHand)
        assertTrue(
            "Expected spring-physics arm not to snap to rest in 1 frame",
            kotlin.math.abs(firstAfterCancel.armLU - armAtCancel) < 0.25f,
        )
        repeat(80) {
            frame = engine.step(0.016f, AvatarMode.LISTENING)
        }
        assertTrue("Expected arm settled back near rest (< 0.1), got ${frame.armLU}", frame.armLU < 0.1f)
        assertTrue("Expected waveHandMorph settled near 0, got ${frame.waveHandMorph}", frame.waveHandMorph < 0.05f)
    }
}
