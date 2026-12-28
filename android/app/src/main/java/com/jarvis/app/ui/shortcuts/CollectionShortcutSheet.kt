package com.jarvis.app.ui.shortcuts

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.R
import com.jarvis.app.data.shortcuts.AppShortcutPinner
import com.jarvis.app.ui.components.BottomDrawer
import com.jarvis.app.ui.components.TouchTargetBox
import com.jarvis.app.ui.theme.LocalJarvisColors

private val PREVIEW_SIZE = 68.dp
private val SHAPE_PILL_SIZE = 30.dp
private val SHAPE_PILL_CORNER = RoundedCornerShape(10.dp)
private val SHAPE_SILHOUETTE_SIZE = 14.dp
private val SWATCH_DOT_SIZE = 34.dp
private val GLYPH_CELL_SIZE = 42.dp
private val GLYPH_CELL_SHAPE = RoundedCornerShape(13.dp)
private const val GLYPH_GRID_COLUMNS = 6

/**
 * Subtle header action to pin the current mini-app or collection to the home screen.
 *
 * Hidden when the active launcher does not support pinned shortcuts so the header never displays
 * a dead control. Uses [TouchTargetBox] to guarantee a 48 dp hit target with a circular ripple.
 */
@Composable
fun AppPinShortcutButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "Pin to home screen",
) {
    val context = LocalContext.current
    val supported = remember(context) { AppShortcutPinner.isPinShortcutSupported(context) }
    if (!supported) return

    val colors = LocalJarvisColors.current
    TouchTargetBox(
        onClick = onClick,
        modifier = modifier.semantics { this.contentDescription = contentDescription },
    ) { rippleModifier ->
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .then(rippleModifier),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_shortcut_pin),
                contentDescription = null,
                tint = colors.iconPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * Convenience pin action for a catalogued mini-app header. Triggers the system pin-shortcut sheet
 * directly with the mini-app's frameless adaptive icon artwork.
 */
@Composable
fun MiniAppPinShortcutButton(
    ns: String,
    label: String,
    iconRes: Int,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    AppPinShortcutButton(
        onClick = {
            val requested = AppShortcutPinner.pinMiniApp(
                context = context,
                ns = ns,
                label = label,
                iconRes = iconRes,
            )
            if (!requested) {
                Toast.makeText(
                    context,
                    "Your launcher doesn't support pinned shortcuts",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        },
        modifier = modifier,
    )
}

/**
 * Customizer bottom sheet for pinning a specific Collection (`jarvis://app/collections/<id>`) as a
 * frameless 1x1 home-screen shortcut with a live preview, curated `Color.kt` swatches, and curated
 * vector glyphs.
 */
@Composable
fun CollectionShortcutSheet(
    collectionId: Int,
    collectionName: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val swatches = CollectionShortcutPalette.swatches
    val glyphs = CollectionShortcutPalette.glyphs

    var selectedSwatchIndex by rememberSaveable(collectionId) { mutableIntStateOf(0) }
    var selectedGlyphIndex by rememberSaveable(collectionId) { mutableIntStateOf(0) }
    var selectedShapeOrdinal by rememberSaveable(collectionId) {
        mutableIntStateOf(PreviewIconShape.Circle.ordinal)
    }

    val swatch = swatches[selectedSwatchIndex.coerceIn(swatches.indices)]
    val glyph = glyphs[selectedGlyphIndex.coerceIn(glyphs.indices)]
    val previewShape = PreviewIconShape.entries[
        selectedShapeOrdinal.coerceIn(PreviewIconShape.entries.indices)
    ]
    val displayLabel = collectionName.trim().ifEmpty { "Collection" }

    BottomDrawer(
        title = "Pin to home screen",
        subtitle = "Opens $displayLabel directly",
        onDismiss = onDismiss,
    ) {
        CollectionShortcutSheetContent(
            displayLabel = displayLabel,
            selectedSwatchIndex = selectedSwatchIndex,
            selectedGlyphIndex = selectedGlyphIndex,
            previewShape = previewShape,
            onSelectSwatch = { selectedSwatchIndex = it },
            onSelectGlyph = { selectedGlyphIndex = it },
            onSelectPreviewShape = { selectedShapeOrdinal = it.ordinal },
            onPinClick = {
                val requested = AppShortcutPinner.pinCollection(
                    context = context,
                    collectionId = collectionId,
                    label = displayLabel,
                    backgroundArgb = swatch.background.toArgb(),
                    glyphArgb = swatch.foreground.toArgb(),
                    glyphRes = glyph.iconRes,
                )
                if (!requested) {
                    Toast.makeText(
                        context,
                        "Your launcher doesn't support pinned shortcuts",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                onDismiss()
            },
            scrollableBodyModifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CollectionShortcutSheetContent(
    displayLabel: String,
    selectedSwatchIndex: Int,
    selectedGlyphIndex: Int,
    previewShape: PreviewIconShape,
    onSelectSwatch: (Int) -> Unit,
    onSelectGlyph: (Int) -> Unit,
    onSelectPreviewShape: (PreviewIconShape) -> Unit,
    onPinClick: () -> Unit,
    modifier: Modifier = Modifier,
    scrollableBodyModifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val swatches = CollectionShortcutPalette.swatches
    val glyphs = CollectionShortcutPalette.glyphs
    val swatch = swatches[selectedSwatchIndex.coerceIn(swatches.indices)]
    val glyph = glyphs[selectedGlyphIndex.coerceIn(glyphs.indices)]

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = scrollableBodyModifier.fillMaxWidth(),
        ) {
            // Live 1x1 launcher icon preview with interactive 4-shape mask switcher.
            // Stock Android 12-16 launchers do not expose their private icon mask, so letting the
            // user toggle Circle / Squircle / Rounded / Teardrop gives an honest preview while the
            // pinned shortcut still ships a full-bleed adaptive bitmap masked by the launcher.
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.background)
                    .border(1.dp, colors.borderCard, RoundedCornerShape(18.dp))
                    .padding(top = 16.dp, bottom = 4.dp, start = 16.dp, end = 16.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(PREVIEW_SIZE)
                        .clip(previewShape.shape)
                        .background(swatch.background),
                ) {
                    Icon(
                        painter = painterResource(glyph.iconRes),
                        contentDescription = null,
                        tint = swatch.foreground,
                        modifier = Modifier.size(34.dp),
                    )
                }
                Text(
                    text = displayLabel,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PreviewIconShape.entries.forEach { option ->
                        val isSelected = option == previewShape
                        val accent = MaterialTheme.colorScheme.primary
                        val pillBg = if (isSelected) {
                            accent.copy(alpha = 0.14f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                        val pillBorder = if (isSelected) accent else colors.borderCard
                        val shapeFill = if (isSelected) {
                            accent.copy(alpha = 0.24f)
                        } else {
                            colors.iconPrimary.copy(alpha = 0.08f)
                        }
                        val shapeStroke = if (isSelected) accent else colors.textTertiary
                        TouchTargetBox(
                            onClick = { onSelectPreviewShape(option) },
                            role = Role.RadioButton,
                            modifier = Modifier.semantics {
                                contentDescription = "Preview as ${option.label}"
                                selected = isSelected
                            },
                        ) { rippleModifier ->
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(SHAPE_PILL_SIZE)
                                    .clip(SHAPE_PILL_CORNER)
                                    .background(pillBg)
                                    .border(
                                        width = if (isSelected) 1.5.dp else 1.dp,
                                        color = pillBorder,
                                        shape = SHAPE_PILL_CORNER,
                                    )
                                    .then(rippleModifier),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(SHAPE_SILHOUETTE_SIZE)
                                        .clip(option.shape)
                                        .background(shapeFill)
                                        .border(1.5.dp, shapeStroke, option.shape),
                                )
                            }
                        }
                    }
                }
            }

            // Color swatch picker
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "COLOR",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(start = 2.dp),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    swatches.forEachIndexed { index, item ->
                        val isSelected = index == selectedSwatchIndex
                        TouchTargetBox(
                            onClick = { onSelectSwatch(index) },
                            role = Role.RadioButton,
                            modifier = Modifier.semantics {
                                contentDescription = item.label
                                selected = isSelected
                            },
                        ) { rippleModifier ->
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(SWATCH_DOT_SIZE + 6.dp)
                                    .clip(CircleShape)
                                    .then(
                                        if (isSelected) {
                                            Modifier.border(
                                                2.dp,
                                                MaterialTheme.colorScheme.primary,
                                                CircleShape,
                                            )
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .then(rippleModifier)
                                    .padding(3.dp),
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(SWATCH_DOT_SIZE)
                                        .clip(CircleShape)
                                        .background(item.background)
                                        .border(1.dp, colors.borderCard, CircleShape),
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = null,
                                            tint = item.foreground,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Curated 24-glyph picker arranged in a balanced 6x4 grid
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "ICON",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(start = 2.dp),
                )
                FlowRow(
                    maxItemsInEachRow = GLYPH_GRID_COLUMNS,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    glyphs.forEachIndexed { index, item ->
                        val isSelected = index == selectedGlyphIndex
                        val accent = MaterialTheme.colorScheme.primary
                        val fill = if (isSelected) {
                            accent.copy(alpha = 0.14f)
                        } else {
                            MaterialTheme.colorScheme.background
                        }
                        val borderColor = if (isSelected) accent else colors.borderCard
                        TouchTargetBox(
                            onClick = { onSelectGlyph(index) },
                            role = Role.RadioButton,
                            modifier = Modifier.semantics {
                                contentDescription = item.label
                                selected = isSelected
                            },
                        ) { rippleModifier ->
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(GLYPH_CELL_SIZE)
                                    .clip(GLYPH_CELL_SHAPE)
                                    .background(fill)
                                    .border(
                                        width = if (isSelected) 1.5.dp else 1.dp,
                                        color = borderColor,
                                        shape = GLYPH_CELL_SHAPE,
                                    )
                                    .then(rippleModifier),
                            ) {
                                Icon(
                                    painter = painterResource(item.iconRes),
                                    contentDescription = null,
                                    tint = if (isSelected) accent else colors.iconPrimary,
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Primary pin CTA stays anchored at the bottom so scrolling the picker never hides it.
        Row(modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = onPinClick,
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
                    text = "Pin to home screen",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
