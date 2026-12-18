package com.jarvis.app.ui.live

import com.jarvis.app.data.live.ProsodySnapshot
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** High-level conversational state matching `avatar/contract.json` (`v2.1.0`). */
enum class AvatarMode {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
}

/** Facial expression matching `avatar/contract.json` (`v2.1.0`). */
enum class AvatarExpression {
    NEUTRAL,
    HAPPY,
    CURIOUS,
    FOCUSED,
    EMPATHETIC,
    SURPRISED,
}

/** One-shot preemptive gesture triggers matching `avatar/contract.json` (`v2.1.0`). */
enum class AvatarGesture {
    NONE_CANCEL,
    WAVE,
    EXPLAIN,
    POINT,
}

/** Viewport framing matching `avatar/contract.json` (`crops`). */
enum class AvatarCrop {
    BUST_CHAT,
    FULL_BODY,
}

/** Immutable per-frame kinematic pose consumed by [JarvisAvatar]. */
data class AvatarFrame(
    val timeSec: Float,
    val mode: AvatarMode,
    val legBreathScaleY: Float,
    val torsoBobY: Float,
    val torsoLeanRad: Float,
    val torsoYaw: Float = 0.14f,
    val headBobY: Float,
    val headTiltRad: Float,
    val headYaw: Float = 0.18f,
    val headPitch: Float = 0f,
    val prosodyShrugY: Float,
    val armLU: Float,
    val armLF: Float,
    val wristL: Float,
    val armRU: Float,
    val armRF: Float,
    val wristR: Float,
    val showWaveHand: Boolean,
    val showPointHand: Boolean,
    val waveHandMorph: Float = if (showWaveHand) 1f else 0f,
    val pointHandMorph: Float = if (showPointHand) 1f else 0f,
    val eyeOx: Float,
    val eyeOy: Float,
    val eyeSx: Float,
    val eyeSy: Float,
    val mouthOpen: Float,
    val mouthWide: Float,
    val speakingW: Float,
    val happyW: Float,
    val curiousW: Float,
    val focusedW: Float,
    val empatheticW: Float,
    val surprisedW: Float,
    val earGlow: Float,
)

/**
 * Pure-Kotlin 2nd-order spring & prosody animation engine ported 1:1 from
 * `avatar/jarvis_avatar/live.html` + `avatar/contract.json` (`v2.1.0`).
 *
 * Uses Option A composed head-first speaking motion: arms stay grounded during normal speech,
 * while head nods, subtle torso lean, shoulder micro-shrugs, and eye saccades/aversion respond
 * live to prosody. One-shot arm gestures are reserved for greeting (`WAVE`), tool work (`THINKING`),
 * explicit emphasis (`EXPLAIN`), and UI cards (`POINT`).
 */
class AvatarEngine(
    private val random: Random = Random.Default,
) {
    private class DampedSpring(
        var pos: Float,
        private val stiffness: Float,
        private val damping: Float,
    ) {
        var vel: Float = 0f

        fun step(target: Float, dtSec: Float): Float {
            var rem = dtSec.coerceIn(0f, 0.06f)
            val maxSub = 1f / 120f
            while (rem > 1e-6f) {
                val h = min(maxSub, rem)
                val acc = stiffness * (target - pos) - damping * vel
                vel += acc * h
                pos += vel * h
                rem -= h
            }
            return pos
        }
    }

    private var elapsedSec = 0f
    private var mouthOpen = 0f
    private var mouthWide = 0.5f
    private var speakingW = 0f
    private var pitchSmooth = 0f
    private var arousal = 0.35f

    private var eyeScaleY = 1f
    private var blinkTimer = 0f
    private var blinkDur = 0.18f
    private var nextBlinkAt = 2.2f

    private var saccadeX = 0f
    private var saccadeY = 0f
    private var saccadeTargetX = 0f
    private var saccadeTargetY = 0f
    private var nextSaccadeAt = 1.5f

    private var headTurn = 0f
    private var headTurnTarget = 0f

    private var happyW = 0f
    private var curiousW = 0f
    private var focusedW = 0f
    private var empatheticW = 0f
    private var surprisedW = 0f

    private var waveT = -1f
    private var pointT = -1f
    private var listenNodT = -1f
    private var nextListenNodAt = 2.6f

    private var beatT = -1f
    private var beatAmp = 1.0f
    private var beatSide = 1f
    private var beatWithArms = false
    private var lastBeatAt = -10f
    private var prevEnergy = 0f
    private var prevMode = AvatarMode.IDLE

    private var pauseDur = 0f
    private var wasPaused = false

    private var waveHandMorph = 0f
    private var pointHandMorph = 0f

    // Exact spring constants + coupled 2.5D head/torso springs for organic follow-through & settle.
    private val spTorso = DampedSpring(0f, stiffness = 75f, damping = 14f)
    private val spTorsoYaw = DampedSpring(0.14f, stiffness = 62f, damping = 13f)
    private val spHead = DampedSpring(0f, stiffness = 110f, damping = 16f)
    private val spHeadYaw = DampedSpring(0.18f, stiffness = 92f, damping = 14.5f)
    private val spHeadPitch = DampedSpring(0f, stiffness = 105f, damping = 15.5f)
    private val spALU = DampedSpring(-0.10f, stiffness = 95f, damping = 15f)
    private val spALF = DampedSpring(-0.22f, stiffness = 115f, damping = 15f)
    private val spWL = DampedSpring(0.05f, stiffness = 135f, damping = 14f)
    private val spARU = DampedSpring(0.08f, stiffness = 95f, damping = 15f)
    private val spARF = DampedSpring(0.18f, stiffness = 115f, damping = 15f)
    private val spWR = DampedSpring(-0.05f, stiffness = 135f, damping = 14f)

    /** Fire a one-shot gesture or cancel any active gesture immediately (`NONE_CANCEL`). */
    fun triggerGesture(gesture: AvatarGesture) {
        when (gesture) {
            AvatarGesture.NONE_CANCEL -> {
                waveT = -1f
                pointT = -1f
                beatT = -1f
                beatWithArms = false
            }
            AvatarGesture.WAVE -> {
                waveT = 0f
                pointT = -1f
                beatT = -1f
                beatWithArms = false
            }
            AvatarGesture.EXPLAIN -> {
                beatT = 0f
                beatAmp = 1.0f
                beatWithArms = true
                beatSide = -beatSide
                waveT = -1f
                pointT = -1f
            }
            AvatarGesture.POINT -> {
                pointT = 0f
                waveT = -1f
                beatT = -1f
                beatWithArms = false
            }
        }
    }

    /** Manually trigger a quick 180ms eye blink. */
    fun triggerBlink() {
        blinkDur = if (empatheticW > 0.4f) 0.25f else if (surprisedW > 0.3f) 0.14f else 0.18f
        blinkTimer = blinkDur
    }

    /** Advance the rig by [dtSec] and return the next immutable [AvatarFrame]. */
    fun step(
        dtSec: Float,
        mode: AvatarMode,
        expression: AvatarExpression = AvatarExpression.NEUTRAL,
        prosody: ProsodySnapshot = ProsodySnapshot(),
        userMicLevel: Float = 0f,
    ): AvatarFrame {
        val dt = dtSec.coerceIn(0f, 0.05f)
        elapsedSec += dt
        val t = elapsedSec

        val energyNorm = (prosody.energy / 100f).coerceIn(0f, 1f)
        mouthOpen = damp(mouthOpen, energyNorm, 26f, dt)
        mouthWide = damp(mouthWide, prosody.widthBias.coerceIn(0f, 1f), 14f, dt)
        val spkTgt = if (mode == AvatarMode.SPEAKING || mouthOpen > 0.08f) 1f else 0f
        speakingW = damp(speakingW, spkTgt, if (spkTgt > speakingW) 16f else 2.4f, dt)
        pitchSmooth = damp(pitchSmooth, prosody.pitchNorm.coerceIn(-1f, 1f), 9f, dt)

        val arousalTgt = min(
            1f,
            0.20f + 0.55f * mouthOpen + 0.25f * abs(pitchSmooth) +
                0.18f * happyW + 0.25f * surprisedW - 0.18f * empatheticW,
        ).coerceAtLeast(0f)
        arousal = damp(arousal, arousalTgt, 3.2f, dt)

        // Automatic prosody-to-emotion when no explicit expression tag is active.
        val autoCurious = if (expression == AvatarExpression.NEUTRAL && mode == AvatarMode.SPEAKING) {
            0.42f * smoothstep(0.28f, 0.75f, pitchSmooth)
        } else {
            0f
        }
        val autoWarm = if (expression == AvatarExpression.NEUTRAL && mode == AvatarMode.SPEAKING) {
            0.24f * smoothstep(0.62f, 0.90f, arousal)
        } else {
            0f
        }
        happyW = damp(happyW, if (expression == AvatarExpression.HAPPY) 1f else autoWarm, 8f, dt)
        curiousW = damp(curiousW, if (expression == AvatarExpression.CURIOUS) 1f else autoCurious, 8f, dt)
        focusedW = damp(focusedW, if (expression == AvatarExpression.FOCUSED) 1f else 0f, 8f, dt)
        empatheticW = damp(empatheticW, if (expression == AvatarExpression.EMPATHETIC) 1f else 0f, 6.5f, dt)
        surprisedW = damp(surprisedW, if (expression == AvatarExpression.SURPRISED) 1f else 0f, 14f, dt)

        // Reactive Listening backchannel acknowledgment micro-nod (slightly faster when user is speaking).
        if (mode == AvatarMode.LISTENING && t >= nextListenNodAt) {
            listenNodT = 0f
            val baseInterval = if (userMicLevel > 0.12f) 2.2f else 2.8f
            nextListenNodAt = t + baseInterval + random.nextFloat() * 1.4f
        }
        if (listenNodT >= 0f) {
            listenNodT += dt
            if (listenNodT >= 0.52f) listenNodT = -1f
        }

        // Immediate up-right gaze on entering Thinking mode.
        if (mode == AvatarMode.THINKING && prevMode != AvatarMode.THINKING) {
            saccadeTargetX = 6.2f
            saccadeTargetY = -4.8f
            headTurnTarget = 0.65f
            nextSaccadeAt = t + 1.8f
        }
        prevMode = mode

        // 1a. Prosody pause-driven gaze aversion & eye-contact lock on speech resume.
        if (mode == AvatarMode.SPEAKING) {
            if (mouthOpen < 0.08f) {
                pauseDur += dt
                if (pauseDur in 0.18f..0.30f && !wasPaused) {
                    wasPaused = true
                    saccadeTargetX = if (random.nextBoolean()) 3.4f else -3.4f
                    saccadeTargetY = -1.2f
                    headTurnTarget = if (saccadeTargetX > 0f) 0.25f else -0.25f
                }
            } else {
                pauseDur = 0f
                if (wasPaused && mouthOpen > 0.20f) {
                    saccadeTargetX = 0f
                    saccadeTargetY = -0.4f
                    headTurnTarget = 0f
                    wasPaused = false
                }
            }
        } else {
            pauseDur = 0f
            wasPaused = false
        }

        // 1b. Prosody stress-scaled HEAD-FIRST nod + subtle torso lean (arms stay grounded).
        if (mode == AvatarMode.SPEAKING && waveT < 0f && pointT < 0f) {
            val risingRate = (mouthOpen - prevEnergy) / max(1e-3f, dt)
            if (risingRate > 1.35f && mouthOpen > 0.36f && (t - lastBeatAt) > 0.95f) {
                beatT = 0f
                beatAmp = (0.62f + 0.52f * mouthOpen + 0.25f * abs(pitchSmooth)).coerceIn(0.65f, 1.25f)
                beatWithArms = false
                beatSide = -beatSide
                lastBeatAt = t
                saccadeTargetX = beatSide * 1.1f
                saccadeTargetY = -0.8f - 0.8f * max(0f, pitchSmooth)
                headTurnTarget = beatSide * 0.42f
            }
        }
        prevEnergy = mouthOpen

        // 2. Natural quick eye saccades.
        if (t >= nextSaccadeAt) {
            when (mode) {
                AvatarMode.THINKING -> {
                    saccadeTargetX = 6.2f
                    saccadeTargetY = -4.8f
                    headTurnTarget = 0.65f
                }
                AvatarMode.SPEAKING -> {
                    saccadeTargetX = (random.nextFloat() - 0.5f) * 4.0f
                    saccadeTargetY = (random.nextFloat() - 0.5f) * 1.8f
                    headTurnTarget = (random.nextFloat() - 0.5f) * 0.65f
                }
                else -> {
                    saccadeTargetX = (random.nextFloat() - 0.5f) * 3.0f
                    saccadeTargetY = (random.nextFloat() - 0.5f) * 1.4f
                    headTurnTarget = (random.nextFloat() - 0.5f) * 0.35f
                }
            }
            nextSaccadeAt = t + 1.4f + random.nextFloat() * 1.6f
        }
        saccadeX = damp(saccadeX, saccadeTargetX, 24f, dt)
        saccadeY = damp(saccadeY, saccadeTargetY, 24f, dt)
        headTurn = damp(headTurn, headTurnTarget + 0.55f * curiousW + 0.35f * max(0f, pitchSmooth), 4.8f, dt)

        // 3. Natural eye blink with mood personality.
        if (t >= nextBlinkAt) {
            blinkDur = if (empatheticW > 0.4f) 0.25f else if (surprisedW > 0.3f) 0.14f else 0.18f
            blinkTimer = blinkDur
            nextBlinkAt = t + (if (empatheticW > 0.4f) 3.8f else 3.0f) + random.nextFloat() * 1.8f
        }
        if (blinkTimer > 0f) {
            blinkTimer = max(0f, blinkTimer - dt)
            val progress = 1f - blinkTimer / max(0.08f, blinkDur)
            eyeScaleY = 1f - 0.92f * sin(progress * PI.toFloat())
        } else {
            eyeScaleY = 1f
        }

        // 4. Whole-body mood posture & arousal-scaled sway.
        val swayScale = max(0.45f, 1.0f - 0.52f * focusedW - 0.25f * empatheticW + 0.25f * arousal)
        val idleSway = 0.015f * swayScale * sin(t * (0.85f - 0.15f * empatheticW)) + 0.018f * empatheticW
        val restALU = -0.10f + 0.024f * sin(t * 1.15f)
        val restALF = -0.22f + 0.022f * sin(t * 1.15f - 0.5f)
        val restWL = 0.05f
        val restARU = 0.08f + 0.020f * sin(t * 1.15f - 0.9f)
        val restARF = 0.18f + 0.018f * sin(t * 1.15f - 1.3f)
        val restWR = -0.05f

        var tgtTorso = idleSway
        var tgtALU = restALU
        var tgtALF = restALF
        var tgtWL = restWL
        var tgtARU = restARU
        var tgtARF = restARF
        var tgtWR = restWR

        if (mode == AvatarMode.THINKING) {
            tgtTorso = idleSway - 0.028f
            tgtALU = 0.42f
            tgtALF = -1.62f
            tgtWL = -0.18f
        }

        var showWaveHand = false
        var showPointHand = false
        var tgtWaveMorph = 0f
        var tgtPointMorph = 0f

        if (waveT >= 0f) {
            waveT += dt
            val wt = waveT
            val ant = if (wt < 0.12f) sin(min(1f, wt / 0.12f) * PI.toFloat()) * -0.06f else 0f
            val upEnv = smoothstep(0.06f, 0.30f, wt) * (1f - smoothstep(1.00f, 1.34f, wt))
            val foreEnv = smoothstep(0.0f, 0.22f, wt) * (1f - smoothstep(0.96f, 1.24f, wt))
            val tuck = smoothstep(1.02f, 1.26f, wt) * (1f - smoothstep(1.30f, 1.56f, wt))
            showWaveHand = foreEnv > 0.44f
            tgtWaveMorph = smoothstep(0.18f, 0.52f, foreEnv)
            val wavePhase = max(0f, wt - 0.22f) * PI.toFloat() * 3.4f
            val waveEnv = smoothstep(0.18f, 0.32f, wt) * (1f - smoothstep(0.92f, 1.10f, wt))
            tgtTorso = idleSway + 0.036f * upEnv + ant * 0.25f
            tgtALU = restALU * (1f - upEnv) + (1.18f + 0.04f * sin(wavePhase)) * upEnv + ant
            tgtALF = restALF * (1f - foreEnv) + (1.42f + 0.20f * sin(wavePhase) * waveEnv) * foreEnv - 0.36f * tuck
            tgtWL = restWL * (1f - foreEnv) + (0.18f + 0.22f * sin(wavePhase - 0.55f) * waveEnv) * foreEnv
            tgtARU = restARU - 0.07f * upEnv
            if (wt >= 1.58f) waveT = -1f
        } else if (pointT >= 0f) {
            pointT += dt
            val pt = pointT
            val ant = if (pt < 0.12f) sin(min(1f, pt / 0.12f) * PI.toFloat()) * 0.06f else 0f
            val upEnv = smoothstep(0.04f, 0.24f, pt) * (1f - smoothstep(1.12f, 1.52f, pt))
            val tuck = smoothstep(1.06f, 1.32f, pt) * (1f - smoothstep(1.34f, 1.60f, pt))
            showPointHand = upEnv > 0.44f
            tgtPointMorph = smoothstep(0.18f, 0.52f, upEnv)
            if (pt in 0.08f..1.05f) {
                saccadeTargetX = 5.0f
                saccadeTargetY = -0.4f
                headTurnTarget = 0.55f
            } else if (pt > 1.05f) {
                saccadeTargetX = 0f
                saccadeTargetY = -0.3f
                headTurnTarget = 0f
            }
            tgtTorso = idleSway + 0.034f * upEnv
            tgtALU = restALU + 0.10f * upEnv
            tgtALF = restALF - 0.24f * upEnv
            tgtARU = restARU * (1f - upEnv) - 0.92f * upEnv + ant
            tgtARF = restARF * (1f - upEnv) - 0.10f * upEnv + 0.34f * tuck
            tgtWR = restWR * (1f - upEnv) - 0.06f * upEnv
            if (pt >= 1.62f) pointT = -1f
        } else if (beatT >= 0f) {
            beatT += dt
            val bt = beatT
            val env = smoothstep(0.0f, 0.16f, bt) * (1f - smoothstep(0.32f, 0.78f, bt)) * beatAmp
            val lagEnv = smoothstep(0.06f, 0.24f, bt) * (1f - smoothstep(0.38f, 0.82f, bt)) * beatAmp
            tgtTorso = idleSway + (if (beatSide > 0f) 0.022f else -0.020f) * env
            if (beatWithArms) {
                if (beatSide > 0f) {
                    tgtALU = restALU + 0.26f * env
                    tgtALF = restALF + 0.48f * env
                    tgtWL = restWL + 0.18f * lagEnv
                } else {
                    tgtARU = restARU - 0.26f * env
                    tgtARF = restARF - 0.48f * env
                    tgtWR = restWR - 0.16f * lagEnv
                }
            } else {
                tgtALU = restALU + 0.03f * env
                tgtARU = restARU - 0.03f * env
            }
            if (bt >= 0.84f) {
                beatT = -1f
                beatWithArms = false
            }
        }

        // Smooth continuous hand pose morphs (no abrupt sprite swaps).
        waveHandMorph = damp(waveHandMorph, tgtWaveMorph, 15f, dt).coerceIn(0f, 1f)
        pointHandMorph = damp(pointHandMorph, tgtPointMorph, 15f, dt).coerceIn(0f, 1f)

        // 2nd-order damped spring integration with hierarchical parent->child inertial follow-through.
        val torsoLean = spTorso.step(tgtTorso, dt)
        val torsoFollow = (spTorso.vel * 0.032f).coerceIn(-0.08f, 0.08f)

        val armLU = spALU.step(tgtALU - torsoFollow * 0.6f, dt)
        val leftElbowLag = (-spALU.vel * 0.045f).coerceIn(-0.18f, 0.18f)
        val armLF = spALF.step(tgtALF + leftElbowLag, dt)
        val leftWristLag = (-spALF.vel * 0.055f).coerceIn(-0.22f, 0.22f)
        val wristL = spWL.step(tgtWL + leftWristLag, dt)

        val armRU = spARU.step(tgtARU - torsoFollow * 0.6f, dt)
        val rightElbowLag = (-spARU.vel * 0.045f).coerceIn(-0.18f, 0.18f)
        val armRF = spARF.step(tgtARF + rightElbowLag, dt)
        val rightWristLag = (-spARF.vel * 0.055f).coerceIn(-0.22f, 0.22f)
        val wristR = spWR.step(tgtWR + rightWristLag, dt)

        val torsoBobY = -2.4f * (0.5f - 0.5f * sin(t * (1.9f - 0.35f * empatheticW))) -
            1.8f * happyW - 2.6f * surprisedW
        val headBobY = -1.9f * (0.5f - 0.5f * sin(t * 1.9f - 0.35f)) -
            1.6f * mouthOpen - 1.6f * happyW - 3.2f * surprisedW
        val beatNod = if (beatT >= 0f) {
            -0.065f * beatAmp * smoothstep(0.0f, 0.13f, beatT) * (1f - smoothstep(0.26f, 0.62f, beatT))
        } else {
            0f
        }
        val listenNod = if (listenNodT >= 0f) 0.055f * sin((listenNodT / 0.52f) * PI.toFloat()) else 0f
        val thinkTilt = if (mode == AvatarMode.THINKING) 0.12f else 0f
        val moodTilt = 0.075f * empatheticW - 0.03f * focusedW - 0.04f * surprisedW
        val tgtHeadTilt = 0.08f * headTurn + 0.09f * curiousW + 0.075f * pitchSmooth +
            thinkTilt + moodTilt - 0.045f * mouthOpen + beatNod + listenNod - torsoFollow * 0.5f
        val headTiltRad = spHead.step(tgtHeadTilt, dt)

        // 2.5D head yaw/pitch & coupled torso yaw (resting in Jarvis's canonical slight 3/4 stance).
        val baseYaw = 0.18f
        val gestureYaw = when {
            waveT >= 0f -> -0.14f * smoothstep(0.06f, 0.30f, waveT) * (1f - smoothstep(1.00f, 1.34f, waveT))
            pointT >= 0f -> 0.42f * smoothstep(0.04f, 0.24f, pointT) * (1f - smoothstep(1.12f, 1.52f, pointT))
            mode == AvatarMode.THINKING -> 0.36f
            else -> 0f
        }
        val tgtHeadYaw = (baseYaw + headTurn * 0.55f + gestureYaw).coerceIn(-0.85f, 0.95f)
        val headYaw = spHeadYaw.step(tgtHeadYaw, dt).coerceIn(-1f, 1f)

        val tgtTorsoYaw = (0.14f + (headYaw - baseYaw) * 0.38f + torsoLean * 1.4f).coerceIn(-0.55f, 0.65f)
        val torsoYaw = spTorsoYaw.step(tgtTorsoYaw, dt).coerceIn(-0.7f, 0.7f)

        val thinkPitch = if (mode == AvatarMode.THINKING) -0.34f else 0f
        val tgtHeadPitch = (
            thinkPitch - 0.16f * max(0f, pitchSmooth) - 0.10f * mouthOpen +
                beatNod * 3.8f + listenNod * 3.4f - 0.12f * surprisedW + 0.08f * empatheticW
            ).coerceIn(-0.65f, 0.65f)
        val headPitch = spHeadPitch.step(tgtHeadPitch, dt).coerceIn(-0.8f, 0.8f)

        val eyeOx = saccadeX + headTurn * 3.8f
        val eyeOy = saccadeY - 1.0f * mouthOpen - 1.8f * max(0f, pitchSmooth)
        val eyeSx = if (mode == AvatarMode.LISTENING) {
            1.08f + 0.04f * userMicLevel.coerceIn(0f, 1f)
        } else {
            1.0f + 0.03f * mouthOpen + 0.03f * max(0f, pitchSmooth)
        }

        val prosodyShrug = -3.2f * max(0f, pitchSmooth) - if (beatT >= 0f) {
            1.8f * beatAmp * smoothstep(0.0f, 0.14f, beatT) * (1f - smoothstep(0.28f, 0.65f, beatT))
        } else {
            0f
        }

        val earGlow = when {
            mode == AvatarMode.LISTENING -> (0.35f + 0.35f * sin(t * 3.0f) + 0.35f * userMicLevel).coerceIn(0f, 1f)
            mouthOpen > 0.02f -> (0.18f + 0.68f * mouthOpen).coerceIn(0f, 1f)
            else -> 0f
        }

        return AvatarFrame(
            timeSec = t,
            mode = mode,
            legBreathScaleY = 1f + 0.008f * sin(t * 1.9f),
            torsoBobY = torsoBobY,
            torsoLeanRad = torsoLean,
            torsoYaw = torsoYaw,
            headBobY = headBobY,
            headTiltRad = headTiltRad,
            headYaw = headYaw,
            headPitch = headPitch,
            prosodyShrugY = prosodyShrug,
            armLU = armLU,
            armLF = armLF,
            wristL = wristL,
            armRU = armRU,
            armRF = armRF,
            wristR = wristR,
            showWaveHand = showWaveHand,
            showPointHand = showPointHand,
            waveHandMorph = waveHandMorph,
            pointHandMorph = pointHandMorph,
            eyeOx = eyeOx,
            eyeOy = eyeOy,
            eyeSx = eyeSx,
            eyeSy = eyeScaleY,
            mouthOpen = mouthOpen,
            mouthWide = mouthWide,
            speakingW = speakingW,
            happyW = happyW,
            curiousW = curiousW,
            focusedW = focusedW,
            empatheticW = empatheticW,
            surprisedW = surprisedW,
            earGlow = earGlow,
        )
    }

    companion object {
        internal fun smoothstep(a: Float, b: Float, x: Float): Float {
            val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        private fun damp(cur: Float, tgt: Float, rate: Float, dt: Float): Float {
            return cur + (tgt - cur) * (1f - exp(-dt * rate))
        }
    }
}
