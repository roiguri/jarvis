package com.jarvis.app.ui.live

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import com.jarvis.app.ui.theme.JarvisColors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Draws Jarvis's 2.5D spherical helmet, depth-sorted earcups, curved slate-blue headband,
 * dark curved visor with matte-glass sheen, glowing golden LED eyes, and LED mouth.
 */
internal fun DrawScope.drawVectorHead(
    frame: AvatarFrame,
    colors: JarvisColors,
    layerPaint: Paint,
) {
    val yaw = frame.headYaw.coerceIn(-1f, 1f)
    val pitch = frame.headPitch.coerceIn(-0.8f, 0.8f)
    val cx = 256f
    val cy = 148f
    val rx = 69f
    val ry = 67f

    // Depth-sort earcups: far earcup tucks behind the helmet sphere, near earcup sits in front.
    val leftIsNear = yaw >= 0f
    if (leftIsNear) {
        drawEarcup(
            isLeft = false,
            isNear = false,
            cx = cx,
            cy = cy,
            rx = rx,
            yaw = yaw,
            pitch = pitch,
            earGlow = frame.earGlow,
            colors = colors,
        )
    } else {
        drawEarcup(
            isLeft = true,
            isNear = false,
            cx = cx,
            cy = cy,
            rx = rx,
            yaw = yaw,
            pitch = pitch,
            earGlow = frame.earGlow,
            colors = colors,
        )
    }

    // Main spherical helmet dome path (slightly flattened friendly chin curve).
    val helmetPath = Path().apply {
        moveTo(cx - rx, cy + 2f)
        cubicTo(
            cx - rx,
            cy - ry * 1.06f,
            cx + rx,
            cy - ry * 1.06f,
            cx + rx,
            cy + 2f,
        )
        cubicTo(
            cx + rx,
            cy + ry * 0.96f,
            cx + rx * 0.52f,
            cy + ry * 1.02f,
            cx,
            cy + ry * 1.02f,
        )
        cubicTo(
            cx - rx * 0.52f,
            cy + ry * 1.02f,
            cx - rx,
            cy + ry * 0.96f,
            cx - rx,
            cy + 2f,
        )
        close()
    }

    // 1. Helmet base warm cream radial/linear shading + soft cel-shadow on the left/lower side.
    drawPath(
        path = helmetPath,
        brush = Brush.radialGradient(
            colorStops = arrayOf(
                0.0f to colors.avatarArmorHighlight,
                0.58f to colors.avatarArmorBase,
                1.0f to colors.avatarArmorShadow,
            ),
            center = Offset(cx + 16f + yaw * 8f, cy - 18f + pitch * 5f),
            radius = rx * 1.38f,
        ),
    )

    clipPath(helmetPath) {
        // Warm cel-shaded shadow crescent on the left/back side (matches jarvis_fullbody_ref.png).
        val shadeShift = yaw * 12f
        val leftShadePath = Path().apply {
            moveTo(cx - rx - 8f, cy - ry - 8f)
            lineTo(cx - 26f + shadeShift, cy - ry - 8f)
            cubicTo(
                cx - 46f + shadeShift,
                cy - 10f,
                cx - 44f + shadeShift,
                cy + 36f,
                cx - 10f + shadeShift,
                cy + ry + 10f,
            )
            lineTo(cx - rx - 8f, cy + ry + 10f)
            close()
        }
        drawPath(path = leftShadePath, color = colors.avatarArmorShadow.copy(alpha = 0.62f))

        // Subtle warm underside chin shadow.
        val chinShadePath = Path().apply {
            moveTo(cx - rx, cy + ry - 12f)
            quadraticTo(cx, cy + ry + 6f, cx + rx, cy + ry - 14f)
            lineTo(cx + rx, cy + ry + 12f)
            lineTo(cx - rx, cy + ry + 12f)
            close()
        }
        drawPath(path = chinShadePath, color = colors.avatarArmorShadow.copy(alpha = 0.45f))

        // Iconic helmet panel seam arcs on upper-left & cheek (from jarvis_fullbody_ref.png).
        val backSeamX = cx - 42f + yaw * 16f
        val crownSeam = Path().apply {
            moveTo(backSeamX - 18f, cy - 36f + pitch * 4f)
            quadraticTo(backSeamX + 4f, cy - 42f + pitch * 4f, backSeamX + 18f, cy - 26f + pitch * 4f)
        }
        drawPath(
            path = crownSeam,
            color = colors.avatarInk,
            style = Stroke(width = DETAIL_INK_W, cap = StrokeCap.Round),
        )
        val cheekSeam = Path().apply {
            moveTo(cx - 48f + yaw * 14f, cy + 16f + pitch * 3f)
            cubicTo(
                cx - 46f + yaw * 14f,
                cy + 40f,
                cx - 32f + yaw * 14f,
                cy + 58f,
                cx - 16f + yaw * 14f,
                cy + ry + 8f,
            )
        }
        drawPath(
            path = cheekSeam,
            color = colors.avatarInk,
            style = Stroke(width = DETAIL_INK_W * 0.9f, cap = StrokeCap.Round),
        )

        // 2. Curved 2.5D slate-blue headband wrapping across the helmet sphere.
        val bandShiftX = yaw * 14f
        val bandShiftY = pitch * 9f
        val bandTopY = cy - 41f + bandShiftY
        val bandBotY = cy - 18f + bandShiftY
        val headbandPath = Path().apply {
            moveTo(cx - rx - 6f, cy + 4f + bandShiftY * 0.4f)
            cubicTo(
                cx - rx * 0.78f + bandShiftX * 0.4f,
                bandTopY - 4f,
                cx + rx * 0.78f + bandShiftX * 0.4f,
                bandTopY - 4f,
                cx + rx + 6f,
                cy - 2f + bandShiftY * 0.4f,
            )
            lineTo(cx + rx + 6f, cy + 14f + bandShiftY * 0.4f)
            cubicTo(
                cx + rx * 0.68f + bandShiftX * 0.5f,
                bandBotY - 2f,
                cx - rx * 0.68f + bandShiftX * 0.5f,
                bandBotY - 2f,
                cx - rx - 6f,
                cy + 22f + bandShiftY * 0.4f,
            )
            close()
        }
        drawPath(
            path = headbandPath,
            brush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.0f to colors.avatarSlateShadow,
                    0.28f to colors.avatarSlateBase,
                    0.65f to colors.avatarSlateHighlight,
                    1.0f to colors.avatarSlateBase,
                ),
                start = Offset(cx - rx, cy - 30f),
                end = Offset(cx + rx, cy - 24f),
            ),
        )
        // Subtle specular highlight band clipped strictly inside the headband.
        clipPath(headbandPath) {
            val bandHighlight = Path().apply {
                moveTo(cx - 34f + bandShiftX * 0.6f, bandTopY + 9f)
                quadraticTo(
                    cx + 8f + bandShiftX * 0.6f,
                    bandTopY + 1f,
                    cx + 46f + bandShiftX * 0.6f,
                    bandTopY + 11f,
                )
            }
            drawPath(
                path = bandHighlight,
                color = colors.avatarSlateHighlight.copy(alpha = 0.72f),
                style = Stroke(width = 4.6f, cap = StrokeCap.Round),
            )
        }
        // Headband warm ink edges.
        drawPath(
            path = headbandPath,
            color = colors.avatarInk,
            style = Stroke(width = INK_W * 0.92f, join = StrokeJoin.Round),
        )
    }

    // Helmet crisp outer ink outline.
    drawPath(
        path = helmetPath,
        color = colors.avatarInk,
        style = Stroke(width = INK_W, join = StrokeJoin.Round),
    )

    // 3. 2.5D curved visor + dynamic amber LED eyes & mouth.
    drawVectorVisorFace(
        cx = cx,
        cy = cy,
        yaw = yaw,
        pitch = pitch,
        frame = frame,
        colors = colors,
        layerPaint = layerPaint,
    )

    // 4. Near earcup drawn IN FRONT of helmet & headband end.
    if (leftIsNear) {
        drawEarcup(
            isLeft = true,
            isNear = true,
            cx = cx,
            cy = cy,
            rx = rx,
            yaw = yaw,
            pitch = pitch,
            earGlow = frame.earGlow,
            colors = colors,
        )
    } else {
        drawEarcup(
            isLeft = false,
            isNear = true,
            cx = cx,
            cy = cy,
            rx = rx,
            yaw = yaw,
            pitch = pitch,
            earGlow = frame.earGlow,
            colors = colors,
        )
    }
}

private fun DrawScope.drawEarcup(
    isLeft: Boolean,
    isNear: Boolean,
    cx: Float,
    cy: Float,
    rx: Float,
    yaw: Float,
    pitch: Float,
    earGlow: Float,
    colors: JarvisColors,
) {
    val side = if (isLeft) -1f else 1f
    val absYaw = abs(yaw)
    val ex = if (isNear) {
        cx + side * (rx - 5f) + yaw * 11f
    } else {
        cx + side * (rx - 6f - absYaw * 5.5f)
    }
    val ey = cy + 6f + pitch * 3f
    val cupW = if (isNear) 28f + absYaw * 5f else max(13f, 20f - absYaw * 7f)
    val cupH = if (isNear) 48f else 42f
    val tiltDeg = side * 7f

    rotate(degrees = tiltDeg, pivot = Offset(ex, ey)) {
        // Outer slate-blue housing.
        drawOval(
            brush = Brush.linearGradient(
                colors = listOf(colors.avatarSlateHighlight, colors.avatarSlateBase, colors.avatarSlateShadow),
                start = Offset(ex - cupW * 0.5f, ey - cupH * 0.5f),
                end = Offset(ex + cupW * 0.5f, ey + cupH * 0.5f),
            ),
            topLeft = Offset(ex - cupW * 0.5f, ey - cupH * 0.5f),
            size = Size(cupW, cupH),
        )
        drawOval(
            color = colors.avatarInk,
            topLeft = Offset(ex - cupW * 0.5f, ey - cupH * 0.5f),
            size = Size(cupW, cupH),
            style = Stroke(width = INK_W * 0.92f),
        )

        if (isNear) {
            // Warm cream inner ring shifted slightly toward the outer face for 3D cylinder thickness.
            val ringCx = ex + side * 3.8f
            val ringW = cupW * 0.70f
            val ringH = cupH * 0.80f
            drawOval(
                color = colors.avatarArmorBase,
                topLeft = Offset(ringCx - ringW * 0.5f, ey - ringH * 0.5f),
                size = Size(ringW, ringH),
            )
            drawOval(
                color = colors.avatarInk,
                topLeft = Offset(ringCx - ringW * 0.5f, ey - ringH * 0.5f),
                size = Size(ringW, ringH),
                style = Stroke(width = DETAIL_INK_W),
            )

            // Terracotta red inner disk.
            val diskW = ringW * 0.54f
            val diskH = ringH * 0.58f
            drawOval(
                brush = Brush.radialGradient(
                    colors = listOf(colors.avatarTerracottaHighlight, colors.avatarTerracotta),
                    center = Offset(ringCx - side * 1.5f, ey - 3f),
                    radius = diskH * 0.7f,
                ),
                topLeft = Offset(ringCx - diskW * 0.5f, ey - diskH * 0.5f),
                size = Size(diskW, diskH),
            )
            drawOval(
                color = colors.avatarInk,
                topLeft = Offset(ringCx - diskW * 0.5f, ey - diskH * 0.5f),
                size = Size(diskW, diskH),
                style = Stroke(width = DETAIL_INK_W * 0.85f),
            )

            // Live terracotta ear-disk pulse (synced to speech energy / listening breath).
            if (earGlow > 0.02f) {
                val g = earGlow.coerceIn(0f, 1f)
                drawOval(
                    brush = Brush.radialGradient(
                        colors = listOf(colors.avatarEarGlow.copy(alpha = g * 0.64f), Color.Transparent),
                        center = Offset(ringCx, ey),
                        radius = 17f,
                    ),
                    topLeft = Offset(ringCx - 11f, ey - 17f),
                    size = Size(22f, 34f),
                )
                drawOval(
                    color = colors.avatarEarGlow.copy(alpha = g * 0.48f),
                    topLeft = Offset(ringCx - diskW * 0.45f, ey - diskH * 0.45f),
                    size = Size(diskW * 0.9f, diskH * 0.9f),
                )
            }
        }
    }
}

private fun DrawScope.drawVectorVisorFace(
    cx: Float,
    cy: Float,
    yaw: Float,
    pitch: Float,
    frame: AvatarFrame,
    colors: JarvisColors,
    layerPaint: Paint,
) {
    // 2.5D visor placement on helmet sphere.
    val visorW = 92f * (1f - 0.09f * abs(yaw))
    val visorH = 50f
    val visorCx = cx + yaw * 24f
    val visorCy = cy + 12f + pitch * 11f
    val visorLeft = visorCx - visorW * 0.5f
    val visorTop = visorCy - visorH * 0.5f
    val visorRect = RoundRect(
        left = visorLeft,
        top = visorTop,
        right = visorLeft + visorW,
        bottom = visorTop + visorH,
        cornerRadius = CornerRadius(19f, 19f),
    )
    val visorPath = Path().apply { addRoundRect(visorRect) }

    // Dark recessed visor glass fill + crisp ink bezel.
    drawPath(
        path = visorPath,
        brush = Brush.verticalGradient(
            colors = listOf(colors.avatarVisorTop, colors.avatarVisorBase),
            startY = visorTop,
            endY = visorTop + visorH,
        ),
    )
    drawPath(
        path = visorPath,
        color = colors.avatarInk,
        style = Stroke(width = DETAIL_INK_W * 1.15f),
    )

    val o = frame.mouthOpen.coerceIn(0f, 1f)
    val wFactor = frame.mouthWide.coerceIn(0f, 1f)
    val mouthVis = AvatarEngine.smoothstep(0.015f, 0.14f, o)
    val liftW = max(mouthVis, frame.speakingW.coerceIn(0f, 1f))
    val eyeLift = -5.0f * liftW
    val glowBoost = (1.0f + 0.14f * frame.happyW + 0.26f * frame.surprisedW - 0.16f * frame.empatheticW)
        .coerceIn(0.78f, 1.30f)

    val brightFraction = ((glowBoost - 0.90f) / 0.65f).coerceIn(0f, 0.45f)
    val eyeColor = lerp(colors.avatarAmber, colors.avatarAmberBright, brightFraction)

    clipPath(visorPath) {
        // Subtle diagonal matte-glass sheen inside the visor.
        val sheenPath = Path().apply {
            moveTo(visorLeft + 8f, visorTop)
            lineTo(visorLeft + 34f, visorTop)
            lineTo(visorLeft + 12f, visorTop + visorH)
            lineTo(visorLeft - 2f, visorTop + visorH)
            close()
        }
        drawPath(
            path = sheenPath,
            brush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.0f to colors.avatarVisorSheen.copy(alpha = 0f),
                    0.45f to colors.avatarVisorSheen.copy(alpha = 0.065f),
                    1.0f to colors.avatarVisorSheen.copy(alpha = 0f),
                ),
                start = Offset(visorLeft, visorTop),
                end = Offset(visorLeft + 36f, visorTop + visorH),
            ),
        )

        // 2.5D foreshortened eye positions & widths inside the curved visor.
        val eyeHalfSpan = 21.5f * (1f - 0.10f * abs(yaw))
        val leftEyeScale = (1f + 0.08f * yaw).coerceIn(0.84f, 1.12f)
        val rightEyeScale = (1f - 0.08f * yaw).coerceIn(0.84f, 1.12f)

        val leftCx = visorCx - eyeHalfSpan + frame.eyeOx * 0.72f
        val leftCy = visorCy - 1.0f + eyeLift + frame.eyeOy * 0.75f - 1.5f * frame.curiousW
        val leftBw = 13.8f * leftEyeScale * (1f + 0.08f * frame.curiousW)
        val leftBh = 24.5f * (1f + 0.06f * frame.curiousW)

        val rightCx = visorCx + eyeHalfSpan + frame.eyeOx * 0.72f
        val rightCy = visorCy - 1.0f + eyeLift + frame.eyeOy * 0.75f + 1.0f * frame.curiousW
        val rightBw = 13.8f * rightEyeScale * (1f - 0.04f * frame.curiousW)
        val rightBh = 24.5f * (1f - 0.12f * frame.curiousW)

        // Warm golden LED bloom halos behind each eye.
        val haloAlpha = (0.34f * glowBoost).coerceAtMost(0.50f)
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
        val eyeLayerBounds = Rect(visorLeft - 12f, visorTop - 12f, visorLeft + visorW + 12f, visorTop + visorH + 12f)
        drawIntoCanvas { canvas ->
            canvas.saveLayer(eyeLayerBounds, layerPaint)
            drawSingleVectorEye(leftCx, leftCy, leftBw, leftBh, isLeft = true, frame = frame, eyeColor = eyeColor)
            drawSingleVectorEye(rightCx, rightCy, rightBw, rightBh, isLeft = false, frame = frame, eyeColor = eyeColor)
            canvas.restore()
        }

        // Expression-aware zero-ghost LED mouth (also shows rounded 'O' on Surprised).
        val effO = max(o, 0.42f * frame.surprisedW)
        val effVis = max(mouthVis, AvatarEngine.smoothstep(0.15f, 0.55f, frame.surprisedW))
        if (effVis > 0.01f) {
            val mx = visorCx + frame.eyeOx * 0.62f
            val my = visorCy + 14.0f + frame.eyeOy * 0.45f
            val mAlpha = max(
                AvatarEngine.smoothstep(0.01f, 0.055f, o),
                AvatarEngine.smoothstep(0.15f, 0.45f, frame.surprisedW),
            ).coerceIn(0f, 1f)
            val baseHw = 10.2f + 1.4f * frame.happyW - 0.8f * frame.focusedW - 1.0f * frame.empatheticW +
                ((8.4f + 5.6f * wFactor) - 10.2f) * min(1f, effO * 1.4f)
            val hw = baseHw * (1f - 0.16f * frame.curiousW - 0.30f * frame.surprisedW) * (0.25f + 0.75f * effVis)
            val maxDrop = 9.2f - 2.8f * wFactor - 1.4f * frame.focusedW - 1.0f * frame.empatheticW +
                1.0f * frame.curiousW + 2.6f * frame.surprisedW
            val curveBias = 2.4f + 2.2f * frame.happyW - 2.6f * frame.focusedW -
                0.8f * frame.curiousW - 0.9f * frame.empatheticW - 1.2f * frame.surprisedW
            val topY = my - (0.6f + 1.5f * effO + 0.9f * frame.happyW - 0.9f * frame.focusedW + 0.6f * frame.surprisedW)
            val topCtrlY = my + curveBias * (1f - effO) - 0.5f * effO
            val botCtrlY = my + max(0f, curveBias) + maxDrop * effO * effVis

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.avatarAmberGlow.copy(alpha = (0.30f * glowBoost * mAlpha).coerceAtMost(0.46f)),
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
            drawPath(path = mouthPath, color = eyeColor.copy(alpha = mAlpha))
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
}

private fun DrawScope.drawSingleVectorEye(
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

    if (frame.happyW > 0.05f) {
        val rx = w * 0.72f
        val ry = 7.2f * frame.happyW
        val ey = cy + h * 0.62f - 4.0f * frame.happyW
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
