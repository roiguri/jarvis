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
 * Standalone 1x1 home-screen widget that opens Chat and starts a hands-free voice message
 * (`jarvis://voice`).
 */
class JarvisVoiceWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            JarvisVoiceWidgetContent()
        }
    }
}

@Composable
internal fun JarvisVoiceWidgetContent() {
    val context = LocalContext.current
    JarvisSingleTileWidgetContent(
        route = DeepLinkRoute.Voice,
        label = context.getString(R.string.widget_voice_short_label),
        tileContentDescription = context.getString(R.string.widget_voice_label),
        iconRes = R.drawable.ic_widget_voice,
        emblemTint = JarvisWidgetColors.voiceAccent,
        emblemFill = JarvisWidgetColors.voiceBadgeFill,
    )
}

class JarvisVoiceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = JarvisVoiceWidget()
}
