package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

internal val FILE_CHIP_SHAPE = RoundedCornerShape(16.dp)
internal val FILE_CHIP_MAX_WIDTH = 290.dp
internal val FILE_ICON_SHAPE = RoundedCornerShape(10.dp)
internal val FILE_ICON_SIZE = 42.dp
internal val FILE_CHIP_BORDER_WIDTH = 1.dp

/** The reserved trailing slot every caller lays out identically — sized to the app's ≥48dp
 * touch-target floor regardless of whether [FileChipCard.trailingContent] draws a button, a
 * ring, or nothing at all; a caller's own `.clickable` belongs on the content it passes in
 * (forwarded the full slot as its own `modifier`), not on this reservation. */
internal val FILE_CHIP_TRAILING_SLOT_SIZE = 48.dp

/**
 * The one card every file/document chip in this app renders as — a rounded, type-tinted,
 * bordered chip with a filename and a meta line — shared by [FileAttachmentCell] (received, and
 * the same composable again for a sent chip with no download step) and
 * `PendingFileAttachmentCell` (still uploading). The three drifted into visibly different sizes
 * before this existed, because each had its own hand-copied layout; this owns the one copy of
 * every value that must stay identical across them: shape, background, border, padding, the icon
 * badge, the text styling, and — the part that actually caused the drift — the `weight(1f)` text
 * column and the [FILE_CHIP_TRAILING_SLOT_SIZE] reservation that pin the chip to one fixed width
 * regardless of filename length or which caller is drawing it.
 *
 * **Every visual value here is the shipped received chip's own** — that is the one call site
 * every other one has to match, never the other way round. [isOutbound] is the one exception:
 * it picks the fill ([attachmentSurfaceFor]), the same role signal every other attachment
 * surface in the app now carries; everything else — shape, border, padding, icon badge, text
 * styling — stays identical regardless of role.
 *
 * The differing part per caller is never a flag this card branches on:
 * - [rowModifier] is the caller's own tap/dim behaviour — a click chain, an alpha while
 *   uploading, or nothing — appended to the card's own shape/background/border chain, in the
 *   same position [FileAttachmentCell]'s original `chipClickModifier` occupied.
 * - [trailingContent] fills the reserved slot — a download button, a progress ring, or nothing.
 * - [overlayContent], a sibling of the row rather than a child of it, is for a whole-chip scrim
 *   (a retry overlay, an upload ring) — declared `BoxScope` so a caller sizes it with
 *   `Modifier.matchParentSize()` against this card's own resolved size, never a fixed size of
 *   its own guessed at from outside.
 */
@Composable
internal fun FileChipCard(
    typeLabel: String,
    typeTint: FileTypeTint,
    displayName: String,
    metaText: String,
    modifier: Modifier = Modifier,
    isOutbound: Boolean = false,
    rowModifier: Modifier = Modifier,
    trailingContent: @Composable () -> Unit = {},
    overlayContent: @Composable BoxScope.() -> Unit = {},
) {
    val colors = LocalJarvisColors.current
    val (iconSurface, iconOn) = when (typeTint) {
        FileTypeTint.PDF -> colors.fileTintPdfSurface to colors.fileTintPdfOn
        FileTypeTint.VIDEO -> colors.fileTintVideoSurface to colors.fileTintVideoOn
        FileTypeTint.GENERIC -> colors.chipBackground to colors.textSecondary
    }

    // No width/height of its own — [overlayContent]'s own `matchParentSize()` depends on this
    // Box being sized purely from the Row below, never from an explicit constraint set here.
    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .widthIn(max = FILE_CHIP_MAX_WIDTH)
                .clip(FILE_CHIP_SHAPE)
                .background(attachmentSurfaceFor(isOutbound))
                .border(FILE_CHIP_BORDER_WIDTH, colors.borderCard, FILE_CHIP_SHAPE)
                .then(rowModifier)
                .padding(13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(FILE_ICON_SIZE).clip(FILE_ICON_SHAPE).background(iconSurface),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = typeLabel,
                    color = iconOn,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // weight(1f) — fill = true, the default: this is what makes the Row (and so the
            // whole chip) claim the full width up to FILE_CHIP_MAX_WIDTH regardless of filename
            // length, which is what pins the trailing slot below to the chip's actual trailing
            // edge and gives the filename a stable box to ellipsize against — the exact
            // mechanism whose absence in one caller and presence in another is what let them
            // drift to different widths before this card existed.
            Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
                Text(
                    text = displayName,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(text = metaText, fontSize = 12.sp, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            // The one slot every caller lays out identically — left empty rather than omitted
            // when there is nothing to show, which is what keeps the chip's width and trailing
            // edge constant across every state and every caller.
            Box(
                modifier = Modifier.padding(start = 8.dp).size(FILE_CHIP_TRAILING_SLOT_SIZE),
                contentAlignment = Alignment.Center,
            ) {
                trailingContent()
            }
        }
        overlayContent()
    }
}
