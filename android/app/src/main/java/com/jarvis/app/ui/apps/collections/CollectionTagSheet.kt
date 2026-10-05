package com.jarvis.app.ui.apps.collections

import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.components.BottomDrawer
import com.jarvis.app.ui.theme.LocalJarvisColors

private const val DISABLED_ALPHA = 0.38f

/** The radius Material gives a checkbox's own press, so the moved one matches it. */
private val CHECKBOX_RIPPLE = 20.dp

/**
 * The tags to narrow a collection by: one row per tag with a checkbox and how many items
 * would remain, ticking narrows live, and `Clear` takes every tag off.
 *
 * There is no Apply: the list behind the drawer is what a tick changes, and seeing it change is
 * the confirmation. A tag that would leave nothing is dimmed and does not respond, so ticking
 * can never end in an empty list; a ticked one always responds, so it can always be undone.
 */
@Composable
fun CollectionTagSheet(
    options: List<TagOption>,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalJarvisColors.current
    BottomDrawer(title = "Tags", onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth(),
            ) {
                TextButton(onClick = onClear, enabled = options.any { it.chosen }) {
                    Text("Clear", fontWeight = FontWeight.ExtraBold)
                }
            }
            options.forEach { option ->
                // Keyed by tag: the options re-sort by count on every toggle, and a positional
                // remember would finish one tag's press on whichever tag moved into its slot.
                key(option.tag) {
                    // The row owns the gesture and the checkbox draws its press, so the feedback is a
                    // circle around the box rather than a rectangle across the whole row.
                    val interactions = remember { MutableInteractionSource() }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .alpha(if (option.enabled) 1f else DISABLED_ALPHA)
                            .clickable(
                                interactionSource = interactions,
                                indication = null,
                                enabled = option.enabled,
                                role = Role.Checkbox,
                                onClick = { onToggle(option.tag) },
                            ),
                    ) {
                        // The row is the 48 dp touch target and takes the tap; with no change handler
                        // the box is only drawn, and is smaller than that on its own.
                        Checkbox(
                            checked = option.chosen,
                            onCheckedChange = null,
                            enabled = option.enabled,
                            modifier = Modifier.indication(interactions, ripple(bounded = false, radius = CHECKBOX_RIPPLE)),
                        )
                        Text(
                            text = option.tag,
                            style = TextStyle(textDirection = TextDirection.Content),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = option.count.toString(),
                            fontSize = 13.sp,
                            color = colors.textTertiary,
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }
            }
        }
    }
}
