package com.jarvis.app.ui.apps.collections

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

private val BAR_SHAPE = RoundedCornerShape(24.dp)
private val FIELD_INSET = 10.dp
private val BAR_ELEVATION = 8.dp
private val BUTTON_ELEVATION = 4.dp
private const val SHADOW_ALPHA = 0.5f
private val ADD_DRAWN_HEIGHT = 38.dp
private val ADD_TARGET = 48.dp

/** The target plus the bar's own padding, so the bar is this tall with or without the Add button. */
private val BAR_HEIGHT = ADD_TARGET + 10.dp
private const val ADDING_ALPHA = 0.5f

/**
 * The bar a new item is typed into: a plus, a single-line field, and an Add button that exists
 * only while the draft has something in it.
 *
 * **Nothing here is shared with another input, on purpose.** `SearchField` filters a list as you
 * type and wears a search glyph, a clear button and a Search key; `JarvisTextField` is a labelled
 * form field with an error state; the chat composer carries voice, attachments and slash
 * commands. This submits one line and clears itself, which none of them does.
 *
 * The text runs by its own script (`TextDirection.Content`), so a Hebrew title is typed and read
 * right to left in the same bar. **While [adding] the field is read-only rather than disabled**:
 * disabling it would drop focus and the keyboard in the middle of what is usually the first of
 * several adds, and the draft must not change under a request that will clear it.
 */
@Composable
fun AddItemBar(
    state: TextFieldState,
    collectionName: String,
    adding: Boolean,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val hasDraft = state.text.isNotBlank()
    val focus = remember { FocusRequester() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            // Lifted off the list scrolling behind it: the shadow is drawn from the pill's own shape,
            // before the clip, so it falls outside it.
            .floatingShadow(BAR_ELEVATION, BAR_SHAPE)
            .clip(BAR_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderInput, BAR_SHAPE)
            // The whole bar is the field's touch target, not just the line of text inside it: a tap
            // anywhere on it but the Add button focuses the field. A raw pointer handler and not
            // `clickable`, which would add a focusable, clickable node with no role or label for a
            // screen reader to land on: the text field is the one accessible control here, and this
            // is a convenience for fingers only. No ripple, which a text field does not have. A
            // constant height, so the bar does not jump when Add appears.
            .pointerInput(Unit) { detectTapGestures { focus.requestFocus() } }
            .heightIn(min = BAR_HEIGHT)
            .padding(start = 4.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
    ) {
        Box(modifier = Modifier.size(width = 36.dp, height = ADD_DRAWN_HEIGHT), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Filled.Add,
                // Decorative: the field's own placeholder says what it adds to.
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
        BasicTextField(
            state = state,
            readOnly = adding,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = TextStyle(
                textDirection = TextDirection.Content,
                textAlign = TextAlign.Start,
                fontSize = 16.sp,
                color = MaterialTheme.colorScheme.onSurface,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            onKeyboardAction = KeyboardActionHandler { onAdd() },
            modifier = Modifier
                .weight(1f)
                .focusRequester(focus)
                // The same inset on both sides, so text keeps its distance from the plus and from
                // the Add button alike, whichever way it runs and whether or not Add is showing. The
                // plus sits in a 36 dp box with an 18 dp glyph, which is about this much clear space.
                .padding(horizontal = FIELD_INSET, vertical = 8.dp),
            decorator = { inner ->
                // Full width, with the minimum passed down: the field's own text area then spans the
                // whole space beside the plus and the Add button, and "start" resolves against what
                // is typed — the left edge for Latin, the right for Hebrew. Left to wrap its text,
                // the area is only as wide as the text and sits at the left whichever way it reads.
                Box(modifier = Modifier.fillMaxWidth(), propagateMinConstraints = true) {
                    if (state.text.isEmpty()) {
                        Text(
                            text = "Add to $collectionName",
                            style = TextStyle(textDirection = TextDirection.Content, textAlign = TextAlign.Start),
                            fontSize = 16.sp,
                            color = colors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
        if (hasDraft) AddButton(enabled = !adding, onClick = onAdd)
    }
}

/**
 * The drawn pill is [ADD_DRAWN_HEIGHT], under the 48 dp a finger needs, so the target is an
 * invisible box around it **and** the press is drawn back on the pill from the same interaction
 * source — left on the box it would paint the target's rectangle, left off the box the pill
 * would inflate to 48 dp at rest. Two separate mistakes on one control.
 */
@Composable
private fun AddButton(enabled: Boolean, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .defaultMinSize(minWidth = ADD_TARGET, minHeight = ADD_TARGET)
            .clickable(
                interactionSource = interactions,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .heightIn(min = ADD_DRAWN_HEIGHT)
                .alpha(if (enabled) 1f else ADDING_ALPHA)
                .floatingShadow(BUTTON_ELEVATION, RoundedCornerShape(percent = 50))
                .clip(RoundedCornerShape(percent = 50))
                .background(MaterialTheme.colorScheme.primary)
                .indication(interactions, ripple())
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = "Add",
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
    }
}

/**
 * A soft warm shadow from [shape]'s outline, for something floating over content. The colour is
 * the page's ink at half strength rather than the platform's black, as the app's other lifted
 * surfaces do. Applied only to a layer that is opaque inside [shape], so the shadow follows the
 * outline and not the content's alpha.
 */
@Composable
internal fun Modifier.floatingShadow(elevation: Dp, shape: Shape): Modifier {
    val color = MaterialTheme.colorScheme.onBackground.copy(alpha = SHADOW_ALPHA)
    return shadow(elevation, shape, clip = false, ambientColor = color, spotColor = color)
}
