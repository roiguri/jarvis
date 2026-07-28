package com.jarvis.app.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The dimmed alpha a disabled selection-bar icon draws at —
 * [com.jarvis.app.ui.chat.attachments.MediaPreviewScreen]'s own inactive chrome uses the same
 * value, so "off" reads the same way across the attachment surfaces. */
private const val DISABLED_ICON_ALPHA = 0.38f

/**
 * The chat top bar's stand-in while a message selection is active: ✕ · count · Copy · Share, on
 * a solid accent field. [ChatScreen] swaps this in for [ChatTopBar] exactly while
 * [MessageSelection.isActive] holds, and dispatches [onExit] from both the ✕ here and the system
 * back gesture — the two collapse to the same `clear()`.
 *
 * Built on [ChatBar], the same base [ChatTopBar] renders inside — so this bar's height, its
 * `safeDrawing` inset handling, and its horizontal padding match `ChatTopBar`'s by construction,
 * and the swap between the two never jumps the thread beneath the status bar or, in landscape,
 * the display cutout. [ChatBar]'s own `Row` arranges its direct children `SpaceBetween` — the
 * same shape [ChatTopBar] uses for its own leading group and trailing button — so the ✕+count
 * group and a Copy+Share group are the only two children here, pushed to opposite ends with no
 * extra spacer needed; Copy and Share sit together inside their own group so `SpaceBetween`
 * cannot drift one of them into the middle of the bar.
 *
 * [copyEnabled] and [shareEnabled] are siblings, the same shape for the same reason: each is
 * false exactly when its action has nothing real to act on — Copy when the selection has no text
 * a clipboard could receive, Share when it contains any attachment not yet on this device (Share
 * never fetches, decided with the user — "I shouldn't be able to share what I didn't download").
 * Either button stays visible but dims to [DISABLED_ICON_ALPHA] and its tap does nothing, rather
 * than the tap silently putting an empty clipboard entry down or sharing fewer streams than were
 * selected.
 *
 * Colour is [MaterialTheme.colorScheme.primary]/`onPrimary` — the same accent/near-white pair
 * already named for actions elsewhere in the theme — never a literal hex here.
 */
@Composable
fun SelectionBar(
    count: Int,
    onExit: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
    copyEnabled: Boolean = true,
    shareEnabled: Boolean = true,
) {
    ChatBar(
        backgroundColor = MaterialTheme.colorScheme.primary,
        modifier = modifier,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            // `minimumInteractiveComponentSize()`, not a fixed `.size(48.dp)`: the touch target
            // is guaranteed to be at least the app's 48dp floor without pinning the button's own
            // visual box to that size — so a `ChatBar` height smaller than 48dp (none exists
            // today) still cannot clip these buttons down; the touch region grows past the
            // visual bar instead.
            IconButton(onClick = onExit, modifier = Modifier.minimumInteractiveComponentSize()) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Exit selection",
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
            Text(
                text = count.toString(),
                modifier = Modifier.padding(start = 4.dp),
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onPrimary,
                // Tabular figures, so the bar doesn't shimmer width as the count's digit count
                // changes — the same reasoning MessageRow's own timestamp already applies.
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            IconButton(onClick = onCopy, enabled = copyEnabled, modifier = Modifier.minimumInteractiveComponentSize()) {
                SelectionCopyGlyph(
                    tint = MaterialTheme.colorScheme.onPrimary.copy(
                        alpha = if (copyEnabled) 1f else DISABLED_ICON_ALPHA,
                    ),
                )
            }
            IconButton(onClick = onShare, enabled = shareEnabled, modifier = Modifier.minimumInteractiveComponentSize()) {
                Icon(
                    imageVector = Icons.Filled.Share,
                    contentDescription = "Share selection",
                    tint = MaterialTheme.colorScheme.onPrimary.copy(
                        alpha = if (shareEnabled) 1f else DISABLED_ICON_ALPHA,
                    ),
                )
            }
        }
    }
}

/**
 * A hand-drawn copy glyph — two overlapping rounded sheets, the same silhouette
 * `CopyGlyph` (`ui/richtext/RichText.kt`) draws — so this bar needs no icon beyond
 * [Icons.Filled.Close], which is the only one of the two already in `material-icons-core`
 * (a copy icon lives only in the extended set this project does not depend on).
 */
@Composable
private fun SelectionCopyGlyph(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(20.dp)) {
        val stroke = 1.6.dp.toPx()
        val corner = CornerRadius(2.dp.toPx())
        val sheet = Size(size.width * 0.62f, size.height * 0.62f)
        drawRoundRect(color = tint, topLeft = Offset.Zero, size = sheet, cornerRadius = corner, style = Stroke(stroke))
        drawRoundRect(
            color = tint,
            topLeft = Offset(size.width - sheet.width, size.height - sheet.height),
            size = sheet,
            cornerRadius = corner,
            style = Stroke(stroke),
        )
    }
}
