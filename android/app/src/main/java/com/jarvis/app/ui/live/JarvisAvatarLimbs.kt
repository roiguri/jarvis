package com.jarvis.app.ui.live

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import com.jarvis.app.ui.theme.JarvisColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private const val LIMB_RAD_TO_DEG = (180.0 / PI).toFloat()

/**
 * Draws a connected arm (shoulder pauldron -> upper arm -> elbow -> forearm -> wrist -> morphing hand)
 * using **two-pass ink silhouette rendering**:
 * - Pass 1 paints the entire connected limb silhouette in solid ink expanded by [INK_W], so all
 *   joints and segments fuse into ONE unbroken outer ink outline at every bend angle (zero gaps,
 *   zero double borders, zero armpit cutouts).
 * - Pass 2 paints the interior cel-shaded cream armor, clean recessed elbow/wrist joints, and
 *   shoulder pauldron (plus the canonical dark near-left shoulder socket crescent) inside that
 *   unified silhouette.
 * - Pass 3 draws the matched vector hand with continuous pose morphing (relaxed <-> wave / point).
 */
internal fun DrawScope.drawConnectedVectorArm(
    isLeft: Boolean,
    shoulderPivot: Offset,
    shrugY: Float,
    upperAngleRad: Float,
    forearmAngleRad: Float,
    wristAngleRad: Float,
    handMorph: Float,
    colors: JarvisColors,
) {
    val side = if (isLeft) -1f else 1f
    val sh = Offset(shoulderPivot.x, shoulderPivot.y + shrugY)

    // Confident relaxed A-frame outward hang (~19-21 deg) + subtle inward elbow bend (~6-8 deg),
    // matching jarvis_fullbody_ref.png (compensating for AvatarEngine's inward restALU/restALF offsets).
    val restUpperAngle = -side * 0.46f
    val restForeAngle = -side * 0.10f

    val worldUpperRad = restUpperAngle + upperAngleRad
    val worldForeRad = worldUpperRad + restForeAngle + forearmAngleRad
    val worldWristRad = worldForeRad + wristAngleRad

    val upperLen = 62f
    val foreLen = 58f

    // Clockwise forward kinematics from straight down (0, +1): dir = (-sin(a), cos(a)).
    val elbow = Offset(
        x = sh.x - sin(worldUpperRad) * upperLen,
        y = sh.y + cos(worldUpperRad) * upperLen,
    )
    val wrist = Offset(
        x = elbow.x - sin(worldForeRad) * foreLen,
        y = elbow.y + cos(worldForeRad) * foreLen,
    )

    val uDirX = -sin(worldUpperRad)
    val uDirY = cos(worldUpperRad)
    val fDirX = -sin(worldForeRad)
    val fDirY = cos(worldForeRad)

    // Pull segment ends cleanly back from the elbow center so the dark mechanical elbow sphere shows
    // cleanly at every bend angle without any stray crossing strokes.
    val upperEnd = Offset(elbow.x - uDirX * 7.5f, elbow.y - uDirY * 7.5f)
    val foreStart = Offset(elbow.x + fDirX * 7.5f, elbow.y + fDirY * 7.5f)
    val foreEnd = Offset(wrist.x - fDirX * 4.0f, wrist.y - fDirY * 4.0f)

    val upperPath = buildTaperedLimbPath(sh, upperEnd, rStart = 17.0f, rEnd = 13.8f)
    val forePath = buildTaperedLimbPath(foreStart, foreEnd, rStart = 13.4f, rEnd = 10.8f)
    // Pauldron follows upper arm smoothly so raised poses (Wave, Point) have one sleek silhouette.
    val shoulderCapAngleDeg = (0.62f * upperAngleRad).coerceIn(-0.68f, 0.88f) * LIMB_RAD_TO_DEG
    val pauldronPath = buildShoulderPauldronPath(isLeft)

    // ---- PASS 1: Unified Outer Ink Silhouette (no internal seams, zero double borders) ----
    val silhouetteStroke = Stroke(width = INK_W * 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(path = upperPath, color = colors.avatarInk)
    drawPath(path = upperPath, color = colors.avatarInk, style = silhouetteStroke)
    drawCircle(color = colors.avatarInk, radius = 13.0f + INK_W, center = elbow)
    drawPath(path = forePath, color = colors.avatarInk)
    drawPath(path = forePath, color = colors.avatarInk, style = silhouetteStroke)
    drawCircle(color = colors.avatarInk, radius = 9.4f + INK_W, center = wrist)
    translate(left = sh.x, top = sh.y) {
        rotate(degrees = shoulderCapAngleDeg, pivot = Offset.Zero) {
            drawPath(path = pauldronPath, color = colors.avatarInk)
            drawPath(path = pauldronPath, color = colors.avatarInk, style = silhouetteStroke)
        }
    }

    // ---- PASS 2: Interior Armor Fills, Cel-Shading & Dark Mechanical Joint Bands ----
    // Dark recessed elbow joint sphere visible cleanly between upper arm and forearm.
    drawCircle(color = colors.avatarJointOuter, radius = 13.0f, center = elbow)
    drawCircle(color = colors.avatarJointInner, radius = 9.2f, center = elbow)

    // Upper arm fill + warm cel-shading.
    drawShadedLimbSegment(
        path = upperPath,
        start = sh,
        end = upperEnd,
        halfWidth = 17f,
        colors = colors,
    )

    // Forearm fill + warm cel-shading.
    drawShadedLimbSegment(
        path = forePath,
        start = foreStart,
        end = foreEnd,
        halfWidth = 14f,
        colors = colors,
    )

    // Dark wrist ball joint.
    drawCircle(color = colors.avatarJointOuter, radius = 9.2f, center = wrist)
    drawCircle(color = colors.avatarJointInner, radius = 6.4f, center = wrist)

    // Canonical prominent dark-navy crescent socket framing the viewer's left shoulder-to-torso seam
    // (matches jarvis_fullbody_ref.png & jarvis_mark_large.png).
    if (isLeft) {
        val socketCrescent = Path().apply {
            moveTo(sh.x + 12f, sh.y - 19f)
            cubicTo(sh.x + 31f, sh.y - 11f, sh.x + 33f, sh.y + 14f, sh.x + 15f, sh.y + 27f)
            cubicTo(sh.x + 21f, sh.y + 10f, sh.x + 20f, sh.y - 6f, sh.x + 12f, sh.y - 19f)
            close()
        }
        drawPath(path = socketCrescent, color = colors.avatarJointOuter)
    }

    // Shoulder pauldron dome overlapping the top of the upper arm.
    translate(left = sh.x, top = sh.y) {
        rotate(degrees = shoulderCapAngleDeg, pivot = Offset.Zero) {
            drawPath(
                path = pauldronPath,
                brush = Brush.linearGradient(
                    colorStops = arrayOf(
                        0.0f to colors.avatarArmorShadow,
                        0.38f to colors.avatarArmorBase,
                        0.80f to colors.avatarArmorHighlight,
                        1.0f to colors.avatarArmorBase,
                    ),
                    start = Offset(-22f, -18f),
                    end = Offset(22f, 14f),
                ),
            )
            // Clean interior bottom plate arc separating pauldron from upper arm.
            val cuffArc = Path().apply {
                if (isLeft) {
                    moveTo(-22f, 5f)
                    quadraticTo(-3f, -4f, 15f, 12f)
                } else {
                    moveTo(-15f, 12f)
                    quadraticTo(3f, -4f, 22f, 5f)
                }
            }
            drawPath(
                path = cuffArc,
                color = colors.avatarInk,
                style = Stroke(width = DETAIL_INK_W, cap = StrokeCap.Round),
            )
        }
    }

    // ---- PASS 3: Matched Vector Hand with Continuous Pose Morphing ----
    val handDeg = worldWristRad * LIMB_RAD_TO_DEG
    translate(left = wrist.x, top = wrist.y) {
        rotate(degrees = handDeg, pivot = Offset.Zero) {
            drawMorphingVectorHand(
                isLeft = isLeft,
                morph = handMorph.coerceIn(0f, 1f),
                colors = colors,
            )
        }
    }
}

private fun buildTaperedLimbPath(
    start: Offset,
    end: Offset,
    rStart: Float,
    rEnd: Float,
): Path {
    val dx = end.x - start.x
    val dy = end.y - start.y
    val len = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
    val nx = -dy / len
    val ny = dx / len

    val sL = Offset(start.x + nx * rStart, start.y + ny * rStart)
    val sR = Offset(start.x - nx * rStart, start.y - ny * rStart)
    val eL = Offset(end.x + nx * rEnd, end.y + ny * rEnd)
    val eR = Offset(end.x - nx * rEnd, end.y - ny * rEnd)

    return Path().apply {
        moveTo(sL.x, sL.y)
        lineTo(eL.x, eL.y)
        quadraticTo(end.x, end.y, eR.x, eR.y)
        lineTo(sR.x, sR.y)
        quadraticTo(start.x, start.y, sL.x, sL.y)
        close()
    }
}

private fun buildShoulderPauldronPath(isLeft: Boolean): Path {
    return if (isLeft) {
        Path().apply {
            moveTo(-22f, 5f)
            cubicTo(-24f, -19f, 2f, -26f, 16f, -12f)
            cubicTo(20f, -5f, 18f, 7f, 14f, 12f)
            quadraticTo(-3f, -4f, -22f, 5f)
            close()
        }
    } else {
        Path().apply {
            moveTo(22f, 5f)
            cubicTo(24f, -19f, -2f, -26f, -16f, -12f)
            cubicTo(-20f, -5f, -18f, 7f, -14f, 12f)
            quadraticTo(3f, -4f, 22f, 5f)
            close()
        }
    }
}

private fun DrawScope.drawShadedLimbSegment(
    path: Path,
    start: Offset,
    end: Offset,
    halfWidth: Float,
    colors: JarvisColors,
) {
    val mid = Offset((start.x + end.x) * 0.5f, (start.y + end.y) * 0.5f)
    val dx = end.x - start.x
    val dy = end.y - start.y
    val len = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
    val px = -dy / len
    val py = dx / len
    val useStart = if (abs(dy) > abs(dx) * 0.5f) {
        Offset(mid.x - halfWidth * 1.1f, mid.y)
    } else {
        Offset(mid.x - px * halfWidth, mid.y - py * halfWidth)
    }
    val useEnd = if (abs(dy) > abs(dx) * 0.5f) {
        Offset(mid.x + halfWidth * 1.1f, mid.y)
    } else {
        Offset(mid.x + px * halfWidth, mid.y + py * halfWidth)
    }

    drawPath(
        path = path,
        brush = Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to colors.avatarArmorShadow,
                0.38f to colors.avatarArmorBase,
                0.80f to colors.avatarArmorHighlight,
                1.0f to colors.avatarArmorBase,
            ),
            start = useStart,
            end = useEnd,
        ),
    )
}

/**
 * Draws a matched articulated vector robot hand (same ink stroke weight, warm cream shading, and
 * sleek curved fingers as `jarvis_fullbody_ref.png`) that smoothly morphs with [morph] (`0..1`):
 * - Left hand (`isLeft = true`): Sleek relaxed cupped fingers (`0f`) <-> Friendly open waving hand (`1f`)
 * - Right hand (`isLeft = false`): Sleek relaxed cupped fingers (`0f`) <-> Dorsal-top index pointing hand (`1f`)
 */
private fun DrawScope.drawMorphingVectorHand(
    isLeft: Boolean,
    morph: Float,
    colors: JarvisColors,
) {
    val t = morph.coerceIn(0f, 1f)

    // Sleek 3/4 organic palm at rest (curved dorsal outer edge, tapered inner edge), smoothly opening on morph.
    val side = if (isLeft) -1f else 1f
    val palmWTop = lerpF(8.6f, 10.4f, t)
    val palmWBot = lerpF(11.0f, if (isLeft) 17.8f else 13.0f, t)
    val palmH = lerpF(17.5f, if (isLeft) 21.0f else 18.0f, t)
    val palmCurveShift = side * (1f - t) * 2.2f

    val palmPath = Path().apply {
        moveTo(-palmWTop, 2f)
        lineTo(palmWTop, 2f)
        cubicTo(
            palmWTop + 3.2f + palmCurveShift,
            7.5f,
            palmWBot + 1.0f + palmCurveShift,
            palmH - 3.5f,
            palmWBot - 1.5f + palmCurveShift * 0.5f,
            palmH,
        )
        quadraticTo(palmCurveShift * 0.3f, palmH + 3.2f, -palmWBot + 1.5f + palmCurveShift * 0.5f, palmH)
        cubicTo(
            -palmWBot - 1.0f + palmCurveShift,
            palmH - 3.5f,
            -palmWTop - 3.2f + palmCurveShift,
            7.5f,
            -palmWTop,
            2f,
        )
        close()
    }

    data class FingerSpec(
        val bx: Float,
        val by: Float,
        val len: Float,
        val width: Float,
        val angleDeg: Float,
        val curveX: Float,
    )

    // In relaxed pose (t = 0), fingers are drawn in sleek 3/4 inward-curving profile with subtle
    // perspective overlap (matching jarvis_fullbody_ref.png) rather than a flat vertical comb.
    val fingers = if (isLeft) {
        // Left hand: Sleek 3/4 inward-cupped relaxed fingers -> Open fanned friendly wave fingers!
        listOf(
            // Thumb (inner side +X; sleek curved inner thumb at rest, opened wide in wave)
            FingerSpec(
                bx = lerpF(8.8f, 15.8f, t),
                by = lerpF(11.5f, 10.5f, t),
                len = lerpF(13.5f, 18.5f, t),
                width = 4.9f,
                angleDeg = lerpF(14f, 54f, t),
                curveX = lerpF(-2.6f, 0f, t),
            ),
            // Index (innermost finger in 3/4 view, curving gracefully inward)
            FingerSpec(
                bx = lerpF(4.8f, 11.8f, t),
                by = lerpF(palmH - 1.0f, palmH - 1.5f, t),
                len = lerpF(18.5f, 22.5f, t),
                width = 4.7f,
                angleDeg = lerpF(-6f, 22f, t),
                curveX = lerpF(5.2f, 0f, t),
            ),
            // Middle (slightly overlapping behind index in 3/4 view)
            FingerSpec(
                bx = lerpF(0.2f, 3.4f, t),
                by = lerpF(palmH + 0.2f, palmH + 0.5f, t),
                len = lerpF(19.5f, 25.0f, t),
                width = 4.8f,
                angleDeg = lerpF(-10f, 5f, t),
                curveX = lerpF(6.2f, 0f, t),
            ),
            // Ring (gracefully stepped back along outer 3/4 curve)
            FingerSpec(
                bx = lerpF(-4.4f, -5.0f, t),
                by = lerpF(palmH - 1.0f, palmH + 0.0f, t),
                len = lerpF(17.5f, 23.0f, t),
                width = 4.6f,
                angleDeg = lerpF(-14f, -12f, t),
                curveX = lerpF(6.4f, 0f, t),
            ),
            // Pinky (outermost edge of 3/4 cupped hand, shortest & tucked)
            FingerSpec(
                bx = lerpF(-8.2f, -13.0f, t),
                by = lerpF(palmH - 3.2f, palmH - 2.0f, t),
                len = lerpF(14.0f, 19.0f, t),
                width = 4.3f,
                angleDeg = lerpF(-18f, -28f, t),
                curveX = lerpF(5.8f, 0f, t),
            ),
        )
    } else {
        // Right hand: Sleek 3/4 inward-cupped relaxed fingers -> Dorsal-top index pointing hand!
        listOf(
            // Thumb (inward -X at rest -> upper-inner +X thumb-up on Point Right)
            FingerSpec(
                bx = lerpF(-8.8f, 9.5f, t),
                by = lerpF(11.5f, 10.5f, t),
                len = lerpF(13.5f, 12.0f, t),
                width = 4.9f,
                angleDeg = lerpF(-14f, 38f, t),
                curveX = lerpF(2.6f, 0f, t),
            ),
            // Index (innermost finger in 3/4 rest -> extends straight along dorsal top +X on Point!)
            FingerSpec(
                bx = lerpF(-4.8f, 6.8f, t),
                by = lerpF(palmH - 1.0f, palmH - 1.5f, t),
                len = lerpF(18.5f, 28.5f, t),
                width = 5.1f,
                angleDeg = lerpF(6f, 3f, t),
                curveX = lerpF(-5.2f, 0f, t),
            ),
            // Middle (3/4 overlap at rest -> curls neatly underneath index on point)
            FingerSpec(
                bx = lerpF(-0.2f, 0.2f, t),
                by = lerpF(palmH + 0.2f, palmH + 0.5f, t),
                len = lerpF(19.5f, 8.2f, t),
                width = 4.9f,
                angleDeg = lerpF(10f, -10f, t),
                curveX = lerpF(-6.2f, 0f, t),
            ),
            // Ring (stepped along outer 3/4 curve at rest -> curls underneath on point)
            FingerSpec(
                bx = lerpF(4.4f, -5.2f, t),
                by = lerpF(palmH - 1.0f, palmH + 0.0f, t),
                len = lerpF(17.5f, 7.6f, t),
                width = 4.7f,
                angleDeg = lerpF(14f, -16f, t),
                curveX = lerpF(-6.4f, 0f, t),
            ),
            // Pinky (outermost edge of 3/4 hand -> curls at bottom on point)
            FingerSpec(
                bx = lerpF(8.2f, -9.8f, t),
                by = lerpF(palmH - 3.2f, palmH - 2.0f, t),
                len = lerpF(14.0f, 6.8f, t),
                width = 4.4f,
                angleDeg = lerpF(18f, -22f, t),
                curveX = lerpF(-5.8f, 0f, t),
            ),
        )
    }

    // 1. Palm outer ink + warm cream fill.
    drawPath(
        path = palmPath,
        brush = Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to colors.avatarArmorShadow,
                0.42f to colors.avatarArmorBase,
                0.85f to colors.avatarArmorHighlight,
            ),
            start = Offset(-palmWBot, 4f),
            end = Offset(palmWBot, palmH),
        ),
    )
    drawPath(
        path = palmPath,
        color = colors.avatarInk,
        style = Stroke(width = INK_W * 0.84f, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )

    // 2. Draw each articulated curved finger with crisp ink outline + cream fill + knuckle crease.
    fingers.forEach { f ->
        val rad = f.angleDeg * (PI / 180.0).toFloat()
        val tip = Offset(f.bx + sin(rad) * f.len + f.curveX, f.by + cos(rad) * f.len)
        val ctrl = Offset(f.bx + sin(rad) * (f.len * 0.55f), f.by + cos(rad) * (f.len * 0.55f))
        val fingerPath = Path().apply {
            moveTo(f.bx, f.by)
            quadraticTo(ctrl.x, ctrl.y, tip.x, tip.y)
        }
        drawPath(
            path = fingerPath,
            color = colors.avatarInk,
            style = Stroke(width = f.width + 4.8f, cap = StrokeCap.Round),
        )
        drawPath(
            path = fingerPath,
            color = colors.avatarArmorBase,
            style = Stroke(width = f.width, cap = StrokeCap.Round),
        )
        if (f.len > 11.5f) {
            val mid = Offset((f.bx + tip.x) * 0.5f, (f.by + tip.y) * 0.5f)
            val nx = cos(rad) * (f.width * 0.48f)
            val ny = -sin(rad) * (f.width * 0.48f)
            drawLine(
                color = colors.avatarInk,
                start = Offset(mid.x - nx, mid.y - ny),
                end = Offset(mid.x + nx, mid.y + ny),
                strokeWidth = 1.9f,
                cap = StrokeCap.Round,
            )
        }
    }

    // Re-fill palm interior slightly over finger bases so palm-to-knuckle transition is seamless.
    drawPath(
        path = palmPath,
        brush = Brush.linearGradient(
            colorStops = arrayOf(
                0.0f to colors.avatarArmorShadow,
                0.42f to colors.avatarArmorBase,
                0.85f to colors.avatarArmorHighlight,
            ),
            start = Offset(-palmWBot, 4f),
            end = Offset(palmWBot, palmH),
        ),
    )
    drawLine(
        color = colors.avatarInk,
        start = Offset(-palmWBot * 0.76f, palmH - 1.5f),
        end = Offset(palmWBot * 0.76f, palmH - 1.5f),
        strokeWidth = 2.5f,
        cap = StrokeCap.Round,
    )

    // Wrist dark mechanical cuff overlap.
    drawOval(
        color = colors.avatarJointOuter,
        topLeft = Offset(-8.8f, -3.4f),
        size = Size(17.6f, 6.6f),
    )
}

private fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t
