package com.jarvis.app.ui.apps

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * A centred loading spinner, sized where every app screen has needed one so far.
 *
 * Takes the centring itself as [modifier] rather than assuming a shape for it: an app
 * screen that sits inside a scrolling list needs a bounded box with its own padding, one
 * below a fixed header needs to fill what remains, and neither can be baked in here
 * without deciding the caller's layout for it.
 */
@Composable
fun AppSpinner(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 2.5.dp,
            modifier = Modifier.size(28.dp),
        )
    }
}

/**
 * A title, a body, and an optional retry — the shape every app screen's "nothing to show"
 * state has needed so far: an agent that didn't answer, a request that failed outright, or
 * (with [onRetry] null) a state with nothing to retry.
 *
 * Centring is the caller's, for the same reason [AppSpinner]'s is: the box this sits in
 * differs by call site, and baking one shape in here would be choosing a caller's layout
 * for it.
 */
@Composable
fun AppNotice(
    title: String,
    body: String,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 34.dp),
        ) {
            Text(
                text = title,
                fontSize = 16.5.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = body,
                fontSize = 14.sp,
                lineHeight = 21.sp,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp),
            )
            if (onRetry != null) {
                TextButton(onClick = onRetry, modifier = Modifier.padding(top = 6.dp)) {
                    Text("Try again", fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    }
}
