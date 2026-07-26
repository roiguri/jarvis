package com.jarvis.app.ui.chat.attachments

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.chat.COMPOSER_HORIZONTAL_INSET
import com.jarvis.app.ui.theme.LocalJarvisColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DOCUMENT_CHIP_SHAPE = RoundedCornerShape(16.dp)
private val DOCUMENT_CHIP_MAX_WIDTH = 250.dp
private val DOCUMENT_ICON_SHAPE = RoundedCornerShape(10.dp)
private val DOCUMENT_ICON_SIZE = 42.dp
private val DOCUMENT_REMOVE_ICON_SIZE = 14.dp

/**
 * The composer's own staged-document row (design "Jarvis Chat - Attachments", the document
 * chip) — docked above [com.jarvis.app.ui.chat.ChatInputBar]'s pill, one [DocumentChip] per Files
 * pick. **The chip itself is mocked in full; only this row is new** — the design has no
 * multi-pick case, so several chips simply scroll horizontally rather than narrowing to fit: a
 * `LazyRow`, not a shrink, is what "do not restyle the chip to make several fit" means in code.
 */
@Composable
internal fun DocumentChipRow(
    documents: List<PickedFile>,
    onRemove: (localId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = COMPOSER_HORIZONTAL_INSET),
    ) {
        items(documents, key = { it.attachment.localId }) { picked ->
            DocumentChip(picked = picked, onRemove = { onRemove(picked.attachment.localId) })
        }
    }
}

/**
 * One staged document: a type-tinted ext badge, the filename (bold, single-line, ellipsized), a
 * meta line, and a ✕ — [minimumInteractiveComponentSize] on the ✕ is what clears the ≥48dp
 * touch-target floor despite its own glyph drawing much smaller, the same technique the preview's
 * own thumbnail-strip remove badge already uses. The meta line is `size · date` only when the
 * provider actually reported a last-modified time; otherwise it drops the date rather than
 * showing something else in its place (see [PickedFile.lastModified]).
 */
@Composable
private fun DocumentChip(picked: PickedFile, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val attachment = picked.attachment

    val typeInfo = remember(attachment.mimeType, attachment.displayName) {
        fileTypeInfo(attachment.mimeType, attachment.displayName)
    }
    val displayName = remember(attachment.displayName, typeInfo) {
        displayFileName(attachment.displayName, typeInfo.label)
    }
    val sizeLabel = remember(attachment.sizeBytes) { formatAttachmentSize(attachment.sizeBytes) }
    // The provider's own last-modified date — null whenever it didn't report one (most SAF
    // providers don't), in which case this omits the date rather than showing pick-time as if it
    // were the same fact: the same "size · TYPE" fallback the confirmed inbound chip already uses.
    val dateLabel = remember(picked.lastModified) { picked.lastModified?.let(::formatLastModified) }
    val metaLabel = when {
        sizeLabel != null && dateLabel != null -> "$sizeLabel · $dateLabel"
        dateLabel != null -> dateLabel
        sizeLabel != null -> "$sizeLabel · ${typeInfo.label}"
        else -> typeInfo.label
    }

    val (iconSurface, iconOn) = when (typeInfo.tint) {
        FileTypeTint.PDF -> colors.fileTintPdfSurface to colors.fileTintPdfOn
        FileTypeTint.VIDEO -> colors.fileTintVideoSurface to colors.fileTintVideoOn
        FileTypeTint.GENERIC -> colors.chipBackground to colors.textSecondary
    }

    Row(
        modifier = modifier
            .widthIn(max = DOCUMENT_CHIP_MAX_WIDTH)
            .clip(DOCUMENT_CHIP_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderCard, DOCUMENT_CHIP_SHAPE)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(DOCUMENT_ICON_SIZE).clip(DOCUMENT_ICON_SHAPE).background(iconSurface),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = typeInfo.label,
                color = iconOn,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // weight(1f), fill = true: claims the chip's full width up to DOCUMENT_CHIP_MAX_WIDTH
        // regardless of filename length, the same reason FileAttachmentCell's own name/meta
        // column does — a stable box for the filename to ellipsize against, and a fixed trailing
        // edge for the ✕ rather than one that hugs a short name.
        Column(modifier = Modifier.padding(start = 10.dp).weight(1f)) {
            Text(
                text = displayName,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(text = metaLabel, fontSize = 11.sp, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }

        Box(
            modifier = Modifier
                .padding(start = 6.dp)
                .minimumInteractiveComponentSize()
                .clickable(role = Role.Button, onClickLabel = "Remove $displayName", onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(DOCUMENT_REMOVE_ICON_SIZE),
            )
        }
    }
}

/** The document's own last-modified date, day-precision with no year (a chip staged in the
 * composer never lives long enough to cross into needing one). */
private fun formatLastModified(lastModified: Instant): String =
    DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()).withZone(ZoneId.systemDefault()).format(lastModified)
