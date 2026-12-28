package com.jarvis.app.ui.widgets

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.glance.GlanceId
import androidx.glance.LocalContext
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.provideContent
import com.jarvis.app.R
import com.jarvis.app.data.navigation.DeepLinkRoute

/**
 * Standalone 1x1 home-screen widget that launches a Jarvis Live session (`jarvis://live`).
 */
class JarvisLiveWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            JarvisLiveWidgetContent()
        }
    }
}

@Composable
internal fun JarvisLiveWidgetContent() {
    val context = LocalContext.current
    JarvisSingleTileWidgetContent(
        route = DeepLinkRoute.Live,
        label = context.getString(R.string.widget_live_short_label),
        tileContentDescription = context.getString(R.string.widget_live_label),
        iconRes = R.drawable.ic_widget_live,
        emblemTint = JarvisWidgetColors.liveAccent,
        emblemFill = JarvisWidgetColors.liveBadgeFill,
    )
}

class JarvisLiveWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = JarvisLiveWidget()
}
