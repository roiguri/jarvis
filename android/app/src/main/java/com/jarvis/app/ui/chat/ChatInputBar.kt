package com.jarvis.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.chat.CommandDto
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The composer pill's own horizontal inset. Shared with [SlashMenuPopover]'s side margin, so the
 * popover's edges land flush with the pill's rather than two independent literals silently
 * drifting apart.
 */
internal val COMPOSER_HORIZONTAL_INSET = 12.dp

/**
 * The composer.
 *
 * **A text field and a send button — no `+` and no mic.** This project does not ship
 * affordances that do nothing, and there is nothing yet to attach or dictate. The design
 * already hides Send when the draft is empty and shows the mic in its place, so omitting the
 * mic costs nothing structurally: an empty input simply has no trailing button, and the `+`
 * slot is likewise absent rather than disabled. The placeholder DOES carry the design's
 * "(try /)" hint: the slash menu below is what answers it, so the invitation now leads
 * somewhere.
 *
 * The field carries `TextDirection.Content`, so the text *run* flows by its own script; the
 * box, caret and placeholder alignment stay LTR until the shared bidi renderer lands and
 * resolves paragraph direction here the way it does for the messages.
 *
 * Built on the state-based `BasicTextField`: the `TextFieldState` owns the draft (so the caller
 * does not thread value/onValueChange), and its `scrollState` is what lets the composer show a
 * scroll thumb when a tall draft has text out of view — see [HiddenContentIndicator].
 *
 * [slashMenu] is rendered as a [SlashMenuPopover] anchored to this composer's own measured
 * width, not the screen's — `onGloballyPositioned` on the wrapping `Box` is what a popup
 * needs to size and centre the card against, since a popup's content is otherwise laid out
 * with no relation to what it floats above.
 */
@Composable
internal fun ChatInputBar(
    state: TextFieldState,
    onSend: () -> Unit,
    slashMenu: SlashMenu,
    onSlashCommandSelected: (CommandDto) -> Unit,
    onSlashMenuDismissed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val hasDraft = state.text.isNotBlank()
    val scrollState = rememberScrollState()
    var anchorWidthPx by remember { mutableStateOf(0) }

    Box(modifier = Modifier.onGloballyPositioned { anchorWidthPx = it.size.width }) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = COMPOSER_HORIZONTAL_INSET, vertical = 6.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, colors.borderInput, RoundedCornerShape(24.dp))
                // Asymmetric on purpose: the send button brings its own optical margin on the
                // right, but the text would otherwise start hard against the pill's left edge.
                .padding(start = 18.dp, end = 6.dp, top = 5.dp, bottom = 5.dp)
                // Innermost, so it constrains the CONTENT row, not the padded pill: the content is
                // always at least the send button's 48dp touch target. Otherwise a single line of text
                // is shorter than the button, and the bar's height jumps the moment the button appears
                // on the first keystroke. A `min`, so a multi-line draft grows past it — the field's own
                // line limit drives the height (below), and because this composer is the chat Column's
                // last child it grows UPWARD, bottom edge pinned above the keyboard. Deliberately NOT
                // height-animated: animating a growing box clips the very text it is revealing.
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // The field's own viewport height, captured so the scroll thumb can size itself against
            // the content it is scrolling.
            var viewportPx by remember { mutableStateOf(0) }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp)
                    .padding(vertical = 8.dp),
            ) {
                if (state.text.isEmpty()) {
                    Text(text = "Message Jarvis… (try /)", fontSize = 16.sp, color = colors.textTertiary)
                }
                BasicTextField(
                    state = state,
                    textStyle = LocalTextStyle.current.merge(
                        TextStyle(
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.onBackground,
                            // Resolve the paragraph direction from the text itself, so the caret
                            // sits on the correct edge rather than at the left of a Hebrew line.
                            textDirection = TextDirection.Content,
                        ),
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    // Grow with the text up to five lines, then scroll inside — the relayout is instant,
                    // which is what every native chat composer does (WhatsApp, Jetchat). Unbounded, a
                    // long paste would swallow the whole screen.
                    lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 5),
                    scrollState = scrollState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { viewportPx = it.height },
                )

                HiddenContentIndicator(
                    scrollState = scrollState,
                    viewportPx = viewportPx,
                    thumbColor = colors.textTertiary,
                )
            }

            // Appears only once there is something to send — the design's own behaviour, and
            // why the missing mic leaves no hole.
            AnimatedVisibility(
                visible = hasDraft,
                enter = fadeIn() + scaleIn(initialScale = 0.8f),
                exit = fadeOut() + scaleOut(targetScale = 0.8f),
            ) {
                // A 48dp touch target around a 40dp visual — the tap area meets the quality bar
                // without inflating the button the design drew.
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onSend),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Send",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        // anchorWidthPx starts at 0 before the first layout pass; skipping the popover for that
        // one frame is cheaper than sizing it off a width that was never measured.
        if (slashMenu.isOpen && anchorWidthPx > 0) {
            SlashMenuPopover(
                matches = slashMenu.matches,
                anchorWidthPx = anchorWidthPx,
                onSelect = onSlashCommandSelected,
                onDismissRequest = onSlashMenuDismissed,
            )
        }
    }
}

/**
 * A thin scroll thumb on the right edge, shown only when a tall draft (past five lines) has text
 * scrolled out of view. It is sized to the visible fraction of the content and moved by the
 * scroll position, so it says *how much* is hidden and *where you are* — not merely that some
 * text exists off-screen. Keys off the field's own [scrollState]; [viewportPx] is the field's
 * measured height, the visible slice of the content being scrolled.
 */
@Composable
private fun BoxScope.HiddenContentIndicator(
    scrollState: ScrollState,
    viewportPx: Int,
    thumbColor: Color,
) {
    if (scrollState.maxValue <= 0 || viewportPx <= 0) return
    val density = LocalDensity.current
    val trackDp = with(density) { viewportPx.toDp() }
    val contentPx = viewportPx + scrollState.maxValue
    val thumbDp = trackDp * (viewportPx.toFloat() / contentPx)
    val offsetDp = (trackDp - thumbDp) * (scrollState.value.toFloat() / scrollState.maxValue)
    Box(
        modifier = Modifier
            .align(Alignment.TopEnd)
            .offset(y = offsetDp)
            .width(3.dp)
            .height(thumbDp)
            .clip(RoundedCornerShape(2.dp))
            .background(thumbColor.copy(alpha = 0.5f)),
    )
}
