package com.jarvis.app.ui.widgets

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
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
        val store = if (appWidgetId != null) configStoreFactory(context) else null
        val initialSlots = if (appWidgetId != null && store != null) {
            store.get(appWidgetId)
        } else {
            JarvisDockConfig.DEFAULT_SLOTS
        }
        provideContent {
            if (appWidgetId != null && store != null) {
                JarvisDockWidgetReactiveContent(
                    store = store,
                    appWidgetId = appWidgetId,
                    initialSlots = initialSlots,
                )
            } else {
                JarvisDockWidgetContent(slots = initialSlots)
            }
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
internal fun JarvisDockWidgetReactiveContent(
    store: JarvisDockConfigStore,
    appWidgetId: Int,
    initialSlots: List<JarvisDockSlot>,
) {
    val slotsFlow = remember(store, appWidgetId) { store.observe(appWidgetId) }
    val slots by slotsFlow.collectAsState(initial = initialSlots)
    JarvisDockWidgetContent(slots = slots)
}

@Composable
internal fun JarvisDockWidgetContent(slots: List<JarvisDockSlot>) {
    val context = LocalContext.current
    val size = LocalSize.current
    val maxSlots = JarvisDockConfig.slotCountForWidth(size.width.value)
    val sanitized = JarvisDockConfig.sanitizeSlots(slots)
    val visibleSlots = sanitized.take(maxSlots)

    val dockHeight = size.height.coerceIn(66.dp, 82.dp)
    val iconSize = if (dockHeight < 72.dp) 36.dp else 40.dp

    JarvisWidgetTheme {
        Box(
            modifier = GlanceModifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .height(dockHeight)
                    .appWidgetBackground()
                    .background(ImageProvider(R.drawable.widget_dock_capsule_bg))
                    .cornerRadius(dockHeight / 2)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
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
    iconSize: Dp,
    context: Context,
) {
    val label = slot.displayLabel(context)
    val shortLabel = when (slot) {
        JarvisDockSlot.Live -> context.getString(R.string.widget_live_short_label)
        JarvisDockSlot.Voice -> context.getString(R.string.widget_voice_short_label)
        is JarvisDockSlot.MiniApp -> label
        is JarvisDockSlot.Collection -> label
    }
    val launchIntent = widgetLaunchIntent(context.packageName, slot.toDeepLinkRoute())
    val iconCorner = 12.dp

    Column(
        modifier = GlanceModifier
            .fillMaxWidth()
            .semantics { contentDescription = label }
            .clickable(actionStartActivity(launchIntent)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when (slot) {
            JarvisDockSlot.Live -> {
                Box(
                    modifier = GlanceModifier
                        .size(iconSize)
                        .cornerRadius(iconSize / 2)
                        .background(JarvisWidgetColors.liveAccent),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        provider = ImageProvider(R.drawable.ic_widget_live),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(JarvisWidgetColors.onLiveAccent),
                        modifier = GlanceModifier.size(20.dp),
                    )
                }
            }

            JarvisDockSlot.Voice -> {
                Box(
                    modifier = GlanceModifier
                        .size(iconSize)
                        .cornerRadius(iconSize / 2)
                        .background(JarvisWidgetColors.voiceAccent),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        provider = ImageProvider(R.drawable.ic_widget_voice),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(JarvisWidgetColors.onVoiceAccent),
                        modifier = GlanceModifier.size(20.dp),
                    )
                }
            }

            is JarvisDockSlot.MiniApp -> {
                val iconRes = AppCatalog.entries[slot.ns]?.icon ?: R.drawable.ic_app_lists
                Box(
                    modifier = GlanceModifier
                        .size(iconSize)
                        .cornerRadius(iconCorner)
                        .background(JarvisWidgetColors.cardBorder)
                        .padding(1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        provider = ImageProvider(iconRes),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = GlanceModifier
                            .fillMaxSize()
                            .cornerRadius(11.dp),
                    )
                }
            }

            is JarvisDockSlot.Collection -> {
                val swatch = CollectionShortcutPalette.swatchById(slot.swatchId)
                val glyph = CollectionShortcutPalette.glyphById(slot.glyphId)
                Box(
                    modifier = GlanceModifier
                        .size(iconSize)
                        .cornerRadius(iconCorner)
                        .background(ColorProvider(swatch.background)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        provider = ImageProvider(glyph.iconRes),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(ColorProvider(swatch.foreground)),
                        modifier = GlanceModifier.size(20.dp),
                    )
                }
            }
        }
        Spacer(modifier = GlanceModifier.height(3.dp))
        Text(
            text = shortLabel,
            maxLines = 1,
            style = TextStyle(
                color = JarvisWidgetColors.ink,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
            ),
        )
    }
}

class JarvisDockWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = JarvisDockWidget()
}
