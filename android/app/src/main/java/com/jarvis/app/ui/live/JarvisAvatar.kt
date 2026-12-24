package com.jarvis.app.ui.live

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalContext
import com.jarvis.app.data.live.PcmProsodyAnalyzer
import com.jarvis.app.data.live.ProsodySnapshot
import com.jarvis.app.ui.theme.JarvisColors
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private const val RAD_TO_DEG = (180.0 / PI).toFloat()

internal data class AvatarPartBitmaps(
    val head: ImageBitmap,
    val torso: ImageBitmap,
    val legsPelvis: ImageBitmap,
    val shoulderLeft: ImageBitmap,
    val armLeftUpper: ImageBitmap,
    val armLeftForearm: ImageBitmap,
    val handLeftRelaxed: ImageBitmap,
    val handWaveFront: ImageBitmap,
    val shoulderRight: ImageBitmap,
    val armRightUpper: ImageBitmap,
    val armRightForearm: ImageBitmap,
    val handRightRelaxed: ImageBitmap,
    val handPointRight: ImageBitmap,
)

internal fun loadAvatarPartsSync(context: Context): AvatarPartBitmaps? {
    fun load(name: String): ImageBitmap? = runCatching {
        context.assets.open("avatar/$name.png").use { stream ->
            BitmapFactory.decodeStream(stream)?.asImageBitmap()
        }
    }.getOrNull()

    val head = load("head") ?: return null
    val torso = load("torso") ?: return null
    val legsPelvis = load("legs_pelvis") ?: return null
    val shoulderLeft = load("shoulder_left") ?: return null
    val armLeftUpper = load("arm_left_upper") ?: return null
    val armLeftForearm = load("arm_left_forearm") ?: return null
    val handLeftRelaxed = load("hand_left_relaxed") ?: return null
    val handWaveFront = load("hand_wave_front") ?: return null
    val shoulderRight = load("shoulder_right") ?: return null
    val armRightUpper = load("arm_right_upper") ?: return null
    val armRightForearm = load("arm_right_forearm") ?: return null
    val handRightRelaxed = load("hand_right_relaxed") ?: return null
    val handPointRight = load("hand_point_right") ?: return null

    return AvatarPartBitmaps(
        head = head,
        torso = torso,
        legsPelvis = legsPelvis,
        shoulderLeft = shoulderLeft,
        armLeftUpper = armLeftUpper,
        armLeftForearm = armLeftForearm,
        handLeftRelaxed = handLeftRelaxed,
        handWaveFront = handWaveFront,
        shoulderRight = shoulderRight,
        armRightUpper = armRightUpper,
        armRightForearm = armRightForearm,
        handRightRelaxed = handRightRelaxed,
        handPointRight = handPointRight,
    )
}

private suspend fun loadAvatarParts(context: Context): AvatarPartBitmaps? =
    withContext(Dispatchers.IO) { loadAvatarPartsSync(context) }

/**
 * Native 60/120 Hz Jetpack Compose Jarvis speaking avatar (`avatar/contract.json` v2.1.0).
 *
 * Loads the 13 modular 2× Retina PNGs from `assets/avatar/` and animates them via [AvatarEngine]
 * driven by live [PcmProsodyAnalyzer] speech features, [mode], [expression], and [gestureTrigger].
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
    preloadedParts: AvatarPartBitmaps? = null,
) {
    val context = LocalContext.current
    val colors = LocalJarvisColors.current

    val loadedParts by produceState<AvatarPartBitmaps?>(initialValue = preloadedParts, context, preloadedParts) {
        if (preloadedParts == null) {
            value = loadAvatarParts(context)
        } else {
            value = preloadedParts
        }
    }
    val parts = preloadedParts ?: loadedParts

    // Reused layer paint for clean BlendMode.DstOut eye expression carving.
    val layerPaint = remember { Paint() }
    val bustFadeBg = MaterialTheme.colorScheme.background

    Canvas(modifier = modifier) {
        val bitmaps = parts ?: return@Canvas
        val scaleFactor = if (crop == AvatarCrop.BUST_CHAT) {
            min(size.height / 432f, size.width / 470f)
        } else {
            min(size.width / 512f, size.height / 680f)
        }
        val dx = size.width * 0.5f - 256f * scaleFactor
        val dy = if (crop == AvatarCrop.BUST_CHAT) {
            (size.height - 432f * scaleFactor) * 0.5f - 36f * scaleFactor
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
                    parts = bitmaps,
                    frame = frame,
                    crop = crop,
                    colors = colors,
                    layerPaint = layerPaint,
                )
            }

            // Soft bottom fade in bust framing so the waist/hips blend cleanly into the screen ground.
            if (crop == AvatarCrop.BUST_CHAT) {
                val fadeTop = size.height * 0.84f
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.Transparent, bustFadeBg),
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
    parts: AvatarPartBitmaps,
    frame: AvatarFrame,
    crop: AvatarCrop,
    colors: JarvisColors,
    layerPaint: Paint,
) {
    // 0. Ground radial shadow (full-body framing only).
    if (crop == AvatarCrop.FULL_BODY) {
        withTransform({
            translate(left = 262f, top = 626f)
            scale(scaleX = 1f, scaleY = 0.14f, pivot = Offset.Zero)
        }) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(colors.avatarGroundShadow, Color.Transparent),
                    center = Offset.Zero,
                    radius = 108f,
                ),
                radius = 108f,
                center = Offset.Zero,
            )
        }
    }

    // 1. Legs & Pelvis with grounded breathing micro-squash anchored at feet (256, 626).
    withTransform({
        scale(scaleX = 1f, scaleY = frame.legBreathScaleY, pivot = Offset(256f, 626f))
    }) {
        drawPart(parts.legsPelvis, 178.5f, 352.0f)
    }

    // 2. Upper body hierarchy (torso bob + lean around torso pivot 256, 368).
    withTransform({
        translate(left = 0f, top = frame.torsoBobY)
        rotate(degrees = frame.torsoLeanRad * RAD_TO_DEG, pivot = Offset(256f, 368f))
    }) {
        // 2a. Right arm (viewer's right) + concentric shoulder socket, metallic elbow & wrist.
        val shrugR = -5.5f * max(0f, sin(-frame.armRU)) + frame.prosodyShrugY
        translate(left = 0f, top = shrugR) {
            drawBallJoint(332f, 266f, 10.5f, highlight = false, colors = colors)
            rotate(degrees = frame.armRU * RAD_TO_DEG, pivot = Offset(332f, 266f)) {
                drawPart(parts.armRightUpper, 316.0f, 254.0f)
                drawBallJoint(346f, 330f, 10.6f, highlight = true, colors = colors)
                rotate(degrees = frame.armRF * RAD_TO_DEG, pivot = Offset(346f, 330f)) {
                    drawPart(parts.armRightForearm, 326.0f, 315.0f)
                    if (!frame.showPointHand) {
                        drawBallJoint(374f, 386f, 6.2f, highlight = true, colors = colors)
                    }
                    rotate(degrees = frame.wristR * RAD_TO_DEG, pivot = Offset(374f, 386f)) {
                        if (frame.showPointHand) {
                            drawAnchoredHand(
                                image = parts.handPointRight,
                                wx = 374f,
                                wy = 386f,
                                ox = 0.14f,
                                oy = 0.50f,
                                rotDeg = 90f,
                                scaleMul = 1.08f,
                            )
                        } else {
                            drawPart(parts.handRightRelaxed, 354.0f, 375.5f)
                        }
                    }
                }
            }
        }
        translate(left = 0f, top = shrugR) {
            val shRRot = (0.32f * frame.armRU).coerceIn(-0.42f, 0.42f)
            rotate(degrees = shRRot * RAD_TO_DEG, pivot = Offset(332f, 266f)) {
                drawPart(parts.shoulderRight, 314.0f, 228.5f)
            }
        }

        // 2b. Torso + chest atom heartbeat glow.
        drawPart(parts.torso, 177.0f, 194.0f)
        drawChestAtomGlow(frame, colors)

        // 2c. Left arm (viewer's left) + concentric shoulder socket, metallic elbow & wrist.
        // Tucked +12px inward so shoulder_left sits flush against the torso symmetrically with shoulder_right.
        val leftArmDx = 12.0f
        val shrugL = -5.5f * max(0f, sin(frame.armLU)) + frame.prosodyShrugY
        translate(left = leftArmDx, top = shrugL) {
            drawBallJoint(176f, 266f, 10.5f, highlight = false, colors = colors)
            rotate(degrees = frame.armLU * RAD_TO_DEG, pivot = Offset(176f, 266f)) {
                drawPart(parts.armLeftUpper, 129.5f, 255.0f)
                drawBallJoint(148f, 330f, 10.6f, highlight = true, colors = colors)
                rotate(degrees = frame.armLF * RAD_TO_DEG, pivot = Offset(148f, 330f)) {
                    drawPart(parts.armLeftForearm, 117.0f, 314.0f)
                    if (!frame.showWaveHand) {
                        drawBallJoint(135f, 390f, 6.2f, highlight = true, colors = colors)
                    }
                    rotate(degrees = frame.wristL * RAD_TO_DEG, pivot = Offset(135f, 390f)) {
                        if (frame.showWaveHand) {
                            drawAnchoredHand(
                                image = parts.handWaveFront,
                                wx = 135f,
                                wy = 390f,
                                ox = 0.46f,
                                oy = 0.86f,
                                rotDeg = 180f,
                                scaleMul = 1.0f,
                            )
                        } else {
                            drawPart(parts.handLeftRelaxed, 108.0f, 384.5f)
                        }
                    }
                }
            }
        }
        translate(left = leftArmDx, top = shrugL) {
            val shLRot = (0.32f * frame.armLU).coerceIn(-0.42f, 0.42f)
            rotate(degrees = shLRot * RAD_TO_DEG, pivot = Offset(176f, 266f)) {
                drawPart(parts.shoulderLeft, 151.5f, 226.0f)
            }
        }

        // 2d. Head + dynamic visor face (sheen, ear-disk glow, LED eyes with DstOut masks, LED mouth).
        withTransform({
            translate(left = 0f, top = frame.headBobY)
            rotate(degrees = frame.headTiltRad * RAD_TO_DEG, pivot = Offset(256f, 214f))
        }) {
            drawPart(parts.head, 177.5f, 72.5f)
            drawFace(frame = frame, colors = colors, layerPaint = layerPaint)
        }
    }
}

private fun DrawScope.drawPart(image: ImageBitmap, x: Float, y: Float) {
    withTransform({
        translate(left = x, top = y)
        scale(scaleX = 0.5f, scaleY = 0.5f, pivot = Offset.Zero)
    }) {
        drawImage(image = image, filterQuality = FilterQuality.High)
    }
}

private fun DrawScope.drawAnchoredHand(
    image: ImageBitmap,
    wx: Float,
    wy: Float,
    ox: Float,
    oy: Float,
    rotDeg: Float,
    scaleMul: Float,
) {
    val w = image.width * 0.5f * scaleMul
    val h = image.height * 0.5f * scaleMul
    withTransform({
        translate(left = wx, top = wy)
        rotate(degrees = rotDeg, pivot = Offset.Zero)
        translate(left = -w * ox, top = -h * oy)
        scale(scaleX = 0.5f * scaleMul, scaleY = 0.5f * scaleMul, pivot = Offset.Zero)
    }) {
        drawImage(image = image, filterQuality = FilterQuality.High)
    }
}

private fun DrawScope.drawBallJoint(
    x: Float,
    y: Float,
    radius: Float,
    highlight: Boolean,
    colors: JarvisColors,
) {
    val center = Offset(x, y)
    drawCircle(color = colors.avatarJointOuter, radius = radius, center = center)
    drawCircle(color = colors.avatarJointInner, radius = max(1f, radius - 1.8f), center = center)
    if (highlight) {
        drawCircle(
            color = colors.avatarJointHighlight.copy(alpha = 0.22f),
            radius = radius * 0.34f,
            center = Offset(x - radius * 0.24f, y - radius * 0.24f),
        )
    }
}

private fun DrawScope.drawChestAtomGlow(frame: AvatarFrame, colors: JarvisColors) {
    val center = Offset(304.4f, 262.2f)
    when {
        frame.mode == AvatarMode.THINKING -> {
            val pulse = 0.5f + 0.5f * sin(frame.timeSec * 5.2f)
            val outerR = 14f + 4.5f * pulse
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.avatarChestPulse.copy(alpha = 0.65f + 0.30f * pulse),
                        colors.avatarChestPulse.copy(alpha = 0.22f + 0.15f * pulse),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = outerR,
                ),
                radius = outerR,
                center = center,
            )
            drawCircle(
                color = colors.avatarChestCore.copy(alpha = 0.55f + 0.45f * pulse),
                radius = 4.0f + 1.2f * pulse,
                center = center,
            )
        }
        frame.mode == AvatarMode.LISTENING -> {
            val pulse = 0.5f + 0.5f * sin(frame.timeSec * 2.6f)
            val outerR = 11.5f + 2.5f * pulse
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.avatarEarGlow.copy(alpha = 0.36f + 0.30f * pulse),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = outerR,
                ),
                radius = outerR,
                center = center,
            )
        }
        frame.happyW > 0.35f -> {
            val outerR = 11.5f * frame.happyW
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.avatarAmberGlow.copy(alpha = 0.42f * frame.happyW),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = outerR,
                ),
                radius = outerR,
                center = center,
            )
        }
    }
}

private fun DrawScope.drawFace(
    frame: AvatarFrame,
    colors: JarvisColors,
    layerPaint: Paint,
) {
    val o = frame.mouthOpen.coerceIn(0f, 1f)
    val wFactor = frame.mouthWide.coerceIn(0f, 1f)
    val mouthVis = AvatarEngine.smoothstep(0.015f, 0.14f, o)
    val liftW = max(mouthVis, frame.speakingW.coerceIn(0f, 1f))
    val eyeLift = -5.2f * liftW
    val glowBoost = (1.0f + 0.14f * frame.happyW + 0.26f * frame.surprisedW - 0.16f * frame.empatheticW)
        .coerceIn(0.78f, 1.30f)

    // Mood-scaled warm amber LED tone derived strictly from theme tokens.
    val brightFraction = ((glowBoost - 0.90f) / 0.65f).coerceIn(0f, 0.45f)
    val eyeColor = lerp(colors.avatarAmber, colors.avatarAmberBright, brightFraction)

    // 1. Subtle diagonal matte-glass visor sheen clipped cleanly inside the rounded visor.
    val visorClip = Path().apply {
        addRoundRect(
            RoundRect(
                left = 229.5f,
                top = 134.5f,
                right = 229.5f + 90.0f,
                bottom = 134.5f + 51.0f,
                cornerRadius = CornerRadius(18.5f, 18.5f),
            ),
        )
    }
    clipPath(visorClip) {
        val sheenPath = Path().apply {
            moveTo(238f, 134f)
            lineTo(264f, 134f)
            lineTo(242f, 186f)
            lineTo(229f, 186f)
            close()
        }
        drawPath(
            path = sheenPath,
            brush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.0f to colors.avatarVisorSheen.copy(alpha = 0f),
                    0.45f to colors.avatarVisorSheen.copy(alpha = 0.055f),
                    1.0f to colors.avatarVisorSheen.copy(alpha = 0f),
                ),
                start = Offset(229f, 134f),
                end = Offset(266f, 186f),
            ),
        )
    }

    // 2. Subtle terracotta ear-disk pulse (synced to speech energy / listening breath).
    if (frame.earGlow > 0.02f) {
        val g = frame.earGlow.coerceIn(0f, 1f)
        rotate(degrees = -0.10f * RAD_TO_DEG, pivot = Offset(189.9f, 159.6f)) {
            drawOval(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.avatarEarGlow.copy(alpha = g * 0.62f),
                        Color.Transparent,
                    ),
                    center = Offset(189.9f, 159.6f),
                    radius = 15f,
                ),
                topLeft = Offset(189.9f - 9f, 159.6f - 15.5f),
                size = Size(18f, 31f),
            )
            drawOval(
                color = colors.avatarEarGlow.copy(alpha = g * 0.45f),
                topLeft = Offset(189.9f - 4.4f, 159.6f - 10.6f),
                size = Size(8.8f, 21.2f),
            )
        }
    }

    // 3. Glowing amber LED eyes with clean BlendMode.DstOut expression masks.
    val leftCx = 255.2f + frame.eyeOx
    val leftCy = 160.4f + eyeLift + frame.eyeOy - 1.5f * frame.curiousW
    val leftBw = 14.6f * (1f + 0.08f * frame.curiousW)
    val leftBh = 25.8f * (1f + 0.06f * frame.curiousW)

    val rightCx = 301.2f + frame.eyeOx
    val rightCy = 159.4f + eyeLift + frame.eyeOy + 1.0f * frame.curiousW
    val rightBw = 12.7f * (1f - 0.04f * frame.curiousW)
    val rightBh = 24.6f * (1f - 0.12f * frame.curiousW)

    // Soft warm LED bloom halos behind each eye (GPU-native radial gradient).
    val haloAlpha = (0.32f * glowBoost).coerceAtMost(0.48f)
    val haloRadius = 21f * glowBoost
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(colors.avatarAmberGlow.copy(alpha = haloAlpha), Color.Transparent),
            center = Offset(leftCx, leftCy),
            radius = haloRadius,
        ),
        radius = haloRadius,
        center = Offset(leftCx, leftCy),
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(colors.avatarAmberGlow.copy(alpha = haloAlpha), Color.Transparent),
            center = Offset(rightCx, rightCy),
            radius = haloRadius,
        ),
        radius = haloRadius,
        center = Offset(rightCx, rightCy),
    )

    // Offscreen layer for DstOut carving so expression eyelids never paint dark artifacts.
    val eyeLayerBounds = Rect(215f, 115f, 340f, 205f)
    drawIntoCanvas { canvas ->
        canvas.saveLayer(eyeLayerBounds, layerPaint)
        drawSingleEye(leftCx, leftCy, leftBw, leftBh, isLeft = true, frame = frame, eyeColor = eyeColor)
        drawSingleEye(rightCx, rightCy, rightBw, rightBh, isLeft = false, frame = frame, eyeColor = eyeColor)
        canvas.restore()
    }

    // 4. Expression-aware zero-ghost LED mouth (also shows rounded 'O' on Surprised).
    val effO = max(o, 0.42f * frame.surprisedW)
    val effVis = max(mouthVis, AvatarEngine.smoothstep(0.15f, 0.55f, frame.surprisedW))
    if (effVis > 0.01f) {
        val mx = 278.5f + frame.eyeOx * 0.85f
        val my = 175.5f + frame.eyeOy * 0.55f
        val mAlpha = max(
            AvatarEngine.smoothstep(0.01f, 0.055f, o),
            AvatarEngine.smoothstep(0.15f, 0.45f, frame.surprisedW),
        ).coerceIn(0f, 1f)
        val baseHw = 10.6f + 1.4f * frame.happyW - 0.8f * frame.focusedW - 1.0f * frame.empatheticW +
            ((8.8f + 5.8f * wFactor) - 10.6f) * min(1f, effO * 1.4f)
        val hw = baseHw * (1f - 0.16f * frame.curiousW - 0.30f * frame.surprisedW) * (0.25f + 0.75f * effVis)
        val maxDrop = 9.6f - 3.0f * wFactor - 1.4f * frame.focusedW - 1.0f * frame.empatheticW +
            1.0f * frame.curiousW + 2.8f * frame.surprisedW
        val curveBias = 2.4f + 2.2f * frame.happyW - 2.6f * frame.focusedW -
            0.8f * frame.curiousW - 0.9f * frame.empatheticW - 1.2f * frame.surprisedW
        val topY = my - (0.6f + 1.5f * effO + 0.9f * frame.happyW - 0.9f * frame.focusedW + 0.6f * frame.surprisedW)
        val topCtrlY = my + curveBias * (1f - effO) - 0.5f * effO
        val botCtrlY = my + max(0f, curveBias) + maxDrop * effO * effVis

        // Subtle warm LED bloom behind the mouth.
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    colors.avatarAmberGlow.copy(alpha = (0.28f * glowBoost * mAlpha).coerceAtMost(0.45f)),
                    Color.Transparent,
                ),
                center = Offset(mx, my + 1.5f),
                radius = max(14f, hw * 1.8f),
            ),
            radius = max(14f, hw * 1.8f),
            center = Offset(mx, my + 1.5f),
        )

        val mouthPath = Path().apply {
            moveTo(mx - hw, topY)
            quadraticTo(mx, topCtrlY, mx + hw, topY)
            quadraticTo(mx, botCtrlY, mx - hw, topY)
            close()
        }
        drawPath(
            path = mouthPath,
            color = eyeColor.copy(alpha = mAlpha),
        )
        drawPath(
            path = mouthPath,
            color = eyeColor.copy(alpha = mAlpha),
            style = Stroke(
                width = 1.6f + 1.8f * effVis,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}

private fun DrawScope.drawSingleEye(
    cx: Float,
    cy: Float,
    bw: Float,
    bh: Float,
    isLeft: Boolean,
    frame: AvatarFrame,
    eyeColor: Color,
) {
    val w = bw * frame.eyeSx * (1f + 0.11f * frame.surprisedW)
    val h = max(2.4f, bh * frame.eyeSy * (1f - 0.14f * frame.focusedW - 0.06f * frame.empatheticW + 0.20f * frame.surprisedW))
    val r = min(w, h) * 0.5f

    drawRoundRect(
        color = eyeColor,
        topLeft = Offset(cx - w * 0.5f, cy - h * 0.5f),
        size = Size(w, h),
        cornerRadius = CornerRadius(r, r),
    )

    if (frame.eyeSy <= 0.35f) return

    if (frame.unsureW > 0.05f) {
        val lid = h * 0.22f * frame.unsureW
        drawRect(
            color = eyeColor,
            topLeft = Offset(cx - w * 0.65f, cy - h * 0.55f),
            size = Size(w * 1.3f, h * 0.05f + lid),
            blendMode = BlendMode.DstOut,
        )
    }

    // Carve Happy ^ ^, Focused \ /, and Empathetic / \ masks transparently using DstOut.
    if (frame.happyW > 0.05f) {
        val rx = w * 0.72f
        val ry = 7.4f * frame.happyW
        val ey = cy + h * 0.62f - 4.2f * frame.happyW
        drawOval(
            color = eyeColor,
            topLeft = Offset(cx - rx, ey - ry),
            size = Size(rx * 2f, ry * 2f),
            blendMode = BlendMode.DstOut,
        )
    }
    if (frame.focusedW > 0.05f) {
        val topY = cy - h * 0.55f - 3.0f
        val outerDrop = 2.8f * frame.focusedW
        val innerDrop = 6.8f * frame.focusedW
        val lx = cx - w * 0.65f
        val rx = cx + w * 0.65f
        val yL = cy - h * 0.55f + if (isLeft) outerDrop else innerDrop
        val yR = cy - h * 0.55f + if (isLeft) innerDrop else outerDrop
        val mask = Path().apply {
            moveTo(lx, topY)
            lineTo(rx, topY)
            lineTo(rx, yR)
            lineTo(lx, yL)
            close()
        }
        drawPath(path = mask, color = eyeColor, blendMode = BlendMode.DstOut)
    }
    if (frame.empatheticW > 0.05f) {
        val topY = cy - h * 0.55f - 3.0f
        val outerDrop = 7.2f * frame.empatheticW
        val innerDrop = 1.8f * frame.empatheticW
        val lx = cx - w * 0.65f
        val rx = cx + w * 0.65f
        val yL = cy - h * 0.55f + if (isLeft) outerDrop else innerDrop
        val yR = cy - h * 0.55f + if (isLeft) innerDrop else outerDrop
        val mask = Path().apply {
            moveTo(lx, topY)
            lineTo(rx, topY)
            lineTo(rx, yR)
            lineTo(lx, yL)
            close()
        }
        drawPath(path = mask, color = eyeColor, blendMode = BlendMode.DstOut)
    }
}
