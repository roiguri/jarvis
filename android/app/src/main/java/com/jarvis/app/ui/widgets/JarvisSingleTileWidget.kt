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
 * Shared 1x1 plain-icon tile rendered by standalone single-action widgets.
 *
 * The outer 1x1 cell stays transparent so the icon never stretches into a tall card on
 * portrait Pixel Launcher cells; a 60dp solid rounded squircle sits above a 14sp
 * launcher-style label so icon size, vertical position, and label baseline align with
 * adjacent regular app icons on the same home-screen row.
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
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(top = 3.dp)
                .semantics { contentDescription = tileContentDescription }
                .clickable(actionStartActivity(launchIntent)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = GlanceModifier
                    .size(60.dp)
                    .appWidgetBackground()
                    .cornerRadius(18.dp)
                    .background(emblemFill),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    provider = ImageProvider(iconRes),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(emblemTint),
                    modifier = GlanceModifier.size(30.dp),
                )
            }
            Spacer(modifier = GlanceModifier.height(9.dp))
            Text(
                text = label,
                maxLines = 1,
                style = TextStyle(
                    color = JarvisWidgetColors.launcherLabel,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Normal,
                ),
            )
        }
    }
}
