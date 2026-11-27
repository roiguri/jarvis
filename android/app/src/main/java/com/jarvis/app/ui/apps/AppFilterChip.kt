package com.jarvis.app.ui.apps

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CHIP_SHAPE = RoundedCornerShape(percent = 50)
private val CHIP_TARGET_HEIGHT = 48.dp
private const val LIFT_SHADOW_ALPHA = 0.5f

/**
 * A one-word chip in a row of them, drawn selected or not.
 *
 * The invisible box is what the tap lands on, 48 dp tall; the drawn pill inside it is much
 * shorter, so the press feedback is put back on the pill by hand — left on the box it would
 * paint the target's rectangle instead of the control. What *selected* means is the
 * caller's: a day's open description, or the filter currently applied.
 *
 * [elevation] lifts the pill with a soft shadow, for a chip that floats over content rather than
 * sitting in a row of its own. It is drawn from the pill's own shape — never the target's
 * rectangle — and zero, the default, draws nothing.
 */
@Composable
fun AppFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    elevation: Dp = 0.dp,
) {
    val colors = LocalJarvisColors.current
    val interactions = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .clickable(interactionSource = interactions, indication = null, onClick = onClick)
            .height(CHIP_TARGET_HEIGHT)
            .wrapContentHeight(Alignment.CenterVertically),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.1).sp,
            color = if (selected) {
                MaterialTheme.colorScheme.onBackground
            } else {
                colors.iconPrimary
            },
            maxLines = 1,
            modifier = Modifier
                .then(
                    if (elevation > 0.dp) {
                        val shadow = MaterialTheme.colorScheme.onBackground.copy(alpha = LIFT_SHADOW_ALPHA)
                        Modifier.shadow(elevation, CHIP_SHAPE, clip = false, ambientColor = shadow, spotColor = shadow)
                    } else {
                        Modifier
                    },
                )
                .clip(CHIP_SHAPE)
                // Under a lifted chip the page colour goes first, so the layer that carries the
                // shadow is opaque: a selected chip's own fill is translucent, and a translucent
                // layer derives its shadow from the label's alpha, which ghosts the text.
                .then(if (elevation > 0.dp) Modifier.background(MaterialTheme.colorScheme.background) else Modifier)
                .background(if (selected) colors.chipBackground else MaterialTheme.colorScheme.surface)
                .border(
                    1.dp,
                    if (selected) colors.travelUndatedBorder else colors.travelChipBorder,
                    CHIP_SHAPE,
                )
                .indication(interactions, ripple())
                .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}
