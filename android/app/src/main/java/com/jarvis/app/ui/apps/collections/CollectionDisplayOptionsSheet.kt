package com.jarvis.app.ui.apps.collections

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.apps.CollectionLayout
import com.jarvis.app.ui.components.BottomDrawer
import com.jarvis.app.ui.theme.LocalJarvisColors

private val TILE_SHAPE = RoundedCornerShape(16.dp)

/**
 * Per-collection display options sheet, opened from the collection's own controls row (never
 * `AppHeader`) when the collection schema declares at least one `file` field.
 */
@Composable
fun CollectionDisplayOptionsSheet(
    collectionName: String,
    layout: CollectionLayout,
    onSelectLayout: (CollectionLayout) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalJarvisColors.current
    BottomDrawer(
        title = "Display options",
        subtitle = "$collectionName · saved for this collection",
        onDismiss = onDismiss,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        ) {
            Text(
                text = "LAYOUT",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
                color = colors.textTertiary,
                modifier = Modifier.padding(start = 2.dp),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
            ) {
                LayoutTile(
                    title = "Compact list",
                    subtitle = "Aligned thumbnails, dense rows",
                    icon = Icons.AutoMirrored.Filled.List,
                    selected = layout == CollectionLayout.LIST,
                    onClick = {
                        onSelectLayout(CollectionLayout.LIST)
                        onDismiss()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                LayoutTile(
                    title = "Visual cards",
                    subtitle = "Photo banners & split previews",
                    icon = Icons.Filled.Menu,
                    selected = layout == CollectionLayout.CARDS,
                    onClick = {
                        onSelectLayout(CollectionLayout.CARDS)
                        onDismiss()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }
    }
}

@Composable
private fun LayoutTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val accent = MaterialTheme.colorScheme.primary
    val fill = if (selected) accent.copy(alpha = 0.12f) else MaterialTheme.colorScheme.background
    val borderColor = if (selected) accent else colors.borderCard
    val borderWidth = if (selected) 1.5.dp else 1.dp

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .clip(TILE_SHAPE)
            .background(fill)
            .border(borderWidth, borderColor, TILE_SHAPE)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(12.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) accent else colors.iconPrimary,
                modifier = Modifier.size(20.dp),
            )
            if (selected) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(accent),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                color = colors.textSecondary,
            )
        }
    }
}
