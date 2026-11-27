package com.jarvis.app.ui.chat.blocks

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The app's own touch-target floor, applied on both axes to a pill's tap box. **Both dimensions
 * matter:** a short agent-supplied label would otherwise clear the height floor on padding alone
 * while staying narrower than the width floor. */
private val BUTTON_MIN_TOUCH_HEIGHT = 48.dp
private val BUTTON_MIN_TOUCH_WIDTH = 48.dp

private val BUTTON_PADDING_HORIZONTAL = 16.dp
private val BUTTON_PADDING_VERTICAL = 9.dp

/**
 * One pill button — the tappable primitive every block kind's controls are built from. Its
 * *arrangement* is not here and should not come here: one kind draws two of these side by side,
 * another draws a single full-width one, and a row that suited either would fight the other.
 *
 * **The two boxes are a pair, and neither half works alone.** The outer box carries [onClick] and
 * the ≥48 dp floor on both axes but draws no indication of its own; the inner box — clipped to the
 * pill's own stadium — carries the ripple through a shared [MutableInteractionSource]. Drop the
 * outer box and the target shrinks to the drawn pill; drop the `indication = null` / inner
 * `indication` split and the press paints the whole invisible target rectangle instead of the
 * shape the eye sees. This codebase has got each half wrong separately, which is why they are
 * written together here once rather than re-derived per kind.
 *
 * A null [onClick] makes it inert **without changing its size**, so a row that swaps a live pill
 * for a committed one never moves the card's height.
 *
 * [fillWidth] stretches the *drawn* shape to the width the caller gives this pill, rather than
 * hugging its label. It is a property of the pill and not of the row above it: without it the
 * outer box would fill and the stadium inside would stay label-sized, leaving a full-width tap
 * target painted around a small button — the same target/shape mismatch the two boxes exist to
 * prevent, arriving from the other direction.
 */
@Composable
fun BlockPill(
    text: String,
    background: Color,
    contentColor: Color,
    fontWeight: FontWeight,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    fillWidth: Boolean = false,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val indication = LocalIndication.current
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = BUTTON_MIN_TOUCH_WIDTH, minHeight = BUTTON_MIN_TOUCH_HEIGHT)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
                .clip(RoundedCornerShape(percent = 50))
                .indication(interactionSource, indication)
                .background(background)
                .padding(horizontal = BUTTON_PADDING_HORIZONTAL, vertical = BUTTON_PADDING_VERTICAL),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = text, fontSize = 14.5.sp, fontWeight = fontWeight, color = contentColor)
        }
    }
}
