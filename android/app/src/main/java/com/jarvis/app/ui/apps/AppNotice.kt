package com.jarvis.app.ui.apps

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import com.jarvis.app.ui.components.ORBIT_CORE_DIAMETER
import com.jarvis.app.ui.components.OrbitCore
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The waiting glyph: the same Orbit Core the chat thread turns while the agent works.
 *
 * An app screen waits on exactly what a chat turn waits on — the agent answering — so a
 * second, unrelated spinner would be the app describing the same wait in a different
 * language. It runs at the plain tier and never escalates: chat's ladder means *this turn
 * is taking unusually long*, which needs a turn to be long relative to, and a query with
 * its own timeout has no such thing.
 *
 * Takes the centring itself as [modifier] rather than assuming a shape for it: an app
 * screen that sits inside a scrolling list needs a bounded box with its own padding, one
 * below a fixed header needs to fill what remains, and neither can be baked in here
 * without deciding the caller's layout for it.
 */
@Composable
fun AppSpinner(modifier: Modifier = Modifier) {
    // fillMaxWidth is the component's own, not the caller's: a Box wraps its content, so a
    // caller that only gives this height leaves it as wide as the glyph, and centring inside
    // it then means nothing horizontally.
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        OrbitCore(
            hue = LocalJarvisColors.current.thinkingPlain,
            speed = 1f,
            diameter = APP_SPINNER_DIAMETER,
        )
    }
}

/**
 * Twice the size the glyph runs at beside a chat message. There it sits next to a word and
 * shares the line with it; here it is alone in an empty screen, and at its inline size it
 * reads as a speck rather than as the app working.
 */
private val APP_SPINNER_DIAMETER = ORBIT_CORE_DIAMETER * 2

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
    // Width is the component's own, for the same reason [AppSpinner]'s is: a caller that
    // gives only height leaves this Box as wide as its text, and centring inside it then
    // means nothing horizontally.
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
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
