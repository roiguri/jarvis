package com.jarvis.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

/** A button label + its action, for [InfoScreenScaffold]. */
data class ScaffoldAction(val label: String, val onClick: () -> Unit)

/** Drives the icon backdrop tint and the glyph color handed to the icon slot. */
enum class IconTone { Accent, Warning, Error, Neutral }

/**
 * The shared shape behind a permission prompt or a connect-failure screen: a
 * tinted icon, a title, a body, an optional monospace diagnostic, then a primary
 * action and an optional secondary.
 *
 * Each of those states becomes a ~10-line call site instead of a near-duplicate
 * screen. The icon glyph is a slot (screens draw QR corners, a cloud, `{ }`,
 * etc.) and receives the tone's resolved color so it never hardcodes a hex.
 */
@Composable
fun InfoScreenScaffold(
    title: String,
    body: String,
    tone: IconTone,
    primaryAction: ScaffoldAction,
    modifier: Modifier = Modifier,
    detail: String? = null,
    secondaryAction: ScaffoldAction? = null,
    icon: @Composable (tint: Color) -> Unit,
) {
    val jarvis = LocalJarvisColors.current
    val colors = MaterialTheme.colorScheme
    val backdrop: Color = when (tone) {
        IconTone.Accent -> colors.primary.copy(alpha = 0.12f)
        IconTone.Warning -> jarvis.warningSurface
        IconTone.Error -> jarvis.destructiveSurface
        IconTone.Neutral -> jarvis.chipBackground
    }
    val glyphTint: Color = when (tone) {
        IconTone.Accent -> colors.primary
        IconTone.Warning -> jarvis.warning
        IconTone.Error -> colors.error
        IconTone.Neutral -> jarvis.textSecondary
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(backdrop),
                contentAlignment = Alignment.Center,
            ) {
                icon(glyphTint)
            }
            Spacer(Modifier.height(22.dp))
            Text(
                text = title,
                color = colors.onBackground,
                fontSize = 24.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.3).sp,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = body,
                color = colors.onBackground.copy(alpha = 0.72f),
                fontSize = 16.sp,
                lineHeight = 24.sp,
            )
            if (detail != null) {
                Spacer(Modifier.height(14.dp))
                MonoDetailChip(text = detail)
            }
        }
        JarvisPrimaryButton(text = primaryAction.label, onClick = primaryAction.onClick)
        if (secondaryAction != null) {
            Spacer(Modifier.height(4.dp))
            JarvisTextButton(text = secondaryAction.label, onClick = secondaryAction.onClick)
        }
    }
}
