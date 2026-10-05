package com.jarvis.app.ui.apps.collections

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.ui.apps.CompactPill
import com.jarvis.app.ui.theme.JarvisColors
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CHIP_SHAPE = RoundedCornerShape(percent = 50)
private val LABEL_SHAPE = RoundedCornerShape(6.dp)

/** Each side reads by its own first strong character: Hebrew and Latin text share one list. */
private val CONTENT_DIRECTION = TextStyle(textDirection = TextDirection.Content)

/** A heading over a group, with how many rows it holds. */
@Composable
fun GroupHeading(heading: String, count: Int, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, bottom = 7.dp),
    ) {
        Text(
            text = heading.uppercase(),
            style = CONTENT_DIRECTION,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.8.sp,
            color = colors.textTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp),
        )
        Text(
            text = count.toString(),
            fontSize = 11.5.sp,
            color = colors.textQuaternary,
        )
    }
}

/** One group's rows as a single card, divided by hairlines. */
@Composable
fun GroupCard(
    items: List<CollectionItemDto>,
    extrasOf: (CollectionItemDto) -> RowExtras,
    mutedOf: (CollectionItemDto) -> Boolean,
    struckOf: (CollectionItemDto) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val shape = RoundedCornerShape(CARD_RADIUS)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderCard, shape)
            .padding(start = 13.dp, end = 10.dp),
    ) {
        items.forEachIndexed { index, item ->
            if (index > 0) HorizontalDivider(color = colors.borderDivider)
            ItemRow(item, extrasOf(item), muted = mutedOf(item), struck = struckOf(item))
        }
    }
}

/**
 * One item: its title, then its chips, with the money figure at the far edge.
 *
 * It takes no tap: a row has nothing to open, and a row that looked pressable and did nothing
 * would be the screen lying about itself. The one control on it is a link
 * chip, which really does open the browser.
 */
@Composable
private fun ItemRow(
    item: CollectionItemDto,
    extras: RowExtras,
    muted: Boolean,
    struck: Boolean,
) {
    val colors = LocalJarvisColors.current
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = CONTENT_DIRECTION,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.2).sp,
                color = if (muted) colors.textSecondary else MaterialTheme.colorScheme.onSurface,
                textDecoration = if (struck) TextDecoration.LineThrough else null,
                modifier = Modifier.fillMaxWidth(),
            )
            if (extras.state != null || extras.chips.isNotEmpty()) {
                ChipRow(extras, colors)
            }
        }
        extras.money?.let { money ->
            Text(
                text = money,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.2).sp,
                color = if (muted) colors.textSecondary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(extras: RowExtras, colors: JarvisColors) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 6.dp),
    ) {
        extras.state?.let { StateChip(it, colors) }
        extras.chips.forEach { chip ->
            when (chip) {
                is RowChip.Plain -> Text(
                    text = chip.text,
                    style = CONTENT_DIRECTION,
                    fontSize = 12.5.sp,
                    color = colors.textSecondary,
                )
                is RowChip.Rating -> Text(
                    text = chip.text,
                    fontSize = 13.sp,
                    letterSpacing = 1.sp,
                    color = colors.warning,
                )
                is RowChip.Choice -> LabelChip(
                    text = chip.text.uppercase(),
                    foreground = colors.textSecondary,
                    background = colors.chipBackground,
                    fontSize = 10.sp,
                    weight = FontWeight.Black,
                    tracking = 0.8.sp,
                )
                is RowChip.Tag -> TagPill(chip.text, chip.active, colors)
                is RowChip.Link -> LinkChip(chip, colors)
            }
        }
    }
}

/**
 * A custom state's label. Where it sits on the way to closed picks the colour, and the words
 * say the rest — the colour is never the only signal.
 */
@Composable
private fun StateChip(label: StateLabel, colors: JarvisColors) {
    val (foreground, tint) = when (label.tone) {
        StateTone.Positive -> colors.success to colors.success
        StateTone.Neutral -> colors.textSecondary to colors.textSecondary
        StateTone.Caution -> colors.onWarningSurface to colors.warning
    }
    LabelChip(
        text = label.text,
        foreground = foreground,
        background = tint.copy(alpha = 0.12f),
        fontSize = 11.5.sp,
        weight = FontWeight.ExtraBold,
        tracking = 0.sp,
    )
}

@Composable
private fun LabelChip(
    text: String,
    foreground: Color,
    background: Color,
    fontSize: TextUnit,
    weight: FontWeight,
    tracking: TextUnit,
) {
    Text(
        text = text,
        style = CONTENT_DIRECTION,
        fontSize = fontSize,
        fontWeight = weight,
        letterSpacing = tracking,
        color = foreground,
        maxLines = 1,
        modifier = Modifier
            .clip(LABEL_SHAPE)
            .background(background)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    )
}

/**
 * A tag on a row. Drawn selected when it is the filter applied, so the row says why it is in
 * the list. It takes no tap: filtering happens in the strip above the list.
 */
@Composable
private fun TagPill(text: String, active: Boolean, colors: JarvisColors) {
    val accent = MaterialTheme.colorScheme.primary
    Text(
        text = text,
        style = CONTENT_DIRECTION,
        fontSize = 12.sp,
        fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Bold,
        color = if (active) accent else colors.iconPrimary,
        maxLines = 1,
        modifier = Modifier
            .clip(CHIP_SHAPE)
            .background(if (active) accent.copy(alpha = 0.12f) else colors.chipBackground)
            .border(1.dp, if (active) accent.copy(alpha = 0.3f) else colors.borderCard, CHIP_SHAPE)
            .padding(horizontal = 8.dp, vertical = 1.5.dp),
    )
}

/**
 * A link to the browser. The shared pill already carries the 48 dp target and the press
 * feedback moved back onto the pill, so nothing here repeats either half of that rule.
 */
@Composable
private fun LinkChip(chip: RowChip.Link, colors: JarvisColors) {
    val uriHandler = LocalUriHandler.current
    CompactPill(
        text = chip.text,
        onClick = { uriHandler.openUri(chip.url) },
        colors = colors,
        contentColor = MaterialTheme.colorScheme.primary,
    )
}
