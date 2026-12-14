package com.jarvis.app.ui.chat

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.jarvis.app.ui.components.OrbitCore
import com.jarvis.app.ui.components.rememberReducedMotion
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlin.random.Random
import kotlinx.coroutines.delay

/**
 * The row shown in place of a reply while a turn is running: [OrbitCore] at the tier's own hue
 * and rate, beside a weighted-random spell from [HarryPotterSpellbook] that rotates every
 * [SPELL_CYCLE_MS] and lands character by character.
 *
 * [tier] drives the hue of the whole row, glyph and word alike, so the two escalate as one object
 * rather than the word sitting at a colour the glyph has already left. What the tier does *not*
 * touch is which spell is drawn: the pool and its weighting are the same at every tier.
 *
 * The glyph sits first in the row and never changes layout size (Compose's `scale`/`graphicsLayer`
 * transforms affect drawing, not measurement), so the word growing from 3 characters (`Nox`) to
 * 21 (`Peskipiksi Pesternomi`) cannot shove it sideways.
 */
@Composable
fun ThinkingIndicator(tier: ThinkingTier = ThinkingTier.PLAIN, modifier: Modifier = Modifier) {
    val reduced = rememberReducedMotion()
    val random = remember { Random(System.nanoTime()) }
    var spell by remember { mutableStateOf(HarryPotterSpellbook.pickWeighted(random)) }
    var joining by remember { mutableStateOf(true) }

    // The rotation itself runs regardless of reduce-motion — the word must keep changing and
    // stay legible even when its landing animation is switched off. Scoped to this composable's
    // own coroutine, so it stops the moment the row leaves composition: no timer outliving it.
    LaunchedEffect(Unit) {
        while (true) {
            delay(SPELL_CYCLE_MS)
            spell = HarryPotterSpellbook.pickWeighted(random, excluding = spell)
            joining = false
        }
    }

    val rowModifier = modifier
        .padding(horizontal = 16.dp, vertical = 8.dp)
        .let { if (reduced) it else it.riseRowEntrance() }

    val colors = LocalJarvisColors.current
    val (hue, speed) = when (tier) {
        ThinkingTier.PLAIN -> colors.thinkingPlain to PLAIN_SPEED
        ThinkingTier.WORKING -> colors.thinkingWorking to WORKING_SPEED
        ThinkingTier.STUCK -> colors.thinkingStuck to STUCK_SPEED
    }

    Row(verticalAlignment = Alignment.CenterVertically, modifier = rowModifier) {
        // OrbitCore applies hue unconditionally, reduce-motion included — a static glyph still
        // needs to say which tier it is frozen at, only its speed has nothing left to mean.
        OrbitCore(hue = hue, speed = speed)
        Spacer(modifier = Modifier.width(8.dp))
        SettlingWord(
            word = spell,
            hue = hue,
            reduced = reduced,
            // Only the very first spell waits behind the row's own arrival; every later rotation
            // lands on the plain per-character stagger.
            baseDelayMs = if (!reduced && joining) RISE_WORD_JOIN_DELAY_MS else 0L,
        )
    }
}

/** [OrbitCore.speed] at each tier (duration multiplier — lower is faster, higher is slower).
 * `PLAIN` cruises at 1×, `WORKING` picks up slightly (~1.2×) while engaged, and `STUCK` slows
 * down (~0.7×) so a stalled turn visibly feels heavy rather than frantic. */
private const val PLAIN_SPEED = 1f
private const val WORKING_SPEED = 0.83f
private const val STUCK_SPEED = 1.43f

/** How long one spell holds the floor before the next is drawn. */
private const val SPELL_CYCLE_MS = 1900L

/** How long the first spell waits behind the row's own arrival before it starts landing. */
private const val RISE_WORD_JOIN_DELAY_MS = 60L

private const val RISE_ENTRANCE_MS = 300
private val RISE_ENTRANCE_RISE_DP = 9.dp

/** The row's arrival: glyph and word lift and fade in together as one unit, with no animation of
 * the core's own — the glyph is already in perpetual motion, and a second motion on top of it read
 * as noise beside the quieter alternatives. Its own constants, distinct from `Motion.kt`'s
 * [com.jarvis.app.ui.components.entranceFadeUp] — that entrance's 750ms/16dp is a different,
 * unhurried arrival built for the Welcome screen, not this one. */
private fun Modifier.riseRowEntrance(): Modifier = composed {
    var appeared by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { appeared = true }
    val alpha by animateFloatAsState(
        targetValue = if (appeared) 1f else 0f,
        animationSpec = tween(RISE_ENTRANCE_MS, easing = LinearOutSlowInEasing),
        label = "riseRowAlpha",
    )
    val rise by animateDpAsState(
        targetValue = if (appeared) 0.dp else RISE_ENTRANCE_RISE_DP,
        animationSpec = tween(RISE_ENTRANCE_MS, easing = LinearOutSlowInEasing),
        label = "riseRowOffset",
    )
    this.graphicsLayer { translationY = rise.toPx() }.alpha(alpha)
}

private const val CHAR_STAGGER_MS = 26
private const val CHAR_SETTLE_MS = 500
private val CHAR_RISE_DP = 3.dp
private val CHAR_BLUR_DP = 4.dp

/**
 * One spell, rendered as one composable per character (spaces included) rather than a single
 * `Text` — so a multi-word spell keeps its spaces exactly as typed, and each character can carry
 * its own staggered settle rather than the whole string landing at once. Keyed on `word` and the
 * character's own index: a spell change is a fresh key, so every character replays its landing
 * rather than only the ones that happen to differ from the previous spell.
 */
@Composable
private fun SettlingWord(
    word: String,
    hue: Color,
    reduced: Boolean,
    baseDelayMs: Long,
    modifier: Modifier = Modifier,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        word.forEachIndexed { index, char ->
            key(word, index) {
                SettlingChar(
                    char = char,
                    hue = hue,
                    reduced = reduced,
                    delayMs = baseDelayMs + index * CHAR_STAGGER_MS,
                )
            }
        }
    }
}

/** One character's ~500ms fade-rise-deblur, delayed [delayMs] behind the word's own start. */
@Composable
private fun SettlingChar(char: Char, hue: Color, reduced: Boolean, delayMs: Long) {
    var settled by remember { mutableStateOf(reduced) }
    LaunchedEffect(Unit) {
        if (!reduced) {
            delay(delayMs)
            settled = true
        }
    }
    val duration = if (reduced) 0 else CHAR_SETTLE_MS
    val alpha by animateFloatAsState(
        targetValue = if (settled) 1f else 0f,
        animationSpec = tween(duration, easing = LinearOutSlowInEasing),
        label = "spellCharAlpha",
    )
    val rise by animateDpAsState(
        targetValue = if (settled) 0.dp else CHAR_RISE_DP,
        animationSpec = tween(duration, easing = LinearOutSlowInEasing),
        label = "spellCharRise",
    )
    // Modifier.blur no-ops below API 31 (see OrbitCore's own note on the same limitation) — the
    // fade and rise above already carry the settle on every supported device; the blur is the
    // part of "deblur" that only shows up on newer ones.
    val blurRadius by animateDpAsState(
        targetValue = if (settled) 0.dp else CHAR_BLUR_DP,
        animationSpec = tween(duration, easing = LinearOutSlowInEasing),
        label = "spellCharBlur",
    )
    Text(
        text = char.toString(),
        style = MaterialTheme.typography.bodyMedium,
        color = hue,
        modifier = Modifier
            .graphicsLayer { translationY = rise.toPx() }
            .blur(blurRadius)
            .alpha(alpha),
    )
}
