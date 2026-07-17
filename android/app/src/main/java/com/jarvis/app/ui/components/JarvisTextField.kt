package com.jarvis.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.R
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The one text input used across onboarding — server URL and the sign-in fields.
 * A BasicTextField wrapped in a themed box so the focus ring (accent 1.5px +
 * soft glow), the error border, and an optional trailing slot (password
 * Show/Hide) are all consistent.
 *
 * Colors come only from the theme. `mono = true` renders the value in a
 * monospace face (the URL field).
 */
@Composable
fun JarvisTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    isError: Boolean = false,
    enabled: Boolean = true,
    mono: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    /**
     * Tells autofill (Google Password Manager et al) what this field holds, e.g.
     * [ContentType.Username] / [ContentType.Password]. Without it, credential
     * managers cannot recognise the field and will neither fill nor offer to save.
     */
    contentType: ContentType? = null,
    imeAction: ImeAction = ImeAction.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    /** Fixed, non-editable text shown inside the field before the caret (e.g. "https://"). */
    prefix: String? = null,
    /** Supply to make this a password field with a built-in Show/Hide toggle. */
    passwordToggle: PasswordToggle? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val jarvis = LocalJarvisColors.current
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()

    val borderColor = when {
        isError -> colors.error
        focused -> colors.primary
        else -> jarvis.borderField
    }
    val borderWidth = if (focused || isError) 1.5.dp else 1.dp

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = label,
            color = if (focused) colors.primary else jarvis.textSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 7.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (enabled) colors.surface else jarvis.chipBackground)
                .border(borderWidth, borderColor, RoundedCornerShape(12.dp))
                // A fixed content height keeps every field the same size and lets the
                // password toggle's 48dp touch target sit INSIDE the field rather than
                // stretching it taller than the fields that have no trailing element.
                .heightIn(min = 52.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (prefix != null) {
                Text(
                    text = prefix,
                    color = jarvis.textTertiary,
                    fontSize = 16.sp,
                    fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                interactionSource = interactionSource,
                cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.primary),
                textStyle = LocalTextStyle.current.copy(
                    color = if (enabled) colors.onSurface else jarvis.textTertiary,
                    fontSize = 16.sp,
                    fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                ),
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
                keyboardActions = keyboardActions,
                visualTransformation = when {
                    passwordToggle == null -> visualTransformation
                    passwordToggle.visible -> VisualTransformation.None
                    else -> PasswordVisualTransformation()
                },
                modifier = Modifier
                    .weight(1f)
                    .then(
                        if (contentType != null) {
                            Modifier.semantics { this.contentType = contentType }
                        } else {
                            Modifier
                        },
                    ),
                decorationBox = { inner ->
                    if (value.isEmpty() && placeholder.isNotEmpty()) {
                        Text(
                            text = placeholder,
                            color = jarvis.textTertiary,
                            fontSize = 16.sp,
                            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                        )
                    }
                    inner()
                },
            )
            if (passwordToggle != null) {
                Spacer(Modifier.width(8.dp))
                PasswordToggleAction(passwordToggle, enabled)
            } else if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                trailing()
            }
        }
    }
}

/** State + handler for the built-in password Show/Hide toggle. */
data class PasswordToggle(val visible: Boolean, val onToggle: () -> Unit)

/**
 * The Show/Hide action. Deliberately has NO ripple/indication: it is a text label
 * that swaps between "Show" and "Hide", and a pressed-state overlay behind it just
 * reads as a smudge. The label change is the feedback.
 */
@Composable
private fun PasswordToggleAction(toggle: PasswordToggle, enabled: Boolean) {
    // The label is the affordance, but the touch target is not: a 13sp glyph is far
    // under the 48dp floor, so the tappable area is a Box that meets it, with the
    // text centred inside.
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = toggle.onToggle,
            )
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(if (toggle.visible) R.string.field_hide else R.string.field_show),
            color = MaterialTheme.colorScheme.primary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}
