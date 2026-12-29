package com.jarvis.app.ui.widgets

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.lifecycle.lifecycleScope
import com.jarvis.app.JarvisApplication
import com.jarvis.app.R
import com.jarvis.app.data.apps.CollectionSummaryDto
import com.jarvis.app.data.apps.CollectionsHomeDto
import com.jarvis.app.data.theme.ThemeChoice
import com.jarvis.app.ui.apps.AppCatalog
import com.jarvis.app.ui.components.BottomDrawer
import com.jarvis.app.ui.components.TouchTargetBox
import com.jarvis.app.ui.shortcuts.CollectionShortcutPalette
import com.jarvis.app.ui.shortcuts.CollectionShortcutSheetContent
import com.jarvis.app.ui.theme.JarvisTheme
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Configuration activity for [JarvisDockWidget], launched when placing or reconfiguring the
 * resizable rounded capsule dock (`2x1`–`5x1`).
 */
class JarvisDockConfigActivity : ComponentActivity() {

    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        // Default to CANCELED per Android AppWidget configuration contract so back/cancel aborts
        // initial placement without leaving an unconfigured widget behind.
        setResult(
            RESULT_CANCELED,
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
        )

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val configStore = DataStoreJarvisDockConfigStore(this)
        val container = (application as? JarvisApplication)?.container

        setContent {
            var themeChoice by remember { mutableStateOf(ThemeChoice.System) }
            var slots by remember { mutableStateOf(JarvisDockConfig.DEFAULT_SLOTS) }
            var collections by remember { mutableStateOf<List<CollectionSummaryDto>>(emptyList()) }
            var saving by remember { mutableStateOf(false) }

            LaunchedEffect(appWidgetId) {
                withContext(Dispatchers.IO) {
                    val savedTheme = container?.themePreferenceStore?.choice?.first() ?: ThemeChoice.System
                    val savedSlots = configStore.get(appWidgetId)
                    val cachedHome = container?.appQueryClient?.peek(
                        ns = "collections",
                        entryId = "home",
                        params = emptyMap(),
                        deserializer = CollectionsHomeDto.serializer(),
                    )?.value
                    val activeCollections = cachedHome?.collections
                        .orEmpty()
                        .filterNot { it.archived }

                    withContext(Dispatchers.Main) {
                        themeChoice = savedTheme
                        slots = savedSlots
                        collections = activeCollections
                    }
                }
            }

            val darkTheme = when (themeChoice) {
                ThemeChoice.System -> isSystemInDarkTheme()
                ThemeChoice.Light -> false
                ThemeChoice.Dark -> true
            }

            JarvisTheme(darkTheme = darkTheme, dynamicColor = false) {
                JarvisDockConfigScreen(
                    slots = slots,
                    availableCollections = collections,
                    saving = saving,
                    onMoveUp = { index ->
                        slots = JarvisDockConfig.moveSlot(slots, index, index - 1)
                    },
                    onMoveDown = { index ->
                        slots = JarvisDockConfig.moveSlot(slots, index, index + 1)
                    },
                    onRemove = { index ->
                        slots = JarvisDockConfig.removeSlot(slots, index)
                    },
                    onAddSlot = { slot ->
                        slots = JarvisDockConfig.addSlot(slots, slot)
                    },
                    onCancel = { finish() },
                    onSave = {
                        if (saving) return@JarvisDockConfigScreen
                        saving = true
                        val toPersist = slots
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) {
                                configStore.save(appWidgetId, toPersist)
                            }
                            runCatching {
                                val glanceId = GlanceAppWidgetManager(this@JarvisDockConfigActivity)
                                    .getGlanceIdBy(appWidgetId)
                                JarvisDockWidget().update(this@JarvisDockConfigActivity, glanceId)
                            }
                            setResult(
                                RESULT_OK,
                                Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
                            )
                            finish()
                        }
                    },
                )
            }
        }
    }
}

@Composable
internal fun JarvisDockConfigScreen(
    slots: List<JarvisDockSlot>,
    availableCollections: List<CollectionSummaryDto>,
    saving: Boolean,
    onMoveUp: (Int) -> Unit,
    onMoveDown: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onAddSlot: (JarvisDockSlot) -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    val context = LocalContext.current
    val colors = LocalJarvisColors.current
    var pickingCollection by remember { mutableStateOf<CollectionSummaryDto?>(null) }

    val selectedKeys = remember(slots) { slots.map { it.stableKey }.toSet() }
    val canAddMore = slots.size < JarvisDockConfig.MAX_SLOTS
    val canRemove = slots.size > JarvisDockConfig.MIN_SLOTS

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            // Top bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.widget_dock_config_title),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "Pick up to ${JarvisDockConfig.MAX_SLOTS} shortcuts · resize 2×1 to 5×1",
                        fontSize = 13.sp,
                        color = colors.textSecondary,
                    )
                }
                TouchTargetBox(
                    onClick = onCancel,
                    modifier = Modifier.semantics { contentDescription = "Close" },
                ) { rippleModifier ->
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .then(rippleModifier),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = null,
                            tint = colors.iconPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // Scrollable configuration body
            Column(
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                // Live Option 2 capsule dock preview
                DockCapsulePreviewCard(slots = slots)

                // Active dock slots with reorder & remove
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("DOCK SLOTS (${slots.size}/${JarvisDockConfig.MAX_SLOTS})")
                    slots.forEachIndexed { index, slot ->
                        ActiveDockSlotRow(
                            slot = slot,
                            label = slot.displayLabel(context),
                            subtitle = slotKindSubtitle(slot),
                            canMoveUp = index > 0,
                            canMoveDown = index < slots.lastIndex,
                            canRemove = canRemove,
                            onMoveUp = { onMoveUp(index) },
                            onMoveDown = { onMoveDown(index) },
                            onRemove = { onRemove(index) },
                        )
                    }
                }

                // Built-in quick actions & mini-apps
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("QUICK ACTIONS & MINI-APPS")
                    JarvisDockConfig.BUILT_IN_SLOTS.forEach { candidate ->
                        val isAdded = candidate.stableKey in selectedKeys
                        AddableSlotRow(
                            slot = candidate,
                            label = candidate.displayLabel(context),
                            subtitle = slotKindSubtitle(candidate),
                            isAdded = isAdded,
                            enabled = !isAdded && canAddMore,
                            onClick = { onAddSlot(candidate) },
                        )
                    }
                }

                // Tier 2 custom collections
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("COLLECTIONS")
                    if (availableCollections.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .border(1.dp, colors.borderCard, RoundedCornerShape(16.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            Text(
                                text = "Open Collections in Jarvis once to pick a specific collection here.",
                                fontSize = 13.sp,
                                color = colors.textSecondary,
                            )
                        }
                    } else {
                        availableCollections.forEach { collection ->
                            val key = "collection:${collection.collectionId}"
                            val existing = slots.firstOrNull { it.stableKey == key } as? JarvisDockSlot.Collection
                            val previewSlot = existing ?: JarvisDockSlot.Collection(
                                collectionId = collection.collectionId,
                                name = collection.name,
                            )
                            AddableSlotRow(
                                slot = previewSlot,
                                label = collection.name.ifBlank { "Collection" },
                                subtitle = if (existing != null) "Tap to customize style" else "Collection · customize icon",
                                isAdded = existing != null,
                                enabled = existing != null || canAddMore,
                                onClick = { pickingCollection = collection },
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
            }

            // Anchored primary Save CTA
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Button(
                    onClick = onSave,
                    enabled = !saving && slots.isNotEmpty(),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text(
                        text = if (saving) "Saving…" else "Save dock",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }

    // Collection style customizer reusing CollectionShortcutPalette swatches + 24 glyphs
    pickingCollection?.let { target ->
        val existing = slots.firstOrNull { it.stableKey == "collection:${target.collectionId}" }
            as? JarvisDockSlot.Collection
        val initialSwatchIndex = existing?.let { slot ->
            CollectionShortcutPalette.swatches.indexOfFirst { it.id == slot.swatchId }.takeIf { it >= 0 }
        } ?: 0
        val initialGlyphIndex = existing?.let { slot ->
            CollectionShortcutPalette.glyphs.indexOfFirst { it.id == slot.glyphId }.takeIf { it >= 0 }
        } ?: 0

        var selectedSwatchIndex by rememberSaveable(target.collectionId) {
            mutableIntStateOf(initialSwatchIndex)
        }
        var selectedGlyphIndex by rememberSaveable(target.collectionId) {
            mutableIntStateOf(initialGlyphIndex)
        }
        val displayLabel = target.name.trim().ifEmpty { "Collection" }

        BottomDrawer(
            title = if (existing != null) "Customize dock icon" else "Add collection to dock",
            subtitle = "Opens $displayLabel directly",
            onDismiss = { pickingCollection = null },
        ) {
            CollectionShortcutSheetContent(
                displayLabel = displayLabel,
                selectedSwatchIndex = selectedSwatchIndex,
                selectedGlyphIndex = selectedGlyphIndex,
                onSelectSwatch = { selectedSwatchIndex = it },
                onSelectGlyph = { selectedGlyphIndex = it },
                actionLabel = if (existing != null) "Update icon" else "Add to dock",
                onPinClick = {
                    val swatch = CollectionShortcutPalette.swatches[
                        selectedSwatchIndex.coerceIn(CollectionShortcutPalette.swatches.indices)
                    ]
                    val glyph = CollectionShortcutPalette.glyphs[
                        selectedGlyphIndex.coerceIn(CollectionShortcutPalette.glyphs.indices)
                    ]
                    onAddSlot(
                        JarvisDockSlot.Collection(
                            collectionId = target.collectionId,
                            name = displayLabel,
                            swatchId = swatch.id,
                            glyphId = glyph.id,
                        ),
                    )
                    pickingCollection = null
                },
                scrollableBodyModifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            )
        }
    }
}

@Composable
private fun DockCapsulePreviewCard(slots: List<JarvisDockSlot>) {
    val context = LocalContext.current
    val colors = LocalJarvisColors.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderCard, RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 18.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
            modifier = Modifier
                .fillMaxWidth()
                .height(76.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.background)
                .border(1.dp, colors.borderCard, RoundedCornerShape(20.dp))
                .padding(horizontal = 6.dp, vertical = 6.dp),
        ) {
            slots.forEach { slot ->
                val shortLabel = when (slot) {
                    JarvisDockSlot.Live -> stringResource(R.string.widget_live_short_label)
                    JarvisDockSlot.Voice -> stringResource(R.string.widget_voice_short_label)
                    is JarvisDockSlot.MiniApp -> slot.displayLabel(context)
                    is JarvisDockSlot.Collection -> slot.displayLabel(context)
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    DockSlotBadge(slot = slot)
                    Text(
                        text = shortLabel,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Text(
            text = "Order decides which icons appear at narrower widths",
            fontSize = 12.sp,
            color = colors.textTertiary,
        )
    }
}

@Composable
private fun ActiveDockSlotRow(
    slot: JarvisDockSlot,
    label: String,
    subtitle: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    canRemove: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = LocalJarvisColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderCard, RoundedCornerShape(16.dp))
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    ) {
        DockSlotBadge(slot = slot)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TouchTargetBox(
                onClick = onMoveUp,
                enabled = canMoveUp,
                modifier = Modifier.semantics { contentDescription = "Move $label up" },
            ) { rippleModifier ->
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .then(rippleModifier),
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowUp,
                        contentDescription = null,
                        tint = if (canMoveUp) colors.iconPrimary else colors.textQuaternary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            TouchTargetBox(
                onClick = onMoveDown,
                enabled = canMoveDown,
                modifier = Modifier.semantics { contentDescription = "Move $label down" },
            ) { rippleModifier ->
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .then(rippleModifier),
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = if (canMoveDown) colors.iconPrimary else colors.textQuaternary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            TouchTargetBox(
                onClick = onRemove,
                enabled = canRemove,
                modifier = Modifier.semantics { contentDescription = "Remove $label" },
            ) { rippleModifier ->
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .then(rippleModifier),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = null,
                        tint = if (canRemove) colors.iconPrimary else colors.textQuaternary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun AddableSlotRow(
    slot: JarvisDockSlot,
    label: String,
    subtitle: String,
    isAdded: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalJarvisColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderCard, RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        DockSlotBadge(slot = slot)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = if (isAdded) Icons.Filled.Check else Icons.Filled.Add,
            contentDescription = null,
            tint = when {
                isAdded -> MaterialTheme.colorScheme.primary
                enabled -> colors.iconPrimary
                else -> colors.textQuaternary
            },
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun DockSlotBadge(slot: JarvisDockSlot) {
    when (slot) {
        JarvisDockSlot.Live -> {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_widget_live),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        JarvisDockSlot.Voice -> {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.error),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_widget_voice),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onError,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        is JarvisDockSlot.MiniApp -> {
            val iconRes = AppCatalog.entries[slot.ns]?.icon ?: R.drawable.ic_app_lists
            val tileShape = RoundedCornerShape(12.dp)
            Image(
                painter = painterResource(iconRes),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(40.dp)
                    .clip(tileShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, tileShape),
            )
        }

        is JarvisDockSlot.Collection -> {
            val swatch = CollectionShortcutPalette.swatchById(slot.swatchId)
            val glyph = CollectionShortcutPalette.glyphById(slot.glyphId)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(swatch.background),
            ) {
                Icon(
                    painter = painterResource(glyph.iconRes),
                    contentDescription = null,
                    tint = swatch.foreground,
                    modifier = Modifier.size(21.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    val colors = LocalJarvisColors.current
    Text(
        text = text,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.8.sp,
        color = colors.textTertiary,
        modifier = Modifier.padding(start = 2.dp),
    )
}

private fun slotKindSubtitle(slot: JarvisDockSlot): String = when (slot) {
    JarvisDockSlot.Live -> "Voice & avatar session"
    JarvisDockSlot.Voice -> "Hands-free voice message"
    is JarvisDockSlot.MiniApp -> "Mini-app"
    is JarvisDockSlot.Collection -> "Collection"
}
