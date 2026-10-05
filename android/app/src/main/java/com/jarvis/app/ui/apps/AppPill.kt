package com.jarvis.app.ui.apps

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.JarvisColors

/**
 * A small pill with a full-size touch target around it.
 *
 * **The minimum height goes on the box, never on the pill.** Put it on the pill and the
 * drawn shape inflates to 48dp tall around a couple of words, which at a fully rounded
 * corner reads as a blob rather than a control.
 *
 * **The press feedback has to be moved back onto the pill by hand, or it inherits the
 * target's bounds instead.** A touch target larger than its control is only half the
 * pattern: `clickable` draws its indication over whatever it is attached to, so leaving
 * the default here paints a 48dp rectangle around a 30dp pill — the same blob the height
 * rule exists to prevent, appearing only on press. The interaction source is shared so
 * the box still owns the gesture, while `indication` renders on the clipped shape.
 *
 * [maxTextWidth] caps the label to one line with an ellipsis, for text that is not the pill's
 * own to bound — a host name the agent supplied. [trailingText] is drawn after the label and is
 * never the part that gets cut: it is measured first, so a cap shortens the label and leaves it
 * showing. Both default to the pill's plain behaviour. The capped label is a weighted child, so
 * the pill needs a parent with a bounded width: in an unbounded row (a horizontal scroll, a
 * `LazyRow`) the label collapses.
 */
@Composable
fun CompactPill(
    text: String,
    onClick: () -> Unit,
    colors: JarvisColors,
    modifier: Modifier = Modifier,
    contentColor: Color = colors.textSecondary,
    @DrawableRes trailingIcon: Int? = null,
    trailingText: String? = null,
    maxTextWidth: Dp = Dp.Unspecified,
) {
    val interactions = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .clickable(
                interactionSource = interactions,
                indication = null,
                onClick = onClick,
            )
            .heightIn(min = 48.dp)
            .wrapContentHeight(Alignment.CenterVertically),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(colors.chipBackground)
                .indication(interactions, ripple())
                // The trailing glyph is inset less than the text is: a chevron's own bounds
                // carry whitespace the letters do not, so equal padding reads lopsided.
                .padding(start = 13.dp, top = 7.dp, end = if (trailingIcon == null) 13.dp else 9.dp, bottom = 7.dp),
        ) {
            val capped = maxTextWidth != Dp.Unspecified
            Text(
                text = text,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.ExtraBold,
                color = contentColor,
                maxLines = if (capped) 1 else Int.MAX_VALUE,
                overflow = if (capped) TextOverflow.Ellipsis else TextOverflow.Clip,
                modifier = if (capped) Modifier.weight(1f, fill = false).widthIn(max = maxTextWidth) else Modifier,
            )
            if (trailingText != null) {
                Text(
                    text = trailingText,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = contentColor,
                    maxLines = 1,
                )
            }
            if (trailingIcon != null) {
                Icon(
                    painter = painterResource(trailingIcon),
                    // Decorative: the pill's own words say what it does.
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.padding(start = 5.dp).size(13.dp),
                )
            }
        }
    }
}
