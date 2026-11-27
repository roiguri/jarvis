package com.jarvis.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * True exactly when a badge already on screen should give a "something new landed" pulse — the
 * count grew, and it was already visible before this update. A badge going from hidden to shown
 * gets its own entrance instead; this stays false on that frame so the two cues never stack.
 */
fun unreadCountPulsed(newCount: Int, previousCount: Int, wasVisible: Boolean): Boolean =
    newCount > previousCount && wasVisible

/**
 * A live count on a fixed-diameter accent circle, so it stays round whether it holds one digit
 * or two — the count is centred inside rather than stretching the shape into a pill. Capped at
 * "99+" (fits the circle at this font); past two digits the exact count is not worth showing.
 */
@Composable
fun UnreadBadge(count: Int, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            fontSize = 9.sp,
            lineHeight = 9.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimary,
            // Default text carries asymmetric font padding and a tall line box, which in a
            // tiny badge reads as the number sitting low. Drop the padding and centre the
            // glyph in its line so it sits dead-centre in the circle.
            style = TextStyle(
                platformStyle = PlatformTextStyle(includeFontPadding = false),
                lineHeightStyle = LineHeightStyle(
                    alignment = LineHeightStyle.Alignment.Center,
                    trim = LineHeightStyle.Trim.Both,
                ),
            ),
        )
    }
}
