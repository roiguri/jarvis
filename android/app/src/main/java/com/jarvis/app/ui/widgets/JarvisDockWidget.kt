package com.jarvis.app.ui.widgets

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.unit.ColorProvider
import com.jarvis.app.R
import com.jarvis.app.ui.apps.AppCatalog
import com.jarvis.app.ui.shortcuts.CollectionShortcutPalette

/**
 * Horizontally resizable (`2x1`–`5x1`) rounded pill capsule dock widget.
 *
 * Icons only with zero text labels; visible slot count adapts smoothly to the current dock width
 * (`2` at `2x1`, `3` at `3x1`, `4` at `4x1`, `5` at `5x1`).
 */
class JarvisDockWidget(
    private val configStoreFactory: (Context) -> JarvisDockConfigStore = { DataStoreJarvisDockConfigStore(it) },
) : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = runCatching {
            GlanceAppWidgetManager(context).getAppWidgetId(id)
        }.getOrNull()
        val slots = if (appWidgetId != null) {
            configStoreFactory(context).get(appWidgetId)
        } else {
            JarvisDockConfig.DEFAULT_SLOTS
        }
        provideContent {
            JarvisDockWidgetContent(slots = slots)
        }
    }

    override suspend fun onDelete(context: Context, glanceId: GlanceId) {
        val appWidgetId = runCatching {
            GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
        }.getOrNull()
        if (appWidgetId != null) {
            configStoreFactory(context).delete(appWidgetId)
        }
        super.onDelete(context, glanceId)
    }
}

@Composable
internal fun JarvisDockWidgetContent(slots: List<JarvisDockSlot>) {
    val context = LocalContext.current
    val size = LocalSize.current
    val maxSlots = JarvisDockConfig.slotCountForWidth(size.width.value)
    val sanitized = JarvisDockConfig.sanitizeSlots(slots)
    val visibleSlots = sanitized.take(maxSlots)

    val pillHeight = size.height.coerceIn(44.dp, 56.dp)
    val iconSize = if (pillHeight < 52.dp) 36.dp else 42.dp

    JarvisWidgetTheme {
        Box(
            modifier = GlanceModifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .height(pillHeight)
                    .appWidgetBackground()
                    .background(ImageProvider(R.drawable.widget_dock_capsule_bg))
                    .cornerRadius(pillHeight / 2)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                visibleSlots.forEach { slot ->
                    Box(
                        modifier = GlanceModifier.defaultWeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        DockSlotIcon(
                            slot = slot,
                            iconSize = iconSize,
                            context = context,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DockSlotIcon(
    slot: JarvisDockSlot,
    iconSize: androidx.compose.ui.unit.Dp,
    context: Context,
) {
    val label = slot.displayLabel(context)
    val launchIntent = widgetLaunchIntent(context.packageName, slot.toDeepLinkRoute())
    val slotModifier = GlanceModifier
        .size(iconSize)
        .semantics { contentDescription = label }
        .clickable(actionStartActivity(launchIntent))

    when (slot) {
        JarvisDockSlot.Live -> {
            Box(
                modifier = slotModifier
                    .cornerRadius(iconSize / 2)
                    .background(JarvisWidgetColors.liveAccent),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_widget_live),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(JarvisWidgetColors.onLiveAccent),
                    modifier = GlanceModifier.size(22.dp),
                )
            }
        }

        JarvisDockSlot.Voice -> {
            Box(
                modifier = slotModifier
                    .cornerRadius(iconSize / 2)
                    .background(JarvisWidgetColors.voiceAccent),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_widget_voice),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(JarvisWidgetColors.onVoiceAccent),
                    modifier = GlanceModifier.size(22.dp),
                )
            }
        }

        is JarvisDockSlot.MiniApp -> {
            val iconRes = AppCatalog.entries[slot.ns]?.icon ?: R.drawable.ic_app_lists
            Box(
                modifier = slotModifier.cornerRadius(13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    provider = ImageProvider(iconRes),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = GlanceModifier
                        .size(iconSize)
                        .cornerRadius(13.dp),
                )
            }
        }

        is JarvisDockSlot.Collection -> {
            val swatch = CollectionShortcutPalette.swatchById(slot.swatchId)
            val glyph = CollectionShortcutPalette.glyphById(slot.glyphId)
            Box(
                modifier = slotModifier
                    .cornerRadius(13.dp)
                    .background(ColorProvider(swatch.background)),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    provider = ImageProvider(glyph.iconRes),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(ColorProvider(swatch.foreground)),
                    modifier = GlanceModifier.size(22.dp),
                )
            }
        }
    }
}

class JarvisDockWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = JarvisDockWidget()
}
