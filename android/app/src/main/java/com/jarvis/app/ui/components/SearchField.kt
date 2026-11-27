package com.jarvis.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

private val FIELD_SHAPE = RoundedCornerShape(14.dp)
/** The 48dp floor a finger needs. The field *is* the target here — unlike the clear button
 * inside it, there is no smaller drawn shape to hang an invisible box around. */
private val FIELD_HEIGHT = 48.dp
private val LEADING_ICON = 18.dp
private val CLEAR_DIAMETER = 22.dp
private val CLEAR_GLYPH = 13.dp

/**
 * A single-line filter over a list already on screen.
 *
 * **Not [JarvisTextField], and the difference is the job rather than the styling.** That one
 * is a form field: it carries a label above it, an error state and a 52dp body, because what
 * you type there is submitted and can be wrong. Nothing typed here can be wrong — it narrows a
 * list as you type and the result is visible underneath — so it wears no label, no error and
 * no submit affordance, and the clear button is the only control it needs.
 */
@Composable
fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    /**
     * Applied to the inner text field, not the container — the container is not focusable, so
     * a requester hung on [modifier] would have nothing to land on. Null for a caller whose
     * field is one control among many (the fitness filter); a screen that exists to be typed
     * into passes one and requests it on entry.
     */
    focusRequester: FocusRequester? = null,
) {
    val colors = LocalJarvisColors.current
    val scheme = MaterialTheme.colorScheme

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(FIELD_SHAPE)
            .background(scheme.surface)
            .border(1.dp, colors.borderInput, FIELD_SHAPE)
            .heightIn(min = FIELD_HEIGHT)
            .padding(start = 13.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Filled.Search,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(LEADING_ICON),
        )
        Spacer(Modifier.width(9.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            cursorBrush = SolidColor(scheme.primary),
            textStyle = LocalTextStyle.current.copy(color = scheme.onSurface, fontSize = 15.sp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier
                .weight(1f)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(text = placeholder, color = colors.textTertiary, fontSize = 15.sp)
                }
                inner()
            },
        )
        if (value.isNotEmpty()) {
            ClearButton(onClick = { onValueChange("") })
        }
    }
}

/**
 * The drawn circle is 22dp, well under the 48dp a finger needs, so the target is an invisible
 * box around it — **and the press feedback is then put back on the circle by hand**. Left on
 * the box, the ripple paints the target's 48dp rectangle instead of the control; left off the
 * box, the drawn circle inflates to 48dp at rest. The two are separate mistakes on one control
 * and fixing either is no evidence about the other.
 */
@Composable
private fun ClearButton(onClick: () -> Unit) {
    val colors = LocalJarvisColors.current
    val interactions = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(
                interactionSource = interactions,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(CLEAR_DIAMETER)
                .clip(CircleShape)
                .background(colors.chipBackground)
                .indication(interactions, ripple()),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = "Clear search",
                tint = colors.textSecondary,
                modifier = Modifier.size(CLEAR_GLYPH),
            )
        }
    }
}
