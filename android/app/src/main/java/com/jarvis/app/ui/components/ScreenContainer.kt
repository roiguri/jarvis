package com.jarvis.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * How wide content is allowed to grow. Caps the reading measure on a wide screen
 * (landscape, tablet) instead of letting fields and buttons stretch edge to edge.
 *
 * Lives here rather than in any one screen: it is a property of the frame, and
 * every onboarding screen depends on it.
 */
val CONTENT_MAX_WIDTH = 480.dp

/**
 * The outer frame every onboarding screen sits in: themed background, system bar
 * insets handled, consistent horizontal gutter. Keeps each screen from
 * re-declaring background + insets by hand.
 */
@Composable
fun ScreenContainer(
    modifier: Modifier = Modifier,
    horizontalPadding: Int = 24,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .padding(horizontal = horizontalPadding.dp, vertical = 24.dp),
        content = content,
    )
}
