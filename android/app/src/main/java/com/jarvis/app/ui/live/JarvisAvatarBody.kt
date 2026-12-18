package com.jarvis.app.ui.live

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import com.jarvis.app.ui.theme.JarvisColors
import kotlin.math.sin

/**
 * Draws Jarvis's grounded contact shadow, pelvis & legs (hips, thighs, slate-blue knee pads,
 * flared shins with ankle rivets, cream/slate-sole shoes), ribbed mechanical neck + slate collar,
 * cel-shaded cream torso with curved rib-plate arch, and 2.5D parallax chest orbit badge.
 */
internal fun DrawScope.drawGroundContactShadow(colors: JarvisColors) {
    withTransform({
        translate(left = 256f, top = 618f)
        scale(scaleX = 1f, scaleY = 0.16f, pivot = Offset.Zero)
    }) {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(colors.avatarGroundShadow, Color.Transparent),
                center = Offset.Zero,
                radius = 104f,
            ),
            radius = 104f,
            center = Offset.Zero,
        )
    }
}

internal fun DrawScope.drawVectorLegsAndPelvis(
    frame: AvatarFrame,
    colors: JarvisColors,
) {
    val yawShift = frame.torsoYaw * 6f

    // Left leg (viewer's left, slightly forward) & right leg (viewer's right, slightly angled right).
    drawSingleLeg(
        isLeft = true,
        hipX = 227f + yawShift * 0.4f,
        hipY = 402f,
        kneeX = 223f + yawShift * 0.2f,
        kneeY = 486f,
        ankleX = 217f,
        ankleY = 582f,
        colors = colors,
    )
    drawSingleLeg(
        isLeft = false,
        hipX = 285f + yawShift * 0.4f,
        hipY = 402f,
        kneeX = 289f + yawShift * 0.2f,
        kneeY = 486f,
        ankleX = 291f,
        ankleY = 580f,
        colors = colors,
    )

    // Pelvis armor block sitting seamlessly over the hip sockets.
    val pelvisPath = Path().apply {
        moveTo(206f + yawShift * 0.4f, 362f)
        quadraticTo(256f + yawShift * 0.4f, 372f, 306f + yawShift * 0.4f, 362f)
        cubicTo(
            312f + yawShift * 0.4f,
            378f,
            310f + yawShift * 0.4f,
            396f,
            298f + yawShift * 0.4f,
            408f,
        )
        quadraticTo(276f + yawShift * 0.4f, 418f, 256f + yawShift * 0.4f, 418f)
        quadraticTo(234f + yawShift * 0.4f, 418f, 214f + yawShift * 0.4f, 408f)
        cubicTo(
            202f + yawShift * 0.4f,
            396f,
            200f + yawShift * 0.4f,
            378f,
            206f + yawShift * 0.4f,
            362f,
        )
        close()
    }
    drawPath(
        path = pelvisPath,
        brush = Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to colors.avatarArmorShadow,
                0.38f to colors.avatarArmorBase,
                0.78f to colors.avatarArmorHighlight,
                1.0f to colors.avatarArmorBase,
            ),
            start = Offset(202f, 368f),
            end = Offset(312f, 412f),
        ),
    )
    clipPath(pelvisPath) {
        // Dark hip-socket crescents along the lower left & right edges (matching jarvis_fullbody_ref.png).
        val leftHipSocket = Path().apply {
            moveTo(202f + yawShift * 0.4f, 384f)
            quadraticTo(234f + yawShift * 0.4f, 386f, 246f + yawShift * 0.4f, 420f)
            lineTo(200f + yawShift * 0.4f, 420f)
            close()
        }
        drawPath(path = leftHipSocket, color = colors.avatarJointOuter)

        val rightHipSocket = Path().apply {
            moveTo(310f + yawShift * 0.4f, 384f)
            quadraticTo(280f + yawShift * 0.4f, 388f, 268f + yawShift * 0.4f, 420f)
            lineTo(314f + yawShift * 0.4f, 420f)
            close()
        }
        drawPath(path = rightHipSocket, color = colors.avatarJointOuter)

        // Subtle warm cel-shadow along bottom center of pelvis.
        drawOval(
            color = colors.avatarArmorShadow.copy(alpha = 0.55f),
            topLeft = Offset(234f + yawShift * 0.4f, 402f),
            size = Size(44f, 18f),
        )
    }
    drawPath(
        path = pelvisPath,
        color = colors.avatarInk,
        style = Stroke(width = INK_W, join = StrokeJoin.Round),
    )
}

private fun DrawScope.drawSingleLeg(
    isLeft: Boolean,
    hipX: Float,
    hipY: Float,
    kneeX: Float,
    kneeY: Float,
    ankleX: Float,
    ankleY: Float,
    colors: JarvisColors,
) {
    // 1. Thigh (tapered rounded tube tucked cleanly inside the pelvis hip socket).
    val thighPath = Path().apply {
        moveTo(hipX - 20f, hipY)
        lineTo(hipX + 20f, hipY)
        cubicTo(hipX + 22f, hipY + 32f, kneeX + 20f, kneeY - 24f, kneeX + 16f, kneeY - 2f)
        lineTo(kneeX - 16f, kneeY - 2f)
        cubicTo(kneeX - 20f, kneeY - 24f, hipX - 22f, hipY + 32f, hipX - 20f, hipY)
        close()
    }
    drawPath(
        path = thighPath,
        brush = Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to colors.avatarArmorShadow,
                0.35f to colors.avatarArmorBase,
                0.76f to colors.avatarArmorHighlight,
                1.0f to colors.avatarArmorBase,
            ),
            start = Offset(hipX - 24f, hipY),
            end = Offset(hipX + 24f, hipY),
        ),
    )
    drawPath(
        path = thighPath,
        color = colors.avatarInk,
        style = Stroke(width = INK_W, join = StrokeJoin.Round),
    )

    // 2. Dark mechanical knee-joint ring behind knee pad.
    drawOval(
        color = colors.avatarJointOuter,
        topLeft = Offset(kneeX - 20f, kneeY - 14f),
        size = Size(40f, 28f),
    )
    drawOval(
        color = colors.avatarJointInner,
        topLeft = Offset(kneeX - 15f, kneeY - 10f),
        size = Size(30f, 20f),
    )

    // 3. Lower shin / greave (gently flared down toward ankle, matching jarvis_fullbody_ref.png).
    val shinPath = Path().apply {
        moveTo(kneeX - 16f, kneeY + 4f)
        lineTo(kneeX + 16f, kneeY + 4f)
        cubicTo(kneeX + 20f, kneeY + 36f, ankleX + 24f, ankleY - 26f, ankleX + 25f, ankleY)
        quadraticTo(ankleX, ankleY + 8f, ankleX - 25f, ankleY)
        cubicTo(ankleX - 24f, ankleY - 26f, kneeX - 20f, kneeY + 36f, kneeX - 16f, kneeY + 4f)
        close()
    }
    drawPath(
        path = shinPath,
        brush = Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to colors.avatarArmorShadow,
                0.36f to colors.avatarArmorBase,
                0.76f to colors.avatarArmorHighlight,
                1.0f to colors.avatarArmorBase,
            ),
            start = Offset(ankleX - 25f, ankleY - 40f),
            end = Offset(ankleX + 25f, ankleY - 40f),
        ),
    )
    drawPath(
        path = shinPath,
        color = colors.avatarInk,
        style = Stroke(width = INK_W, join = StrokeJoin.Round),
    )

    // Small slate-blue ankle pivot rivet dot seated cleanly inside the shin flare.
    val rivetX = if (isLeft) ankleX - 14f else ankleX - 12f
    val rivetY = ankleY - 14f
    drawCircle(color = colors.avatarSlateBase, radius = 4.6f, center = Offset(rivetX, rivetY))
    drawCircle(
        color = colors.avatarInk,
        radius = 4.6f,
        center = Offset(rivetX, rivetY),
        style = Stroke(width = DETAIL_INK_W * 0.78f),
    )

    // 4. Sculpted slate-blue rounded knee pad on front of knee.
    val padW = 30f
    val padH = 38f
    val padLeft = kneeX - padW * 0.5f + (if (isLeft) 2f else 3f)
    val padTop = kneeY - padH * 0.5f
    drawOval(
        brush = Brush.radialGradient(
            colors = listOf(colors.avatarSlateHighlight, colors.avatarSlateBase, colors.avatarSlateShadow),
            center = Offset(padLeft + padW * 0.62f, padTop + padH * 0.34f),
            radius = padH * 0.72f,
        ),
        topLeft = Offset(padLeft, padTop),
        size = Size(padW, padH),
    )
    drawOval(
        color = colors.avatarInk,
        topLeft = Offset(padLeft, padTop),
        size = Size(padW, padH),
        style = Stroke(width = INK_W * 0.92f),
    )

    // 5. Rounded cream shoe + dark ankle collar + thick slate-blue sole.
    if (isLeft) {
        // Left foot: rounded 3/4 toe dome facing front-slightly-right (matching jarvis_fullbody_ref.png).
        val footLeft = ankleX - 27f
        val footRight = ankleX + 31f
        val footTop = ankleY - 8f
        val footBot = ankleY + 36f

        // Dark ankle seam band.
        drawOval(
            color = colors.avatarJointOuter,
            topLeft = Offset(ankleX - 22f, footTop - 2f),
            size = Size(44f, 16f),
        )

        // Full rounded shoe upper dome.
        val shoeUpper = Path().apply {
            moveTo(footLeft + 2f, footBot - 9f)
            cubicTo(footLeft - 3f, footTop + 12f, ankleX - 18f, footTop - 2f, ankleX + 2f, footTop - 2f)
            cubicTo(ankleX + 22f, footTop - 2f, footRight + 4f, footTop + 12f, footRight - 2f, footBot - 9f)
            quadraticTo(ankleX + 2f, footBot + 5f, footLeft + 2f, footBot - 9f)
            close()
        }
        drawPath(
            path = shoeUpper,
            brush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.0f to colors.avatarArmorShadow,
                    0.38f to colors.avatarArmorBase,
                    0.76f to colors.avatarArmorHighlight,
                    1.0f to colors.avatarArmorBase,
                ),
                start = Offset(footLeft, footTop),
                end = Offset(footRight, footBot),
            ),
        )
        // Curved 3/4 toe-cap panel seam.
        val toeSeam = Path().apply {
            moveTo(footLeft + 5f, footBot - 15f)
            quadraticTo(ankleX + 2f, footBot - 25f, footRight - 5f, footBot - 15f)
        }
        drawPath(path = toeSeam, color = colors.avatarInk, style = Stroke(width = DETAIL_INK_W * 0.85f))

        // Sculpted slate-blue rubber sole.
        val solePath = Path().apply {
            moveTo(footLeft + 1f, footBot - 10f)
            quadraticTo(ankleX + 2f, footBot + 3f, footRight - 1f, footBot - 10f)
            lineTo(footRight - 2f, footBot - 1f)
            quadraticTo(ankleX + 2f, footBot + 11f, footLeft + 2f, footBot - 1f)
            close()
        }
        drawPath(path = solePath, color = colors.avatarSlateBase)
        drawPath(path = solePath, color = colors.avatarInk, style = Stroke(width = INK_W * 0.90f, join = StrokeJoin.Round))
        drawPath(path = shoeUpper, color = colors.avatarInk, style = Stroke(width = INK_W * 0.94f, join = StrokeJoin.Round))
    } else {
        // Right foot angled slightly outward to viewer's right (canonical stance from jarvis_fullbody_ref.png).
        val footLeft = ankleX - 24f
        val footRight = ankleX + 54f
        val footTop = ankleY - 6f
        val footBot = ankleY + 30f

        drawOval(
            color = colors.avatarJointOuter,
            topLeft = Offset(ankleX - 20f, footTop - 4f),
            size = Size(42f, 16f),
        )

        val shoeUpper = Path().apply {
            moveTo(footLeft + 2f, footBot - 8f)
            cubicTo(footLeft, footTop + 4f, ankleX + 16f, footTop - 2f, ankleX + 34f, footTop + 10f)
            cubicTo(footRight + 2f, footTop + 18f, footRight + 2f, footBot - 8f, footRight - 4f, footBot - 6f)
            quadraticTo(ankleX + 16f, footBot + 2f, footLeft + 2f, footBot - 8f)
            close()
        }
        drawPath(
            path = shoeUpper,
            brush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.0f to colors.avatarArmorShadow,
                    0.35f to colors.avatarArmorBase,
                    0.75f to colors.avatarArmorHighlight,
                    1.0f to colors.avatarArmorBase,
                ),
                start = Offset(footLeft, footTop),
                end = Offset(footRight, footBot),
            ),
        )
        // Toe-cap curved panel seam.
        val toeSeam = Path().apply {
            moveTo(ankleX + 10f, footBot - 5f)
            quadraticTo(ankleX + 16f, footTop + 8f, ankleX + 36f, footTop + 12f)
        }
        drawPath(path = toeSeam, color = colors.avatarInk, style = Stroke(width = DETAIL_INK_W * 0.85f))

        val solePath = Path().apply {
            moveTo(footLeft + 2f, footBot - 8f)
            quadraticTo(ankleX + 16f, footBot + 2f, footRight - 2f, footBot - 6f)
            lineTo(footRight - 3f, footBot + 1f)
            quadraticTo(ankleX + 16f, footBot + 9f, footLeft + 3f, footBot - 1f)
            close()
        }
        drawPath(path = solePath, color = colors.avatarSlateBase)
        drawPath(path = solePath, color = colors.avatarInk, style = Stroke(width = INK_W * 0.90f, join = StrokeJoin.Round))
        drawPath(path = shoeUpper, color = colors.avatarInk, style = Stroke(width = INK_W * 0.94f, join = StrokeJoin.Round))
    }
}

internal fun DrawScope.drawVectorTorsoAndNeck(
    frame: AvatarFrame,
    colors: JarvisColors,
) {
    val yaw = frame.torsoYaw.coerceIn(-0.7f, 0.7f)
    val yawShift = yaw * 14f

    // 1. Main torso armor silhouette (rounded shoulders tapering cleanly to waist).
    val torsoPath = Path().apply {
        moveTo(192f, 234f)
        quadraticTo(256f, 218f, 320f, 234f)
        cubicTo(334f, 248f, 334f, 286f, 322f, 324f)
        cubicTo(316f, 344f, 312f, 360f, 306f, 370f)
        quadraticTo(256f, 384f, 206f, 370f)
        cubicTo(200f, 360f, 196f, 344f, 190f, 324f)
        cubicTo(178f, 286f, 178f, 248f, 192f, 234f)
        close()
    }

    drawPath(
        path = torsoPath,
        brush = Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to colors.avatarArmorShadow,
                0.28f to colors.avatarArmorBase,
                0.70f to colors.avatarArmorHighlight,
                1.0f to colors.avatarArmorBase,
            ),
            start = Offset(182f, 240f),
            end = Offset(332f, 355f),
        ),
    )

    clipPath(torsoPath) {
        // Organic curved 3D-cylinder cel-shadow along the left flank (matching jarvis_fullbody_ref.png).
        val leftTorsoShadow = Path().apply {
            moveTo(168f, 222f)
            lineTo(222f + yawShift * 0.45f, 222f)
            cubicTo(
                200f + yawShift * 0.45f,
                258f,
                206f + yawShift * 0.45f,
                314f,
                234f + yawShift * 0.45f,
                384f,
            )
            lineTo(168f, 384f)
            close()
        }
        drawPath(
            path = leftTorsoShadow,
            brush = Brush.horizontalGradient(
                colorStops = arrayOf(
                    0.0f to colors.avatarArmorShadow.copy(alpha = 0.72f),
                    0.68f to colors.avatarArmorShadow.copy(alpha = 0.46f),
                    1.0f to Color.Transparent,
                ),
                startX = 176f,
                endX = 238f + yawShift * 0.45f,
            ),
        )

        // Iconic curved rib-cage chest plate arch seam + soft cel-shadow below it.
        val archApexX = 262f + yawShift * 0.6f
        val ribArchFill = Path().apply {
            moveTo(186f, 334f)
            quadraticTo(archApexX, 294f, 326f, 332f)
            lineTo(326f, 384f)
            lineTo(186f, 384f)
            close()
        }
        drawPath(path = ribArchFill, color = colors.avatarArmorShadow.copy(alpha = 0.30f))

        val ribArchLine = Path().apply {
            moveTo(188f, 332f)
            quadraticTo(archApexX, 296f, 324f, 330f)
        }
        drawPath(
            path = ribArchLine,
            color = colors.avatarInk,
            style = Stroke(width = DETAIL_INK_W * 1.05f, cap = StrokeCap.Round),
        )

        // Subtle lower abdomen waist seam.
        val waistSeam = Path().apply {
            moveTo(196f, 358f)
            quadraticTo(256f + yawShift * 0.4f, 372f, 316f, 358f)
        }
        drawPath(
            path = waistSeam,
            color = colors.avatarInk,
            style = Stroke(width = DETAIL_INK_W * 0.85f, cap = StrokeCap.Round),
        )

        // Signature dark-navy crescent shoulder socket framing the viewer's left shoulder-to-torso seam
        // (matching jarvis_fullbody_ref.png & jarvis_mark_large.png), plus thin far-right edge sliver.
        val leftSocketCrescent = Path().apply {
            moveTo(186f, 234f)
            cubicTo(214f, 240f, 220f, 274f, 198f, 294f)
            lineTo(174f, 294f)
            lineTo(174f, 234f)
            close()
        }
        drawPath(path = leftSocketCrescent, color = colors.avatarJointOuter)

        drawOval(
            color = colors.avatarJointOuter,
            topLeft = Offset(326f, 240f),
            size = Size(11f, 42f),
        )
    }

    // Crisp outer torso ink outline.
    drawPath(
        path = torsoPath,
        color = colors.avatarInk,
        style = Stroke(width = INK_W, join = StrokeJoin.Round),
    )

    // 2. Sculpted slate-blue collar ring + dark ribbed neck column.
    val collarCx = 256f + yawShift * 0.25f
    val collarCy = 228f
    drawOval(
        brush = Brush.linearGradient(
            colors = listOf(colors.avatarSlateShadow, colors.avatarSlateBase, colors.avatarSlateHighlight),
            start = Offset(collarCx - 40f, collarCy),
            end = Offset(collarCx + 40f, collarCy),
        ),
        topLeft = Offset(collarCx - 40f, collarCy - 14f),
        size = Size(80f, 28f),
    )
    drawOval(
        color = colors.avatarInk,
        topLeft = Offset(collarCx - 40f, collarCy - 14f),
        size = Size(80f, 28f),
        style = Stroke(width = INK_W * 0.92f),
    )

    // Dark mechanical ribbed neck rising out of the collar.
    val neckPath = Path().apply {
        moveTo(collarCx - 26f, 200f)
        lineTo(collarCx + 26f, 200f)
        lineTo(collarCx + 28f, 224f)
        quadraticTo(collarCx, 234f, collarCx - 28f, 224f)
        close()
    }
    drawPath(path = neckPath, color = colors.avatarJointOuter)
    // Two subtle slate-metallic neck ribs.
    drawRoundRect(
        color = colors.avatarJointInner,
        topLeft = Offset(collarCx - 22f, 212f),
        size = Size(44f, 5.5f),
        cornerRadius = CornerRadius(3f, 3f),
    )
    drawRoundRect(
        color = colors.avatarJointInner,
        topLeft = Offset(collarCx - 24f, 220f),
        size = Size(48f, 5.5f),
        cornerRadius = CornerRadius(3f, 3f),
    )
    drawPath(
        path = neckPath,
        color = colors.avatarInk,
        style = Stroke(width = DETAIL_INK_W),
    )

    // 3. Chest orbit atom badge (2.5D parallax shifted with torsoYaw) + live mode pulse glow.
    val badgeCenter = Offset(295f + yawShift * 0.95f, 265f)
    drawChestAtomBadge(center = badgeCenter, frame = frame, colors = colors)
}

private fun DrawScope.drawChestAtomBadge(
    center: Offset,
    frame: AvatarFrame,
    colors: JarvisColors,
) {
    // Live heartbeat / mode glow behind the badge.
    when {
        frame.mode == AvatarMode.THINKING -> {
            val pulse = 0.5f + 0.5f * sin(frame.timeSec * 5.2f)
            val outerR = 16f + 5f * pulse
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
        }
        frame.mode == AvatarMode.LISTENING -> {
            val pulse = 0.5f + 0.5f * sin(frame.timeSec * 2.6f)
            val outerR = 13f + 3f * pulse
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.avatarEarGlow.copy(alpha = 0.36f + 0.28f * pulse),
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
            val outerR = 13f * frame.happyW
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

    // Crisp orbital ring (matching jarvis_fullbody_ref.png's iconic circular atom badge).
    val orbitR = 10.6f
    drawCircle(
        color = colors.avatarArmorHighlight,
        radius = orbitR,
        center = center,
    )
    drawCircle(
        color = colors.avatarInk,
        radius = orbitR,
        center = center,
        style = Stroke(width = 2.6f),
    )

    // Central terracotta core dot (brightens subtly during Thinking).
    val coreColor = if (frame.mode == AvatarMode.THINKING) {
        colors.avatarChestCore
    } else {
        colors.avatarTerracotta
    }
    drawCircle(color = coreColor, radius = 4.6f, center = center)
    drawCircle(
        color = colors.avatarInk,
        radius = 4.6f,
        center = center,
        style = Stroke(width = 2.0f),
    )

    // Two orbiting terracotta electrons on the ring (top-right & bottom-left).
    rotate(degrees = if (frame.mode == AvatarMode.THINKING) frame.timeSec * 90f else 0f, pivot = center) {
        val e1 = Offset(center.x + orbitR * 0.72f, center.y - orbitR * 0.68f)
        val e2 = Offset(center.x - orbitR * 0.72f, center.y + orbitR * 0.68f)
        drawCircle(color = colors.avatarTerracotta, radius = 2.6f, center = e1)
        drawCircle(color = colors.avatarInk, radius = 2.6f, center = e1, style = Stroke(width = 1.6f))
        drawCircle(color = colors.avatarTerracotta, radius = 2.6f, center = e2)
        drawCircle(color = colors.avatarInk, radius = 2.6f, center = e2, style = Stroke(width = 1.6f))
    }
}
