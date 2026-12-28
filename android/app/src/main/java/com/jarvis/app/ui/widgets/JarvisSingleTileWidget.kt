package com.jarvis.app.ui.widgets

import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.jarvis.app.data.navigation.DeepLinkRoute
import com.jarvis.app.data.shortcuts.AppShortcutPinner

/**
 * Builds the explicit-package `ACTION_VIEW` deep-link intent used by home-screen widgets.
 *
 * Pinning `packageName` guarantees that Debug (`com.jarvis.app.debug`) and Release
 * (`com.jarvis.app`) widgets never cross-wire when both builds are installed side-by-side.
 */
internal fun widgetLaunchIntent(packageName: String, route: DeepLinkRoute): Intent =
    AppShortcutPinner.buildShortcutIntent(packageName = packageName, route = route)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

/**
 * Shared 1x1 editorial squircle tile rendered by standalone single-action widgets.
 *
 * Glance lacks a direct `border` modifier, so the 1dp hairline frame is drawn as an outer
 * rounded container holding the inset card surface.
 */
@Composable
internal fun JarvisSingleTileWidgetContent(
    route: DeepLinkRoute,
    label: String,
    tileContentDescription: String,
    @DrawableRes iconRes: Int,
    emblemTint: ColorProvider,
    emblemFill: ColorProvider,
) {
    val context = LocalContext.current
    val launchIntent = widgetLaunchIntent(context.packageName, route)

    JarvisWidgetTheme {
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .appWidgetBackground()
                .cornerRadius(22.dp)
                .background(JarvisWidgetColors.cardBorder)
                .padding(1.dp)
                .semantics { contentDescription = tileContentDescription }
                .clickable(actionStartActivity(launchIntent)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .cornerRadius(21.dp)
                    .background(JarvisWidgetColors.cardBackground)
                    .padding(2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = GlanceModifier
                        .size(28.dp)
                        .cornerRadius(9.dp)
                        .background(emblemFill),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        provider = ImageProvider(iconRes),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(emblemTint),
                        modifier = GlanceModifier.size(16.dp),
                    )
                }
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = label,
                    maxLines = 1,
                    style = TextStyle(
                        color = JarvisWidgetColors.ink,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                )
            }
        }
    }
}
