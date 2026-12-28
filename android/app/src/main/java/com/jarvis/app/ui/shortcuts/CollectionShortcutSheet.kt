package com.jarvis.app.ui.shortcuts

import android.graphics.Matrix
import android.graphics.Path as AndroidPath
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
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
import androidx.compose.foundation.shape.GenericShape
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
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
private val SWATCH_DOT_SIZE = 34.dp
private val GLYPH_CELL_SIZE = 44.dp
private val GLYPH_CELL_SHAPE = RoundedCornerShape(14.dp)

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
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CollectionShortcutSheet(
    collectionId: Int,
    collectionName: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = LocalJarvisColors.current
    val swatches = CollectionShortcutPalette.swatches
    val glyphs = CollectionShortcutPalette.glyphs

    var selectedSwatchIndex by rememberSaveable(collectionId) { mutableIntStateOf(0) }
    var selectedGlyphIndex by rememberSaveable(collectionId) { mutableIntStateOf(0) }

    val swatch = swatches[selectedSwatchIndex.coerceIn(swatches.indices)]
    val glyph = glyphs[selectedGlyphIndex.coerceIn(glyphs.indices)]
    val displayLabel = collectionName.trim().ifEmpty { "Collection" }

    BottomDrawer(
        title = "Pin to home screen",
        subtitle = "Opens $displayLabel directly",
        onDismiss = onDismiss,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(top = 6.dp),
        ) {
            // Live 1x1 launcher icon preview matching the device's active adaptive icon mask
            // (Circle, Squircle, Rounded Square, etc. from Pixel Wallpaper & Style).
            val previewIconShape = rememberLauncherIconShape()
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.background)
                    .border(1.dp, colors.borderCard, RoundedCornerShape(18.dp))
                    .padding(vertical = 18.dp, horizontal = 16.dp),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(PREVIEW_SIZE)
                        .clip(previewIconShape)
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
            }

            // Color swatch picker
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "COLOR",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(start = 2.dp),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    swatches.forEachIndexed { index, item ->
                        val isSelected = index == selectedSwatchIndex
                        TouchTargetBox(
                            onClick = { selectedSwatchIndex = index },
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

            // Curated vector glyph picker
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "ICON",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(start = 2.dp),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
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
                            onClick = { selectedGlyphIndex = index },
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
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Primary pin CTA
            Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Button(
                    onClick = {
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
}

/**
 * Returns a Compose [Shape] matching the device's active Android launcher adaptive-icon mask
 * (Circle, Squircle, Rounded Square, Teardrop, etc.) via [AdaptiveIconDrawable.getIconMask],
 * falling back to [CircleShape] if unavailable.
 */
@Composable
private fun rememberLauncherIconShape(): Shape = remember {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        CircleShape
    } else {
        val rawMask = runCatching {
            AdaptiveIconDrawable(null, null).apply { setBounds(0, 0, 100, 100) }.iconMask
        }.getOrNull()
        if (rawMask == null || rawMask.isEmpty) {
            CircleShape
        } else {
            GenericShape { size, _ ->
                val scaled = AndroidPath(rawMask)
                val matrix = Matrix().apply {
                    setScale(size.width / 100f, size.height / 100f)
                }
                scaled.transform(matrix)
                addPath(scaled.asComposePath())
            }
        }
    }
}
