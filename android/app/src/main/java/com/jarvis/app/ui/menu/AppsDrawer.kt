package com.jarvis.app.ui.menu

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.apps.AppsList
import com.jarvis.app.ui.components.GLYPH_CHEVRON_RIGHT
import com.jarvis.app.ui.components.GLYPH_GEAR
import com.jarvis.app.ui.components.SvgGlyph
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The side margin every row in the drawer obeys. A constant rather than a literal at each call
 * site precisely because a margin typed three times becomes four different numbers.
 */
private val DRAWER_MARGIN = 8.dp

/**
 * The drawer's width is **its content's**, clamped.
 *
 * An app's name is the widest thing in it and the owner's agent chooses that name, so a fixed
 * width would either truncate a long one or leave a short list floating in an empty panel. The
 * floor keeps a one-word list from becoming a strip too narrow to read as a panel; the ceiling
 * stops a verbose name from covering the chat it is supposed to be sitting beside.
 */
private val DRAWER_MIN_WIDTH = 228.dp
private val DRAWER_MAX_WIDTH = 290.dp

private val HEADER_HEIGHT = 56.dp

private val SETTINGS_ROW_SHAPE = RoundedCornerShape(16.dp)

/**
 * Rounded on the trailing edge only. The other three sit against the screen's own edges, where a
 * radius would open a sliver of the chat behind them rather than reading as a corner.
 */
private val DRAWER_SHAPE = RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp)

/** Lifts the sheet off the chat it covers, so its edge reads without needing a border. */
private val DRAWER_ELEVATION = 16.dp

/**
 * The sign-out glyph. Larger than Material's 24dp default so it carries the same weight in its
 * row as an app's icon does in its own — the footer is one row of the same list, not a caption
 * under it.
 */
private val FOOTER_ICON = 28.dp

/** The close mark itself. The touch target around it is 48dp and invisible — see the header. */
private val CLOSE_GLYPH = 24.dp

/** How far the hidden-content fade reaches in from an edge. */
private val SCROLL_FADE = 28.dp

/**
 * Says an app is hidden past an edge, by fading the list into the page there.
 *
 * **A scrollbar was the alternative and is worse here.** The drawer is narrow, so a track would
 * either crowd the names or be too thin to read, and it answers "how far down am I" — a question
 * nobody asked. What is actually unclear on a panel whose content ends flush against a header and
 * a footer is simply *whether there is more*, which an edge either fades at or does not.
 *
 * Drawn as an overlay rather than laid out, so it costs no space and, having no pointer input of
 * its own, never eats a scroll that starts on top of it. Each edge appears only when the list can
 * actually travel that way, and animates so a list that is exactly long enough cannot flicker its
 * fade on and off as it settles.
 */
@Composable
private fun Modifier.scrollEdgeFades(scrollState: ScrollState, pageColor: Color): Modifier {
    val topAlpha by animateFloatAsState(
        targetValue = if (scrollState.value > 0) 1f else 0f,
        label = "topFade",
    )
    val bottomAlpha by animateFloatAsState(
        targetValue = if (scrollState.value < scrollState.maxValue) 1f else 0f,
        label = "bottomFade",
    )

    return drawWithContent {
        drawContent()
        val fade = SCROLL_FADE.toPx().coerceAtMost(size.height / 2f)
        if (topAlpha > 0f) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(pageColor, Color.Transparent),
                    startY = 0f,
                    endY = fade,
                ),
                size = Size(size.width, fade),
                alpha = topAlpha,
            )
        }
        if (bottomAlpha > 0f) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Transparent, pageColor),
                    startY = size.height - fade,
                    endY = size.height,
                ),
                topLeft = Offset(0f, size.height - fade),
                size = Size(size.width, fade),
                alpha = bottomAlpha,
            )
        }
    }
}

/**
 * The apps drawer: the app list, and sign-out on its floor.
 *
 * **Not a destination** — it is a `ModalNavigationDrawer`'s sheet, opened over the chat, and
 * `navigation.md` carries why that is the whole point of the layout rather than an implementation
 * detail. It replaced a full-screen menu panel that pushed chat one level further away from
 * everything it led to.
 *
 * The list scrolls and the footer does not: Settings and sign-out stay reachable at any list
 * length, which is the one thing a scrolling footer could not promise.
 */
@Composable
fun AppsDrawer(
    state: MenuUiState,
    onClose: () -> Unit,
    onSignOut: () -> Unit,
    onOpenApp: (String) -> Unit,
    onMoveApp: (Int, Int) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val scrollState = rememberScrollState()
    var confirming by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            // **This IS the sheet.** `ModalDrawerSheet` is deliberately not wrapped around it: that
            // component paints its own container colour and pins its own width, so it showed as a
            // slab of a different colour behind this content and took away the one thing the
            // drawer's width is supposed to be decided by — the app names.
            .fillMaxHeight()
            .width(IntrinsicSize.Max)
            .widthIn(min = DRAWER_MIN_WIDTH, max = DRAWER_MAX_WIDTH)
            .shadow(DRAWER_ELEVATION, DRAWER_SHAPE, clip = false)
            .clip(DRAWER_SHAPE)
            .background(MaterialTheme.colorScheme.background)
            // Top and horizontal only. The BOTTOM inset is left to the footer, which consumes it
            // itself — pad the whole column for it and the footer stops short of the gesture bar,
            // leaving a strip of page colour below a differently-coloured bar: a visible seam.
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(
                    WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                ),
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(HEADER_HEIGHT)
                .padding(start = DRAWER_MARGIN + 8.dp, end = DRAWER_MARGIN),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Apps",
                fontSize = 19.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
            )
            // **Target and feedback are two separate jobs here, and each is easy to get alone.**
            // The 48dp floor goes on an invisible box around the glyph — put it on the glyph and
            // the drawn mark inflates to 48dp at rest. That box then has `indication = null`, so
            // the press does not paint its whole rectangle; the ripple is handed back to the
            // glyph's own circle through the shared interaction source. Missing either half
            // looks fine in one state and wrong in the other.
            val closeInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clickable(
                        interactionSource = closeInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = onClose,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = "Close",
                    tint = colors.textSecondary,
                    modifier = Modifier
                        .size(CLOSE_GLYPH)
                        .clip(CircleShape)
                        // Bounded to a circle around the glyph rather than unbounded: this button
                        // sits in the drawer's rounded top corner, where an unbounded ripple is
                        // visibly sliced by the sheet's own clip.
                        .indication(closeInteraction, ripple(bounded = false, radius = 22.dp)),
                )
            }
        }

        // `weight` before `verticalScroll`: the list is given exactly the space the header and
        // footer leave and scrolls inside it, rather than growing past them and carrying sign-out
        // off the bottom of the screen. It claims that space even when short, which is what keeps
        // the footer on the floor instead of riding up under a three-app list.
        //
        // The scroll state is hoisted because two things need it: the list itself, to scroll under
        // a row dragged to an edge, and the fades below, to say an app is hidden that way.
        Box(
            modifier = Modifier
                .weight(1f)
                .scrollEdgeFades(scrollState, MaterialTheme.colorScheme.background),
        ) {
            Column(modifier = Modifier.verticalScroll(scrollState)) {
                if (state.apps.isNotEmpty()) {
                    AppsList(
                        rows = state.apps,
                        scrollState = scrollState,
                        onOpen = onOpenApp,
                        onMove = onMoveApp,
                    )
                } else {
                    AppsEmptyContent()
                }
            }
        }

        HorizontalDivider(color = colors.borderCard)

        // The footer's colour and bottom inset live on this column so Settings and sign-out share
        // one floor.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // Colour FIRST, inset SECOND. The background is painted across the full height
                // including the gesture-bar strip; only the contents are pushed clear of it.
                // Reverse the order and the strip goes back to page colour and the seam returns.
                .background(colors.menuFooter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = DRAWER_MARGIN, vertical = 4.dp)
                    .clip(SETTINGS_ROW_SHAPE)
                    .clickable(role = Role.Button, onClick = onOpenSettings)
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.chipBackground),
                    contentAlignment = Alignment.Center,
                ) {
                    SvgGlyph(pathData = GLYPH_GEAR, size = 20.dp, tint = colors.iconPrimary)
                }
                Text(
                    text = "Settings",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                SvgGlyph(
                    pathData = GLYPH_CHEVRON_RIGHT,
                    size = 19.dp,
                    tint = colors.textQuaternary,
                    strokeWidth = 2.2f,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !state.signingOut) { confirming = true }
                    // The 48dp floor sits OUTSIDE the padding, so it is the row's whole height that
                    // clears it rather than its text plus whatever the padding happens to add.
                    .heightIn(min = 48.dp)
                    .padding(horizontal = DRAWER_MARGIN + 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    // Turned to point away from the door rather than into it. The glyph ships
                    // pointing the way you would walk IN, which is the opposite of what this row does.
                    modifier = Modifier
                        .size(FOOTER_ICON)
                        .rotate(180f),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (state.signingOut) "Signing out…" else "Sign out",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                    )
                    // No initial-avatar: it is a placeholder for a picture that does not exist, on a
                    // device with exactly one account. The name is the whole identity here.
                    //
                    // Always drawn, even with nothing to say. It is filled in from the stored session
                    // rather than being known at composition, so a line that appeared only once its
                    // content arrived would grow the footer a frame after the drawer opened — the same
                    // reservation, for the same reason, as an app header's subtitle.
                    Text(
                        text = state.displayName,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = colors.textTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.heightIn(min = 16.dp),
                    )
                }
            }
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Sign out?") },
            text = {
                Text(
                    "This device will be signed out and revoked on the server. " +
                        "You'll need your password to sign back in.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onSignOut()
                    },
                ) {
                    Text("Sign out", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text("Cancel") }
            },
        )
    }
}
