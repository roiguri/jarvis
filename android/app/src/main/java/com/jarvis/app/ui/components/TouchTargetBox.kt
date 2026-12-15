package com.jarvis.app.ui.components

import androidx.compose.foundation.Indication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Invisible ≥ 48 dp touch target around a visually smaller control, with press feedback routed
 * back onto the inner clipped surface via a shared [MutableInteractionSource].
 *
 * Attach the provided `rippleModifier` to the clipped visual control inside [content] so the outer
 * box holds the 48 dp hit area without inflating the drawn shape or painting a rectangular ripple.
 */
@Composable
fun TouchTargetBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    role: Role? = Role.Button,
    minWidth: Dp = 48.dp,
    minHeight: Dp = 48.dp,
    contentAlignment: Alignment = Alignment.Center,
    indication: Indication = ripple(),
    content: @Composable BoxScope.(rippleModifier: Modifier) -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = minWidth, minHeight = minHeight)
            .clickable(
                interactionSource = interactions,
                indication = null,
                enabled = enabled,
                role = role,
                onClick = onClick,
            ),
        contentAlignment = contentAlignment,
    ) {
        content(Modifier.indication(interactions, indication))
    }
}
