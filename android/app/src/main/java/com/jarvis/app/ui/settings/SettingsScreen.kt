package com.jarvis.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarvis.app.data.theme.ThemeChoice
import com.jarvis.app.ui.components.CONTENT_MAX_WIDTH
import com.jarvis.app.ui.components.GLYPH_MOON
import com.jarvis.app.ui.components.SvgGlyph
import com.jarvis.app.ui.components.TopBar
import com.jarvis.app.ui.theme.Background
import com.jarvis.app.ui.theme.DarkPaper
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CARD_SHAPE = RoundedCornerShape(18.dp)
private val TILE_SHAPE = RoundedCornerShape(14.dp)
private val SWATCH_SHAPE = RoundedCornerShape(8.dp)

/** The icon tile's width, and so how far the tiles below the Theme row are indented to sit under its text. */
private val ICON_TILE = 38.dp
private val TILE_INDENT = 15.dp + ICON_TILE + 13.dp

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme by viewModel.theme.collectAsStateWithLifecycle()
    val colors = LocalJarvisColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            // An overlay destination paints its own ground: the chat stays composed beneath it
            // while it arrives.
            .background(MaterialTheme.colorScheme.background),
    ) {
        TopBar {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
            Text(
                text = "Settings",
                fontSize = 19.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 6.dp),
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                )
                .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(modifier = Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxWidth()) {
                Text(
                    text = "APPEARANCE",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.07.em,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 9.dp),
                )
                ThemeCard(selected = theme, onSelect = viewModel::selectTheme)
            }
        }
    }
}

@Composable
private fun ThemeCard(selected: ThemeChoice?, onSelect: (ThemeChoice) -> Unit) {
    val colors = LocalJarvisColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderField, CARD_SHAPE),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(ICON_TILE)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.chipBackground),
                contentAlignment = Alignment.Center,
            ) {
                SvgGlyph(pathData = GLYPH_MOON, size = 19.dp, tint = colors.iconPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Theme",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                // Always drawn, and filled in once the store answers, so the row does not grow a
                // line when it does.
                Text(
                    text = selected?.label().orEmpty(),
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    color = colors.textSecondary,
                    modifier = Modifier.heightIn(min = 16.dp),
                )
            }
        }
        Row(
            modifier = Modifier
                .selectableGroup()
                .padding(start = TILE_INDENT, end = 15.dp, bottom = 15.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeChoice.entries.forEach { choice ->
                ThemeTile(
                    choice = choice,
                    selected = choice == selected,
                    onClick = { onSelect(choice) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ThemeTile(
    choice: ThemeChoice,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val accent = MaterialTheme.colorScheme.primary
    Column(
        modifier = modifier
            .clip(TILE_SHAPE)
            .background(if (selected) accent.copy(alpha = 0.10f) else Color.Transparent)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) accent else colors.borderField,
                shape = TILE_SHAPE,
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Swatch(choice)
        Text(
            text = choice.label(),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
            color = if (selected) accent else colors.textSecondary,
        )
    }
}

/**
 * What the theme looks like, drawn in that theme's own ground whichever theme is showing. The
 * grounds are the palette's two papers themselves rather than tokens: a token would repaint the
 * Light swatch dark while Dark is active, which is the opposite of what it is for.
 */
@Composable
private fun Swatch(choice: ThemeChoice) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .clip(SWATCH_SHAPE)
            .border(1.dp, colors.borderGhost, SWATCH_SHAPE),
    ) {
        val (left, right) = when (choice) {
            ThemeChoice.Light -> Background to Background
            ThemeChoice.Dark -> DarkPaper to DarkPaper
            ThemeChoice.System -> Background to DarkPaper
        }
        Box(modifier = Modifier.weight(1f).fillMaxHeight().background(left))
        Box(modifier = Modifier.weight(1f).fillMaxHeight().background(right))
    }
}

private fun ThemeChoice.label(): String = when (this) {
    ThemeChoice.Light -> "Light"
    ThemeChoice.Dark -> "Dark"
    ThemeChoice.System -> "System"
}
