package com.jarvis.app.ui.apps

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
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
import com.jarvis.app.ui.components.topBarSurface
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
 * It separates from the app's content through the same [topBarSurface] the chat's own bar uses,
 * so the two bars sit at the same elevation over their pages.
 *
 * **This belongs in a `Scaffold`'s `topBar` slot, and consumes its own window insets to get
 * there** — exactly as `ChatBar` does, for the same two reasons. The slot is drawn after the
 * content, so the shadow lands *on* the page instead of under it. And owning the inset is what
 * runs the fill up under the status bar: placed inside a content column that had already applied
 * the inset, the bar would start below the status bar and cast a shadow UPWARD onto the strip
 * above it — a seam that was invisible only while the bar and that strip were the same flat
 * colour. `safeDrawing`, top AND horizontal, never `statusBars`: in landscape the cutout moves to
 * the side, where a top-only inset leaves the back button underneath it.
 */
@Composable
fun AppHeader(
    @DrawableRes icon: Int,
    name: String,
    subtitle: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit = {},
) {
    val colors = LocalJarvisColors.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .topBarSurface()
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                ),
            )
            .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint = MaterialTheme.colorScheme.onBackground,
            )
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
