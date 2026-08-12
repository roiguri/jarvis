package com.jarvis.app.ui.apps

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.components.TopBar
import com.jarvis.app.ui.components.UnreadBadge
import com.jarvis.app.ui.theme.LocalJarvisColors

private val HEADER_ICON = 46.dp

/**
 * The bar every app screen wears: back, the app's icon and name, and one line beneath.
 *
 * **The icon and name do not change as you move around inside an app**, so the screen
 * always says which app you are in; the [subtitle] is what moves — the app's tagline at
 * its root, and where you are once you are deeper in. One slot doing two jobs, rather
 * than a second row that is empty most of the time.
 *
 * **Built on [TopBar], the same housing the chat's own bar and the selection bar use** — so its
 * height, its window insets, its horizontal padding and its boundary are not merely *similar* to
 * the chat's, they are the same numbers. Laid out independently it came to 59dp against the chat
 * bar's 72dp, and every push into an app jumped the page 13dp and slid the leading control 6dp
 * sideways; nothing looked wrong about either bar until you moved between them.
 *
 * It belongs in a `Scaffold`'s `topBar` slot, which is where [TopBar]'s own inset handling
 * assumes it sits: the slot is drawn after the content, so the shadow lands *on* the page, and
 * owning the top inset is what runs the fill up under the status bar rather than starting below
 * it and casting a shadow upward onto the strip above.
 *
 * [unreadCount] is the only piece of chat data this bar ever wears — a plain live number handed
 * in rather than read here, so no app screen gains its own reach into chat's cache (`apps.md`).
 */
@Composable
fun AppHeader(
    @DrawableRes icon: Int,
    name: String,
    subtitle: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    unreadCount: Int = 0,
    trailing: @Composable () -> Unit = {},
) {
    val colors = LocalJarvisColors.current

    TopBar(modifier = modifier) {
        // The badge sits outside the IconButton's own bounds, as a sibling in this unclipped
        // box, rather than inside its content slot — the IconButton clips its own content to a
        // circle for its ripple, which would cut off a corner-aligned badge before it ever drew.
        Box(modifier = Modifier.size(48.dp)) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
            if (unreadCount > 0) {
                // TopStart, not the FAB's own TopEnd: this badge sits beside the screen's left
                // edge, and the arrow's stem leaves the top-LEFT corner as the open one — on the
                // right the badge collides with where the title's leading edge crowds in.
                UnreadBadge(count = unreadCount, modifier = Modifier.align(Alignment.TopStart))
            }
        }
        Image(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier
                .padding(end = 10.dp)
                .size(HEADER_ICON)
                .clip(RoundedCornerShape(HEADER_ICON * 0.142f)),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Always drawn, even with nothing to say. A subtitle that appears only
            // once its content arrives moves the title above it on every load — and
            // this line is filled in by a network answer, so that shift is the norm
            // rather than the exception.
            Text(
                text = subtitle,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.heightIn(min = 16.dp),
            )
        }
        trailing()
    }
}
