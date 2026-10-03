package com.jarvis.app.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

private val OPTION_MIN_HEIGHT = 56.dp
private val OPTION_SHAPE = RoundedCornerShape(14.dp)

/**
 * One choice in a [BottomDrawer]: a bold [label] on the left, a quieter [detail] on the right.
 *
 * The whole bordered row is the target and the drawn shape, so it is clipped before it is made
 * clickable and the ripple fills exactly what is drawn; at 56 dp it needs no invisible box around
 * it. [detail] is optional — a choice with nothing to add simply leaves it out.
 */
@Composable
fun DrawerOptionRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    val colors = LocalJarvisColors.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = OPTION_MIN_HEIGHT)
            .clip(OPTION_SHAPE)
            .border(1.dp, colors.borderCard, OPTION_SHAPE)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (detail != null) {
            Text(
                text = detail,
                fontSize = 13.sp,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
