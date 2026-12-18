package com.jarvis.app.ui.live

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import com.jarvis.app.data.live.PcmProsodyAnalyzer
import com.jarvis.app.data.live.ProsodySnapshot
import com.jarvis.app.ui.theme.JarvisColors
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private const val RAD_TO_DEG = (180.0 / PI).toFloat()

/** Primary outer warm ink outline weight in 512x680 logical rig space. */
internal const val INK_W = 5.4f

/** Interior armor seam & detail stroke weight in 512x680 logical rig space. */
internal const val DETAIL_INK_W = 3.4f

/**
 * Native 60/120 Hz Jetpack Compose Rive-style vector Jarvis speaking avatar.
 *
 * Pure vector Bezier geometry with warm cream cel-shading, two-pass unbroken ink silhouette limbs,
 * 2.5D head/visor/earcup/chest-badge parallax, smoothly morphing vector hands, and spring-physics
 * secondary motion driven by [AvatarEngine] and live [PcmProsodyAnalyzer] speech features.
 */
@Composable
fun JarvisAvatar(
    mode: AvatarMode,
    prosodyAnalyzer: PcmProsodyAnalyzer,
    modifier: Modifier = Modifier,
    expression: AvatarExpression = AvatarExpression.NEUTRAL,
    crop: AvatarCrop = AvatarCrop.BUST_CHAT,
    userMicLevel: Float = 0f,
    gestureTrigger: Pair<Int, AvatarGesture>? = null,
) {
    val engine = remember { AvatarEngine() }
    val latestMode by rememberUpdatedState(mode)
    val latestExpression by rememberUpdatedState(expression)
    val latestUserMicLevel by rememberUpdatedState(userMicLevel)

    LaunchedEffect(gestureTrigger) {
        if (gestureTrigger != null) {
            engine.triggerGesture(gestureTrigger.second)
        }
    }

    var frame by remember {
        mutableStateOf(
            engine.step(
                dtSec = 0f,
                mode = mode,
                expression = expression,
                prosody = ProsodySnapshot(),
                userMicLevel = userMicLevel,
            ),
        )
    }

    LaunchedEffect(engine, prosodyAnalyzer) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                val dtSec = if (lastNanos == 0L) {
                    1f / 60f
                } else {
                    ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                }
                lastNanos = frameNanos
                val prosody = prosodyAnalyzer.sample(dtSec = dtSec, nowNanos = frameNanos)
                frame = engine.step(
                    dtSec = dtSec,
                    mode = latestMode,
                    expression = latestExpression,
                    prosody = prosody,
                    userMicLevel = latestUserMicLevel,
                )
            }
        }
    }

    JarvisAvatarCanvas(
        frame = frame,
        crop = crop,
        modifier = modifier,
    )
}

@Composable
internal fun JarvisAvatarCanvas(
    frame: AvatarFrame,
    crop: AvatarCrop = AvatarCrop.BUST_CHAT,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val layerPaint = remember { Paint() }
    val bustFadeBg = MaterialTheme.colorScheme.background

    Canvas(modifier = modifier) {
        val scaleFactor = if (crop == AvatarCrop.BUST_CHAT) {
            min(size.height / 428f, size.width / 468f)
        } else {
            min(size.width / 512f, size.height / 680f)
        }
        val dx = size.width * 0.5f - 256f * scaleFactor
        val dy = if (crop == AvatarCrop.BUST_CHAT) {
            (size.height - 428f * scaleFactor) * 0.5f - 34f * scaleFactor
        } else {
            (size.height - 680f * scaleFactor) * 0.5f
        }

        // Clip only the bottom edge in BUST_CHAT so waving/pointing hands are never clipped horizontally.
        clipRect(
            left = -size.width,
            top = -size.height,
            right = size.width * 2f,
            bottom = size.height,
        ) {
            withTransform({
                translate(left = dx, top = dy)
                scale(scaleX = scaleFactor, scaleY = scaleFactor, pivot = Offset.Zero)
            }) {
                drawAvatarScene(
                    frame = frame,
                    crop = crop,
                    colors = colors,
                    layerPaint = layerPaint,
                )
            }

            // Soft bottom fade in bust framing — starts below relaxed fingertips so hands stay crisp.
            if (crop == AvatarCrop.BUST_CHAT) {
                val fadeTop = size.height * 0.855f
                drawRect(
                    brush = Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Transparent,
                            0.60f to bustFadeBg.copy(alpha = 0.78f),
                            1.0f to bustFadeBg,
                        ),
                        startY = fadeTop,
                        endY = size.height,
                    ),
                    topLeft = Offset(-size.width, fadeTop),
                    size = Size(size.width * 3f, size.height - fadeTop),
                )
            }
        }
    }
}

private fun DrawScope.drawAvatarScene(
    frame: AvatarFrame,
    crop: AvatarCrop,
    colors: JarvisColors,
    layerPaint: Paint,
) {
    // 0. Ground radial contact shadow (full-body framing only).
    if (crop == AvatarCrop.FULL_BODY) {
        drawGroundContactShadow(colors = colors)
    }

    // 1. Legs & Pelvis with grounded breathing micro-squash anchored at feet (256, 618).
    withTransform({
        scale(scaleX = 1f, scaleY = frame.legBreathScaleY, pivot = Offset(256f, 618f))
    }) {
        drawVectorLegsAndPelvis(frame = frame, colors = colors)
    }

    // 2. Upper body hierarchy (torso bob + lean around torso pivot 256, 366).
    withTransform({
        translate(left = 0f, top = frame.torsoBobY)
        rotate(degrees = frame.torsoLeanRad * RAD_TO_DEG, pivot = Offset(256f, 366f))
    }) {
        val shrugR = -5.5f * max(0f, sin(-frame.armRU)) + frame.prosodyShrugY
        val shrugL = -5.5f * max(0f, sin(frame.armLU)) + frame.prosodyShrugY

        // 2a. Far arm (viewer's right when torso faces slightly right) drawn behind torso edge.
        drawConnectedVectorArm(
            isLeft = false,
            shoulderPivot = Offset(324f, 258f),
            shrugY = shrugR,
            upperAngleRad = frame.armRU,
            forearmAngleRad = frame.armRF,
            wristAngleRad = frame.wristR,
            handMorph = frame.pointHandMorph,
            colors = colors,
        )

        // 2b. Torso + ribbed mechanical neck + slate collar + chest orbit atom badge.
        drawVectorTorsoAndNeck(frame = frame, colors = colors)

        // 2c. Near arm (viewer's left) drawn in front of torso edge.
        drawConnectedVectorArm(
            isLeft = true,
            shoulderPivot = Offset(188f, 258f),
            shrugY = shrugL,
            upperAngleRad = frame.armLU,
            forearmAngleRad = frame.armLF,
            wristAngleRad = frame.wristL,
            handMorph = frame.waveHandMorph,
            colors = colors,
        )

        // 2d. 2.5D Head + depth-sorted earcups + curved headband + dark visor + LED eyes/mouth.
        withTransform({
            translate(left = 0f, top = frame.headBobY)
            rotate(degrees = frame.headTiltRad * RAD_TO_DEG, pivot = Offset(256f, 214f))
        }) {
            drawVectorHead(frame = frame, colors = colors, layerPaint = layerPaint)
        }
    }
}
