package com.jarvis.app.ui.apps

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.components.TopBar
import com.jarvis.app.ui.components.UnreadBackButton
import com.jarvis.app.ui.components.rememberReducedMotion
import com.jarvis.app.ui.live.LiveCallChip
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.delay

private val HEADER_ICON = 46.dp

/** Delay before showing the revalidation line so quick refreshes stay invisible. */
private const val REVALIDATION_DELAY_MS = 250L
private val REVALIDATION_LINE_HEIGHT = 2.dp
private const val REVALIDATION_ACTIVE_ALPHA = 0.72f
private const val REVALIDATION_REDUCED_ALPHA = 0.45f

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
 *
 * The badge's entrance and pulse are wrapped here, not inside [UnreadBadge] itself: the FAB's own
 * badge (`ChatComponents.kt`'s `JumpToNewestButton`) already gets its pop-in from the button-level
 * `AnimatedVisibility` in `ChatScreen`'s `JumpToNewestOverlay`, so an entrance built into the
 * shared component would double-animate that caller the moment its count first goes above zero.
 */
@Composable
fun AppHeader(
    @DrawableRes icon: Int,
    name: String,
    subtitle: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    unreadCount: Int = 0,
    refreshing: Boolean = false,
    trailing: @Composable () -> Unit = {},
) {
    val colors = LocalJarvisColors.current
    val reducedMotion = rememberReducedMotion()
    var showProgress by remember { mutableStateOf(false) }
    LaunchedEffect(refreshing) {
        if (refreshing) {
            delay(REVALIDATION_DELAY_MS)
            showProgress = true
        } else {
            showProgress = false
        }
    }

    Box(modifier = modifier) {
        TopBar(modifier = Modifier) {
            UnreadBackButton(onBack = onBack, unreadCount = unreadCount)
            val headerIconShape = RoundedCornerShape(HEADER_ICON * 0.142f)
            Image(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier
                    .padding(end = 10.dp)
                    .size(HEADER_ICON)
                    .clip(headerIconShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, headerIconShape),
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
            LiveCallChip()
            trailing()
        }

        if (showProgress) {
            if (reducedMotion) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(REVALIDATION_LINE_HEIGHT)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = REVALIDATION_REDUCED_ALPHA)),
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(REVALIDATION_LINE_HEIGHT),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = REVALIDATION_ACTIVE_ALPHA),
                    trackColor = Color.Transparent,
                )
            }
        }
    }
}
