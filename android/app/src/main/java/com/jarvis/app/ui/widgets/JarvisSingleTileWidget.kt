package com.jarvis.app.ui.widgets

import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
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
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.size
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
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
 * portrait Pixel Launcher cells; a centered 52dp solid rounded squircle carries the glyph.
 */
@Composable
internal fun JarvisSingleTileWidgetContent(
    route: DeepLinkRoute,
    tileContentDescription: String,
    @DrawableRes iconRes: Int,
    emblemTint: ColorProvider,
    emblemFill: ColorProvider,
) {
    val context = LocalContext.current
    val launchIntent = widgetLaunchIntent(context.packageName, route)

    JarvisWidgetTheme {
        Box(
            modifier = GlanceModifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = GlanceModifier
                    .size(52.dp)
                    .appWidgetBackground()
                    .cornerRadius(16.dp)
                    .background(emblemFill)
                    .semantics { contentDescription = tileContentDescription }
                    .clickable(actionStartActivity(launchIntent)),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    provider = ImageProvider(iconRes),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(emblemTint),
                    modifier = GlanceModifier.size(26.dp),
                )
            }
        }
    }
}
