package com.jarvis.app.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.toMessage
import com.jarvis.app.messaging.NotificationBody
import com.jarvis.app.ui.components.BottomDrawer
import com.jarvis.app.ui.components.DrawerOptionRow
import com.jarvis.app.ui.theme.LocalJarvisColors

private const val PREVIEW_FALLBACK = "Message"

/**
 * The one-line preview of [message] under the drawer's title: the same reduction the notification
 * card gives a message, so a pin names it the way the shade already does. Falls back to a plain
 * word for a message with nothing to say, or for a row with no hub id (which is never pinned).
 */
internal fun pinPreviewLine(message: CachedMessage): String {
    val line = message.toMessage()?.let(NotificationBody::lineFor)
    return line?.toString()?.takeIf { it.isNotBlank() } ?: PREVIEW_FALLBACK
}

/**
 * "Pin for how long?" — one option per [PinDuration], each with when it would lapse if chosen
 * now. The detail times are read once when the drawer opens, so they hold still under the user's
 * thumb; the pin itself is stamped by the caller at the moment of the pick.
 *
 * Dismissed only by [BottomDrawer]'s own ×, scrim, or back: there is no Cancel, because the × is
 * already the cancel.
 */
@Composable
internal fun PinDurationDrawer(
    message: CachedMessage,
    is24Hour: Boolean,
    onPick: (PinDuration) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalJarvisColors.current
    val openedAt = remember { System.currentTimeMillis() }

    BottomDrawer(
        title = "Pin for how long?",
        subtitle = pinPreviewLine(message),
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier.padding(top = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PinDuration.entries.forEach { duration ->
                DrawerOptionRow(
                    label = duration.label,
                    detail = pinUntilDetail(duration, openedAt, is24Hour),
                    onClick = { onPick(duration) },
                )
            }
            Text(
                text = "When the time is up it unpins quietly.",
                modifier = Modifier.padding(top = 4.dp),
                fontSize = 12.sp,
                color = colors.textTertiary,
            )
        }
    }
}
