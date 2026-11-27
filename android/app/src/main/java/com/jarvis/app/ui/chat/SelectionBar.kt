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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.R
import com.jarvis.app.ui.chat.attachments.DownloadGlyph
import com.jarvis.app.ui.components.TopBar

/** The dimmed alpha a disabled selection-bar icon draws at —
 * [com.jarvis.app.ui.chat.attachments.MediaPreviewScreen]'s own inactive chrome uses the same
 * value, so "off" reads the same way across the attachment surfaces. */
private const val DISABLED_ICON_ALPHA = 0.38f

/**
 * The chat top bar's stand-in while a message selection is active: ✕ · count · Copy · Share ·
 * Save, on a solid accent field. [ChatScreen] swaps this in for [ChatTopBar] exactly while
 * [MessageSelection.isActive] holds, and dispatches [onExit] from both the ✕ here and the system
 * back gesture — the two collapse to the same `clear()`.
 *
 * Built on [TopBar], the same base [ChatTopBar] renders inside — so this bar's height, its
 * `safeDrawing` inset handling, and its horizontal padding match `ChatTopBar`'s by construction,
 * and the swap between the two never jumps the thread beneath the status bar or, in landscape,
 * the display cutout. [TopBar]'s own `Row` arranges its direct children `SpaceBetween` — the
 * same shape [ChatTopBar] uses for its own leading group and trailing button — so the ✕+count
 * group and a Copy+Share+Save group are the only two children here, pushed to opposite ends with
 * no extra spacer needed; the three actions sit together inside their own group so `SpaceBetween`
 * cannot drift one of them into the middle of the bar.
 *
 * [copyEnabled], [shareEnabled], and [saveEnabled] are siblings, the same shape for the same
 * reason: each is false exactly when its action has nothing real to act on. Copy is false when
 * any selected message contributes nothing a clipboard could receive. Share and Save share one
 * requirement on top of whatever is specific to each: every attachment in the selection must
 * already be on this device, since neither action ever fetches — "I shouldn't be able to share
 * (or save) what I haven't downloaded". Share is additionally false when the selection's mix of
 * text and media isn't coherent enough to send truthfully (a mixed text-plus-photo selection is
 * Share's own case, not Save's). Save is additionally false unless every selected message carries
 * an attachment (`selectionHasAttachments`'s own doc — a text-only message has nowhere to land),
 * and false again, until the selection itself changes, for a selection it has only just fully
 * saved. Every button stays visible but dims to [DISABLED_ICON_ALPHA] and its tap does nothing,
 * rather than the tap silently putting an empty clipboard entry down, sending or saving fewer
 * attachments than were present, or (Save) silently dropping a message it has nowhere to put.
 *
 * [saving] is separate from [saveEnabled]: it answers "IS Save running right now", not "CAN Save
 * run" — a plain flag, never a count, because no single fraction can describe several attachments
 * each at its own stage of a batch. It dims the Save button for the span of the call, which is
 * what stops a second tap mid-batch from starting an overlapping one against the very same
 * selection; that dimming, together with the caller's own completion message once
 * `SaveAction.perform` returns, is the only feedback a running batch gives.
 *
 * Reply leads the actions and is absent rather than dimmed, like Pin: it applies to exactly one
 * synced message ([showReply] — see [selectionCanReply]).
 *
 * Pin sits ahead of the three and, unlike them, is absent rather than dimmed when it does not
 * apply ([showPin] — see [selectionCanPin]): it applies to exactly one message, so for any other
 * selection there is no state of it worth showing disabled. Unpin ([showUnpin]) takes the same slot
 * for a message whose pin is live, so the two swap and never both show.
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
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
    copyEnabled: Boolean = true,
    shareEnabled: Boolean = true,
    saveEnabled: Boolean = true,
    saving: Boolean = false,
    showReply: Boolean = false,
    onReply: () -> Unit = {},
    showPin: Boolean = false,
    onPin: () -> Unit = {},
    showUnpin: Boolean = false,
    onUnpin: () -> Unit = {},
) {
    TopBar(
        backgroundColor = MaterialTheme.colorScheme.primary,
        modifier = modifier,
        // A solid accent field already separates itself from the page; a dark hairline along its
        // bottom would read as a smudge. The shadow is unchanged, so swapping to this bar and back
        // does not step the elevation.
        hairline = false,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            // `minimumInteractiveComponentSize()`, not a fixed `.size(48.dp)`: the touch target
            // is guaranteed to be at least the app's 48dp floor without pinning the button's own
            // visual box to that size — so a `TopBar` height smaller than 48dp (none exists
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
            if (showReply) {
                IconButton(onClick = onReply, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(
                        painter = painterResource(R.drawable.ic_reply),
                        contentDescription = "Reply",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (showPin) {
                IconButton(onClick = onPin, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(
                        painter = painterResource(R.drawable.ic_pin),
                        contentDescription = "Pin message",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else if (showUnpin) {
                IconButton(onClick = onUnpin, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(
                        painter = painterResource(R.drawable.ic_unpin),
                        contentDescription = "Unpin",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            IconButton(onClick = onCopy, enabled = copyEnabled, modifier = Modifier.minimumInteractiveComponentSize()) {
                // Opaque tint, alpha on the glyph as a WHOLE — the same technique the Save glyph
                // below uses: the two sheets' strokes cross at two points (where each rect's own
                // edge passes through the other's), so a translucent tint baked into the colour
                // instead would composite twice at each crossing.
                SelectionCopyGlyph(
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.alpha(if (copyEnabled) 1f else DISABLED_ICON_ALPHA),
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
            IconButton(
                onClick = onSave,
                enabled = saveEnabled && !saving,
                modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
                // Tint stays fully opaque — the dimming is [Modifier.alpha] on the glyph as a
                // WHOLE, not baked into the colour each stroke draws with. Device-found: with the
                // dimming baked into the colour instead, the strokes making up the arrowhead
                // overlap where they meet the shaft, and two translucent strokes compositing
                // against each other there read as a brighter dot at the join — `Modifier.alpha`
                // rasterizes the glyph once at full opacity first and dims that single result, so
                // nothing inside it ever composites against itself.
                DownloadGlyph(
                    tint = MaterialTheme.colorScheme.onPrimary,
                    visualSize = 20.dp,
                    modifier = Modifier.alpha(if (saveEnabled && !saving) 1f else DISABLED_ICON_ALPHA),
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
 *
 * [tint] must stay opaque at every call site; a disabled state dims via [Modifier.alpha] over the
 * whole glyph instead. The two sheets' STROKED outlines genuinely cross each other — each rect's
 * own right/bottom edge passes through the other's top/left edge, where the two sheets overlap by
 * design — so a translucent [tint] baked into both `drawRoundRect` calls would composite twice at
 * each crossing, reading as a brighter dot there — the same reasoning [DownloadGlyph]'s own opaque
 * tint follows.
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
