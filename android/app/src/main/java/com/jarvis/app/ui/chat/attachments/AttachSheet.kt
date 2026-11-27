package com.jarvis.app.ui.chat.attachments

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The `+` sheet's tray (design "Add sheet"). `ChatScreen` hosts this as a plain sibling BELOW
 * `ChatInputBar`, in the same bottom `Column` — the one that owns `imePadding()` for both
 * children. The nav bar's own footprint is never a padding call: a strip below both children is
 * painted rather than padded, sized off `navigationBars.getBottom() - ime.getBottom()`, which is
 * what lets the tray's own surface reach the physical bottom edge instead of stopping above it.
 * Wrapped in an `AnimatedVisibility` that grows it up from zero height, so this composable owns
 * no entrance animation and no inset of its own; the composer above it is pushed up (not covered)
 * the instant the tray enters composition.
 *
 * Non-modal: no scrim, nothing dims. The composer stays interactive with the tray open — tapping
 * the field, typing, even opening the slash menu with `/`, all behave exactly as if the tray
 * weren't there. Not a `Popup` (nothing here needs to float above the rest of the screen) and not
 * a `ModalBottomSheet` (that widget brings its own scrim and drag-to-dismiss, and a non-modal
 * tray wants neither). Dismiss paths are the `+`/`×` toggle, Back, and a tile's own selection —
 * there is no backdrop to tap outside of.
 *
 * One row, three equal tiles — **Gallery** (Android Photo Picker — photos and videos, no permission), **Camera**
 * (`CAMERA` + `FileProvider` capture), **Files** (SAF). No section label: with only one row and
 * no second section, a heading would be pure noise. The design's second section ("Do
 * something" — agent-command shortcuts) is deliberately not built: nothing wires those
 * commands yet, and shipping the row would be exactly the dead affordance §7b forbids.
 *
 * Each tile dismisses the tray before invoking its callback, so the picker/camera intent this
 * launches is never fighting the tray's own exit animation for the same frame.
 */
@Composable
fun AttachSheet(
    onDismissRequest: () -> Unit,
    onPickPhotos: () -> Unit,
    onCapturePhoto: () -> Unit,
    onPickFiles: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onDismissRequest)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .shadow(elevation = 16.dp, shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AttachTile(
            label = "Gallery",
            modifier = Modifier.weight(1f),
            onClick = { onDismissRequest(); onPickPhotos() },
            icon = { tint -> PhotosGlyph(tint, modifier = Modifier.size(23.dp)) },
        )
        AttachTile(
            label = "Camera",
            modifier = Modifier.weight(1f),
            onClick = { onDismissRequest(); onCapturePhoto() },
            icon = { tint -> CameraGlyph(tint, modifier = Modifier.size(23.dp)) },
        )
        AttachTile(
            label = "Files",
            modifier = Modifier.weight(1f),
            onClick = { onDismissRequest(); onPickFiles() },
            icon = { tint -> FilesGlyph(tint, modifier = Modifier.size(23.dp)) },
        )
    }
}

/**
 * One tile: a full-width icon square (accent tinted at 10% — the same derivation
 * `AppsEmptyContent`'s own accent tile already uses) above a bold, muted-token label. The whole
 * column is the tap target, well past the 48dp floor at this size.
 */
@Composable
private fun AttachTile(
    label: String,
    onClick: () -> Unit,
    icon: @Composable (tint: Color) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val colors = LocalJarvisColors.current
    Column(
        modifier = modifier.clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(accent.copy(alpha = 0.10f)),
            contentAlignment = Alignment.Center,
        ) {
            icon(accent)
        }
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = colors.textSecondary,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}
