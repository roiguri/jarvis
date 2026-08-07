package com.jarvis.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.R
import com.jarvis.app.ui.theme.LocalJarvisColors

private val DRAWER_SHAPE = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)

/** How much of the window a drawer may take. **The gap above it is load-bearing**: what is left
 * of the screen behind the scrim is what says this is a layer over the page rather than a new
 * page, so a drawer long enough to fill the window would stop reading as one. */
private const val MAX_WINDOW_FRACTION = 0.74f

private val HANDLE_WIDTH = 38.dp
private val HANDLE_HEIGHT = 4.dp
private const val HANDLE_ALPHA = 0.14f
private const val SCRIM_ALPHA = 0.34f

private val CLOSE_SIZE = 32.dp
private val CLOSE_SHAPE = RoundedCornerShape(10.dp)
private val CLOSE_GLYPH_SIZE = 15.dp
private val CLOSE_BORDER_WIDTH = 1.dp

/**
 * A drawer over the page: scrim, a sheet up from the bottom, a heading, and whatever the caller
 * puts under it.
 *
 * **Two dismiss paths, deliberately.** The handle and the scrim are the gesture, the `×` is the
 * one you can *see* — a sheet whose only exit is a swipe is a sheet a first-time reader is stuck
 * in. Back is [ModalBottomSheet]'s own and needs nothing here.
 *
 * The content is a [ColumnScope], so a caller with a list gives it `weight(1f, fill = false)` and
 * the heading stays put while only the list scrolls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BottomDrawer(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalJarvisColors.current
    val windowHeight = LocalWindowInfo.current.containerSize.height
    val maxHeight = with(LocalDensity.current) { windowHeight.toDp() } * MAX_WINDOW_FRACTION

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        modifier = modifier,
        shape = DRAWER_SHAPE,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onBackground,
        scrimColor = MaterialTheme.colorScheme.onBackground.copy(alpha = SCRIM_ALPHA),
        dragHandle = { DrawerHandle() },
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = maxHeight)
                .padding(start = 16.dp, end = 16.dp, bottom = 18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.25).sp,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            fontSize = 12.sp,
                            color = colors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                CloseButton(onClick = onDismiss)
            }
            content()
        }
    }
}

/** The grab bar. Material's own is a wider, heavier lozenge; this is the design's. */
@Composable
private fun DrawerHandle() {
    Box(
        modifier = Modifier.padding(top = 8.dp, bottom = 10.dp),
    ) {
        Box(
            modifier = Modifier
                .width(HANDLE_WIDTH)
                .heightIn(min = HANDLE_HEIGHT, max = HANDLE_HEIGHT)
                .clip(RoundedCornerShape(HANDLE_HEIGHT / 2))
                .background(MaterialTheme.colorScheme.onBackground.copy(alpha = HANDLE_ALPHA)),
        )
    }
}

/**
 * The visible dismiss. Drawn at 32 dp, so the target is an invisible box around it and the
 * press feedback is moved back onto the drawn square by hand — both halves of the rule, since
 * either alone leaves a 48 dp block either at rest or on press.
 */
@Composable
private fun CloseButton(onClick: () -> Unit) {
    val colors = LocalJarvisColors.current
    val interactions = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .clickable(
                interactionSource = interactions,
                indication = null,
                onClick = onClick,
            )
            .size(48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(CLOSE_SIZE)
                .clip(CLOSE_SHAPE)
                .background(colors.emptyStateSurface)
                .border(CLOSE_BORDER_WIDTH, colors.borderCard, CLOSE_SHAPE)
                .indication(interactions, ripple()),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = "Close",
                tint = colors.iconPrimary,
                modifier = Modifier.size(CLOSE_GLYPH_SIZE),
            )
        }
    }
}
