package com.jarvis.app.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/**
 * A plain confirm-or-cancel question over the current screen: a title, a body line, and two text
 * buttons. Wraps Material3's own `AlertDialog` — which already carries the platform's modal
 * scrim, back/outside-tap dismiss, and touch-target sizing — rather than a hand-drawn dialog, so a
 * question this ordinary costs nothing to add correctly.
 *
 * [onDismiss] fires for every way out that isn't the confirm button (the dismiss label, a tap
 * outside, or system Back while the dialog is up), matching `AlertDialog`'s own
 * `onDismissRequest` — the safe default for a question a caller shows before doing something hard
 * to undo.
 *
 * [destructive] tints [confirmLabel] with the theme's `error` colour — the same signal the
 * sign-out confirm already gives its own "Sign out" button — for a confirm that throws something
 * away; a confirm that doesn't (there's no such call site yet, but the question itself is
 * generic) leaves it at the default text colour.
 */
@Composable
fun ConfirmDialog(
    title: String,
    body: String,
    confirmLabel: String,
    dismissLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    confirmLabel,
                    color = if (destructive) MaterialTheme.colorScheme.error else Color.Unspecified,
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismissLabel) } },
    )
}
