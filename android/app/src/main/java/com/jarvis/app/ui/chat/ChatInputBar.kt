package com.jarvis.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The composer.
 *
 * **A text field and a send button — no `+` and no mic.** This project does not ship
 * affordances that do nothing, and there is nothing yet to attach or dictate. The design
 * already hides Send when the draft is empty and shows the mic in its place, so omitting the
 * mic costs nothing structurally: an empty input simply has no trailing button, and the `+`
 * slot is likewise absent rather than disabled. The placeholder drops the design's "(try /)"
 * hint too — inviting a `/` that does nothing is worse than no invitation.
 *
 * The field carries `TextDirection.Content`, so the text *run* flows by its own script; the
 * box, caret and placeholder alignment stay LTR until the shared bidi renderer lands and
 * resolves paragraph direction here the way it does for the messages.
 */
@Composable
fun ChatInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val hasDraft = value.isNotBlank()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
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
            // `maxLines` drives the height (below), and because this composer is the chat Column's
            // last child it grows UPWARD, bottom edge pinned above the keyboard. Deliberately NOT
            // height-animated: animating a growing box clips the very text it is revealing.
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp)
                .padding(vertical = 8.dp),
        ) {
            if (value.isEmpty()) {
                Text(text = "Message Jarvis…", fontSize = 16.sp, color = colors.textTertiary)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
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
                maxLines = 5,
                modifier = Modifier.fillMaxWidth(),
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
}
