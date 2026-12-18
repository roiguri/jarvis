package com.jarvis.app.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarvis.app.data.live.ProsodySnapshot
import com.jarvis.app.ui.theme.JarvisTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.random.Random

/**
 * Skia/Roborazzi visual render suite for the native vector [JarvisAvatarCanvas].
 * Renders high-res poses across Bust/Full framing and Light/Dark themes for art-direction inspection.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w420dp-h560dp-xxhdpi")
class JarvisAvatarRenderTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun renderPose(
        fileName: String,
        frame: AvatarFrame,
        crop: AvatarCrop,
        darkTheme: Boolean,
    ) {
        composeRule.setContent {
            JarvisTheme(darkTheme = darkTheme, dynamicColor = false) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                    contentAlignment = Alignment.Center,
                ) {
                    JarvisAvatarCanvas(
                        frame = frame,
                        crop = crop,
                        modifier = if (crop == AvatarCrop.BUST_CHAT) {
                            Modifier.size(380.dp, 380.dp)
                        } else {
                            Modifier.size(380.dp, 520.dp)
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage(
            filePath = "build/outputs/roborazzi/avatar/$fileName",
        )
    }

    private fun restFrame(): AvatarFrame {
        val engine = AvatarEngine(Random(1))
        return engine.step(0f, AvatarMode.IDLE)
    }

    @Test
    fun renderRestBustLight() {
        renderPose("avatar_rest_bust_light.png", restFrame(), AvatarCrop.BUST_CHAT, darkTheme = false)
    }

    @Test
    fun renderRestBustDark() {
        renderPose("avatar_rest_bust_dark.png", restFrame(), AvatarCrop.BUST_CHAT, darkTheme = true)
    }

    @Test
    fun renderRestFullLight() {
        renderPose("avatar_rest_full_light.png", restFrame(), AvatarCrop.FULL_BODY, darkTheme = false)
    }

    @Test
    fun renderRestFullDark() {
        renderPose("avatar_rest_full_dark.png", restFrame(), AvatarCrop.FULL_BODY, darkTheme = true)
    }

    @Test
    fun renderSpeakingBustLight() {
        val engine = AvatarEngine(Random(2))
        var frame = engine.step(0.016f, AvatarMode.IDLE)
        repeat(24) {
            frame = engine.step(
                dtSec = 0.016f,
                mode = AvatarMode.SPEAKING,
                expression = AvatarExpression.HAPPY,
                prosody = ProsodySnapshot(energy = 82f, widthBias = 0.65f, pitchNorm = 0.35f),
            )
        }
        renderPose("avatar_speaking_bust_light.png", frame, AvatarCrop.BUST_CHAT, darkTheme = false)
    }

    @Test
    fun renderThinkingBustLight() {
        val engine = AvatarEngine(Random(3))
        var frame = engine.step(0.016f, AvatarMode.IDLE)
        repeat(45) {
            frame = engine.step(dtSec = 0.016f, mode = AvatarMode.THINKING)
        }
        renderPose("avatar_thinking_bust_light.png", frame, AvatarCrop.BUST_CHAT, darkTheme = false)
    }

    @Test
    fun renderWavePeakBustLight() {
        val engine = AvatarEngine(Random(4))
        engine.triggerGesture(AvatarGesture.WAVE)
        var frame = engine.step(0.016f, AvatarMode.SPEAKING)
        repeat(32) {
            frame = engine.step(
                dtSec = 0.016f,
                mode = AvatarMode.SPEAKING,
                expression = AvatarExpression.HAPPY,
                prosody = ProsodySnapshot(energy = 45f, widthBias = 0.7f, pitchNorm = 0.25f),
            )
        }
        renderPose("avatar_wave_peak_bust_light.png", frame, AvatarCrop.BUST_CHAT, darkTheme = false)
    }

    @Test
    fun renderWavePeakFullLight() {
        val engine = AvatarEngine(Random(4))
        engine.triggerGesture(AvatarGesture.WAVE)
        var frame = engine.step(0.016f, AvatarMode.SPEAKING)
        repeat(32) {
            frame = engine.step(
                dtSec = 0.016f,
                mode = AvatarMode.SPEAKING,
                expression = AvatarExpression.HAPPY,
                prosody = ProsodySnapshot(energy = 45f, widthBias = 0.7f, pitchNorm = 0.25f),
            )
        }
        renderPose("avatar_wave_peak_full_light.png", frame, AvatarCrop.FULL_BODY, darkTheme = false)
    }

    @Test
    fun renderPointRightBustLight() {
        val engine = AvatarEngine(Random(5))
        engine.triggerGesture(AvatarGesture.POINT)
        var frame = engine.step(0.016f, AvatarMode.SPEAKING)
        repeat(34) {
            frame = engine.step(
                dtSec = 0.016f,
                mode = AvatarMode.SPEAKING,
                prosody = ProsodySnapshot(energy = 60f, widthBias = 0.55f, pitchNorm = 0.15f),
            )
        }
        renderPose("avatar_point_right_bust_light.png", frame, AvatarCrop.BUST_CHAT, darkTheme = false)
    }

    @Test
    fun renderPointRightFullLight() {
        val engine = AvatarEngine(Random(5))
        engine.triggerGesture(AvatarGesture.POINT)
        var frame = engine.step(0.016f, AvatarMode.SPEAKING)
        repeat(34) {
            frame = engine.step(
                dtSec = 0.016f,
                mode = AvatarMode.SPEAKING,
                prosody = ProsodySnapshot(energy = 60f, widthBias = 0.55f, pitchNorm = 0.15f),
            )
        }
        renderPose("avatar_point_right_full_light.png", frame, AvatarCrop.FULL_BODY, darkTheme = false)
    }
}
