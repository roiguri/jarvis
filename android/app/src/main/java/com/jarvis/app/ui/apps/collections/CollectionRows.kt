package com.jarvis.app.ui.apps.collections

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.ui.apps.CompactPill
import com.jarvis.app.ui.theme.JarvisColors
import com.jarvis.app.ui.theme.LocalJarvisColors

private val LINK_MAX_WIDTH = 150.dp
private const val LINGER_ALPHA = 0.55f
private const val FLASH_ALPHA = 0.10f
private const val FLASH_FADE_MILLIS = 600
private val CHECK_BOX_SIZE = 22.dp
private val CHECK_TARGET = 48.dp
private val CHECK_RIPPLE = 20.dp


/** The title's line height. The checkbox is centred on a box this tall, whatever the font scale. */
private val TITLE_LINE_HEIGHT = 20.sp
private val ROW_PADDING = 12.dp
private val CHECK_SHAPE = RoundedCornerShape(7.dp)
private val ROW_START = 13.dp
private val ROW_END = 10.dp
private val LEADING_THUMB_SIZE = 46.dp
private val LEADING_THUMB_SHAPE = RoundedCornerShape(11.dp)
private val VISUAL_CARD_SHAPE = RoundedCornerShape(16.dp)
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

/**
 * The checkbox a row draws. [checked] is what to show, which can be a write still on its way;
 * [enabled] is false where the collection cannot be edited, and the box is then drawn but takes
 * no touch.
 */
data class RowCheck(val checked: Boolean, val enabled: Boolean, val onToggle: () -> Unit)

/** One group's rows as a single card, divided by hairlines (Compact list layout). */
@Composable
fun GroupCard(
    items: List<CollectionItemDto>,
    extrasOf: (CollectionItemDto) -> RowExtras,
    mutedOf: (CollectionItemDto) -> Boolean,
    struckOf: (CollectionItemDto) -> Boolean,
    checkOf: (CollectionItemDto) -> RowCheck?,
    dimmedOf: (CollectionItemDto) -> Boolean,
    flashedId: Int?,
    flash: FlashTarget,
    onOpen: (CollectionItemDto) -> Unit,
    modifier: Modifier = Modifier,
    hasFileColumn: Boolean = false,
    resolvedFiles: Map<String, FileResolution> = emptyMap(),
    baseUrl: String? = null,
    imageLoader: ImageLoader? = null,
    onRequestFile: (String, Boolean) -> Unit = { _, _ -> },
    onOpenMedia: (CollectionItemDto, String) -> Unit = { _, _ -> },
) {
    val colors = LocalJarvisColors.current
    val shape = RoundedCornerShape(CARD_RADIUS)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderCard, shape),
    ) {
        items.forEachIndexed { index, item ->
            val check = checkOf(item)
            if (index > 0) {
                val dividerStart = when {
                    hasFileColumn && check != null -> 96.dp
                    hasFileColumn -> 68.dp
                    else -> ROW_START
                }
                HorizontalDivider(
                    color = colors.borderDivider,
                    modifier = Modifier.padding(start = dividerStart, end = ROW_END),
                )
            }
            ItemRow(
                item = item,
                extras = extrasOf(item),
                muted = mutedOf(item),
                struck = struckOf(item),
                check = check,
                dimmed = dimmedOf(item),
                flashed = item.itemId == flashedId,
                flash = flash,
                onClick = { onOpen(item) },
                hasFileColumn = hasFileColumn,
                resolvedFiles = resolvedFiles,
                baseUrl = baseUrl,
                imageLoader = imageLoader,
                onRequestFile = onRequestFile,
                onOpenMedia = { fileId -> onOpenMedia(item, fileId) },
            )
        }
    }
}

/** One group's items as individual breathing cards with 1/2/3+ top photo banners (Visual cards layout). */
@Composable
fun GroupVisualCards(
    items: List<CollectionItemDto>,
    extrasOf: (CollectionItemDto) -> RowExtras,
    mutedOf: (CollectionItemDto) -> Boolean,
    struckOf: (CollectionItemDto) -> Boolean,
    checkOf: (CollectionItemDto) -> RowCheck?,
    dimmedOf: (CollectionItemDto) -> Boolean,
    flashedId: Int?,
    flash: FlashTarget,
    onOpen: (CollectionItemDto) -> Unit,
    resolvedFiles: Map<String, FileResolution>,
    baseUrl: String?,
    imageLoader: ImageLoader,
    onRequestFile: (String, Boolean) -> Unit,
    onOpenMedia: (CollectionItemDto, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        items.forEach { item ->
            val extras = extrasOf(item)
            val muted = mutedOf(item)
            val struck = struckOf(item)
            val check = checkOf(item)
            val dimmed = dimmedOf(item)
            val flashed = item.itemId == flashedId
            val wash by animateFloatAsState(if (flashed) FLASH_ALPHA else 0f, tween(FLASH_FADE_MILLIS), label = "cardFlash")
            val flashColor = MaterialTheme.colorScheme.primary
            val lineHeight = with(LocalDensity.current) { TITLE_LINE_HEIGHT.toDp() }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (flashed) {
                            Modifier
                                .bringIntoViewRequester(flash.requester)
                                .onSizeChanged { flash.rowHeightPx = it.height }
                        } else {
                            Modifier
                        },
                    )
                    .alpha(if (dimmed) LINGER_ALPHA else 1f)
                    .clip(VISUAL_CARD_SHAPE)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, colors.borderCard, VISUAL_CARD_SHAPE)
                    .drawBehind { drawRect(flashColor.copy(alpha = wash)) }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(),
                        role = Role.Button,
                        onClick = { onOpen(item) },
                    ),
            ) {
                if (extras.media.isNotEmpty()) {
                    VisualCardMediaBanner(
                        media = extras.media,
                        resolvedFiles = resolvedFiles,
                        baseUrl = baseUrl,
                        imageLoader = imageLoader,
                        onRequestFile = onRequestFile,
                        onOpenMedia = { fileId -> onOpenMedia(item, fileId) },
                    )
                }
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = if (check != null) 0.dp else ROW_START,
                            end = ROW_END,
                            top = if (check != null) checkRowPadding(lineHeight) else ROW_PADDING,
                            bottom = if (check != null) checkRowPadding(lineHeight) else ROW_PADDING,
                        ),
                ) {
                    if (check != null) ItemCheckbox(check, lineHeight)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = if (check != null) CHECKED_TITLE else CONTENT_DIRECTION,
                            fontSize = 15.sp,
                            lineHeight = TITLE_LINE_HEIGHT,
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
                            modifier = Modifier.padding(start = 10.dp, top = 1.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VisualCardMediaBanner(
    media: List<RowMediaItem>,
    resolvedFiles: Map<String, FileResolution>,
    baseUrl: String?,
    imageLoader: ImageLoader,
    onRequestFile: (String, Boolean) -> Unit,
    onOpenMedia: (String) -> Unit,
) {
    val tileShape = RoundedCornerShape(0.dp)
    when (media.size) {
        1 -> {
            val first = media[0]
            CollectionVisualTile(
                file = first.file,
                resolution = resolvedFiles[first.file.id],
                baseUrl = baseUrl,
                imageLoader = imageLoader,
                onRequestFile = onRequestFile,
                onClick = { onOpenMedia(first.file.id) },
                shape = tileShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(124.dp),
            )
        }
        2 -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(118.dp),
            ) {
                media.forEach { entry ->
                    CollectionVisualTile(
                        file = entry.file,
                        resolution = resolvedFiles[entry.file.id],
                        baseUrl = baseUrl,
                        imageLoader = imageLoader,
                        onRequestFile = onRequestFile,
                        onClick = { onOpenMedia(entry.file.id) },
                        shape = tileShape,
                        badgeText = entry.fieldName,
                        modifier = Modifier
                            .weight(1f)
                            .height(118.dp),
                    )
                }
            }
        }
        else -> {
            val first = media[0]
            val second = media[1]
            val overflow = media.size - 2
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(122.dp),
            ) {
                CollectionVisualTile(
                    file = first.file,
                    resolution = resolvedFiles[first.file.id],
                    baseUrl = baseUrl,
                    imageLoader = imageLoader,
                    onRequestFile = onRequestFile,
                    onClick = { onOpenMedia(first.file.id) },
                    shape = tileShape,
                    badgeText = first.fieldName,
                    modifier = Modifier
                        .weight(2f)
                        .height(122.dp),
                )
                CollectionVisualTile(
                    file = second.file,
                    resolution = resolvedFiles[second.file.id],
                    baseUrl = baseUrl,
                    imageLoader = imageLoader,
                    onRequestFile = onRequestFile,
                    onClick = { onOpenMedia(second.file.id) },
                    shape = tileShape,
                    overflowCount = overflow,
                    modifier = Modifier
                        .weight(1f)
                        .height(122.dp),
                )
            }
        }
    }
}

/**
 * One item: its title, then its chips, with the money figure at the far edge. Tapping it opens
 * the item's sheet.
 *
 * The whole row is the touch target and clears 48 dp on its own content, so the ripple sits on
 * the clipped card around it with nothing to move back. The link chip inside takes its own
 * taps first: it opens the browser and never the sheet.
 */
@Composable
private fun ItemRow(
    item: CollectionItemDto,
    extras: RowExtras,
    muted: Boolean,
    struck: Boolean,
    check: RowCheck?,
    dimmed: Boolean,
    flashed: Boolean,
    flash: FlashTarget,
    onClick: () -> Unit,
    hasFileColumn: Boolean,
    resolvedFiles: Map<String, FileResolution>,
    baseUrl: String?,
    imageLoader: ImageLoader?,
    onRequestFile: (String, Boolean) -> Unit,
    onOpenMedia: (String) -> Unit,
) {
    val colors = LocalJarvisColors.current
    // A row just added is washed with the accent for a moment, so it can be found in the list.
    val wash by animateFloatAsState(if (flashed) FLASH_ALPHA else 0f, tween(FLASH_FADE_MILLIS), label = "rowFlash")
    val flashColor = MaterialTheme.colorScheme.primary
    // The first line's height at the current font scale, which the checkbox is centred on.
    val lineHeight = with(LocalDensity.current) { TITLE_LINE_HEIGHT.toDp() }
    val verticalPadding = if (check != null) checkRowPadding(lineHeight) else ROW_PADDING
    Row(
        verticalAlignment = if (hasFileColumn) Alignment.CenterVertically else Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (flashed) {
                    Modifier
                        .bringIntoViewRequester(flash.requester)
                        .onSizeChanged { flash.rowHeightPx = it.height }
                } else {
                    Modifier
                },
            )
            .drawBehind { drawRect(flashColor.copy(alpha = wash)) }
            .alpha(if (dimmed) LINGER_ALPHA else 1f)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                role = Role.Button,
                onClick = onClick,
            )
            // The checkbox's own target brings the row's start inset with it, and its overhang
            // above and below the first line is covered by the vertical padding.
            .padding(
                start = if (check != null) 0.dp else ROW_START,
                end = ROW_END,
                top = verticalPadding,
                bottom = verticalPadding,
            ),
    ) {
        if (check != null) ItemCheckbox(check, lineHeight)
        if (hasFileColumn) {
            val hero = extras.media.firstOrNull()
            if (hero != null && imageLoader != null) {
                CollectionVisualTile(
                    file = hero.file,
                    resolution = resolvedFiles[hero.file.id],
                    baseUrl = baseUrl,
                    imageLoader = imageLoader,
                    onRequestFile = onRequestFile,
                    onClick = { onOpenMedia(hero.file.id) },
                    shape = LEADING_THUMB_SHAPE,
                    overflowCount = (extras.media.size - 1).coerceAtLeast(0),
                    compact = true,
                    modifier = Modifier
                        .padding(end = 11.dp)
                        .size(LEADING_THUMB_SIZE),
                )
            } else {
                // Subtle placeholder preserves vertical title alignment across sparse-image lists.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .padding(end = 11.dp)
                        .size(LEADING_THUMB_SIZE)
                        .clip(LEADING_THUMB_SHAPE)
                        .background(colors.chipBackground),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(colors.textQuaternary.copy(alpha = 0.5f)),
                    )
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                // With a checkbox beside it the glyphs are centred in the line box, so the box
                // centred on that line sits level with the text and not with its ascent.
                style = if (check != null) CHECKED_TITLE else CONTENT_DIRECTION,
                fontSize = 15.sp,
                lineHeight = TITLE_LINE_HEIGHT,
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
                modifier = Modifier.padding(start = 10.dp, top = 1.dp),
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
                is RowChip.Choice -> ChoiceChip(chip.text, colors)
                is RowChip.Tag -> TagPill(chip.text, chip.active, colors)
                is RowChip.Link -> LinkChip(chip, colors)
                is RowChip.File -> FileRowToken(chip, colors)
            }
        }
    }
}

/**
 * A custom state's label. Where it sits on the way to closed picks the colour, and the words
 * say the rest — the colour is never the only signal.
 */
@Composable
internal fun StateChip(label: StateLabel, colors: JarvisColors) {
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

/** A choice field's value: a small uppercase label, neutral because no choice outranks another. */
@Composable
internal fun ChoiceChip(text: String, colors: JarvisColors) {
    LabelChip(
        text = text.uppercase(),
        foreground = colors.textSecondary,
        background = colors.chipBackground,
        fontSize = 10.sp,
        weight = FontWeight.Black,
        tracking = 0.8.sp,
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
internal fun TagPill(text: String, active: Boolean, colors: JarvisColors) {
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

@Composable
private fun FileRowToken(chip: RowChip.File, colors: JarvisColors) {
    val f = chip.file
    if (!f.isAvailable) {
        val stateWord = if (f.state == "expired") "expired" else "removed"
        Text(
            text = "${chip.label} $stateWord",
            fontSize = 12.sp,
            color = colors.textTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        return
    }
    val glyph = if (f.isAudio) "♪" else "▪"
    Text(
        text = "$glyph ${chip.label}",
        fontSize = 12.5.sp,
        color = colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * A link to the browser. The shared pill already carries the 48 dp target and the press
 * feedback moved back onto the pill, so nothing here repeats either half of that rule.
 */
@Composable
internal fun LinkChip(chip: RowChip.Link, colors: JarvisColors) {
    val uriHandler = LocalUriHandler.current
    CompactPill(
        text = chip.domain,
        onClick = { uriHandler.openUri(chip.url) },
        colors = colors,
        contentColor = MaterialTheme.colorScheme.primary,
        // The host is the agent's to name and can be any length, so it is cut with an ellipsis
        // while the arrow after it stays.
        trailingText = " ↗",
        maxTextWidth = LINK_MAX_WIDTH,
    )
}

/**
 * The row's checkbox: a [CHECK_BOX_SIZE] drawn box inside a [CHECK_TARGET] touch box.
 *
 * **Both halves of the rule, as a pair.** The target is the invisible box around the drawn one,
 * with no indication of its own; the press is drawn on the drawn box from the same interaction
 * source, as a circle, so it neither paints the target's rectangle at rest nor on press. The
 * target reports only the title's first line height and overhangs it — centred on that line,
 * so the box sits beside line one however many the title has — so the row is not made 48 dp
 * taller to hold a control 22 dp tall — the same arrangement `SegmentedSwitch` uses, and it
 * likewise must not sit under a parent that clips its overhang. The press takes no part in
 * the row's own tap, which opens the sheet.
 */
@Composable
private fun ItemCheckbox(check: RowCheck, lineHeight: Dp) {
    val colors = LocalJarvisColors.current
    val interactions = remember { MutableInteractionSource() }
    val checked = check.checked
    val accent = MaterialTheme.colorScheme.primary
    val fill = when {
        !checked -> Color.Transparent
        check.enabled -> accent
        else -> colors.textQuaternary
    }
    val outline = if (check.enabled) colors.textQuaternary else colors.borderCard

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val line = lineHeight.roundToPx()
                layout(placeable.width, line) { placeable.place(0, checkTargetTop(placeable.height, line)) }
            }
            .clickable(
                interactionSource = interactions,
                indication = null,
                enabled = check.enabled,
                role = Role.Checkbox,
                onClick = check.onToggle,
            )
            .size(CHECK_TARGET),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(CHECK_BOX_SIZE)
                .indication(interactions, ripple(bounded = false, radius = CHECK_RIPPLE))
                .clip(CHECK_SHAPE)
                .background(fill)
                .then(if (checked) Modifier else Modifier.border(2.dp, outline, CHECK_SHAPE)),
        ) {
            if (checked) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    // Decorative: the state is carried by the checkbox's own semantics.
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

/** The text style of a title that has a checkbox beside it: glyphs centred in the line box. */
private val CHECKED_TITLE = TextStyle(
    textDirection = TextDirection.Content,
    lineHeightStyle = LineHeightStyle(alignment = LineHeightStyle.Alignment.Center, trim = LineHeightStyle.Trim.None),
)

/**
 * Where the touch target's top edge sits relative to the first line's top: negative, so the target
 * overhangs the line equally above and below and its centre — the drawn box's centre — is the
 * line's centre.
 */
internal fun checkTargetTop(targetPx: Int, linePx: Int): Int = (linePx - targetPx) / 2

/**
 * The row's vertical padding when it has a checkbox: at least the usual, and at least the
 * target's overhang beyond the first line, so the card's clip never cuts a target. A taller line
 * (a larger font) needs less.
 */
internal fun checkRowPadding(lineHeight: Dp): Dp = maxOf(ROW_PADDING, (CHECK_TARGET - lineHeight) / 2)
