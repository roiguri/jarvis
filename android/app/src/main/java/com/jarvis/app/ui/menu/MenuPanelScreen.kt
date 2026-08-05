package com.jarvis.app.ui.menu

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import com.jarvis.app.ui.apps.AppsGrid
import com.jarvis.app.ui.components.MARK_CANVAS
import com.jarvis.app.ui.components.TOP_BAR_START_PADDING
import com.jarvis.app.ui.components.TOP_BAR_TITLE_SIZE
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * The side margin every row in the menu obeys — the Apps section today, and Settings
 * and a populated Apps list later. It exists as a constant rather than a literal at
 * each call site precisely because a margin typed three times becomes four different
 * numbers.
 */
internal val MENU_CONTENT_MARGIN = 16.dp

/**
 * The menu panel — a full-screen destination, not a sheet and not a drawer.
 *
 * A **bottom sheet** was rejected: the account footer's semantics invert when the
 * bottom of the screen is the thumb zone, and sign-out — the least-used, most
 * destructive action here — would become the easiest tap on the screen. A **drawer**
 * was rejected because Android's gesture navigation owns both screen edges, so it
 * could never actually be edge-swiped open.
 *
 * **Settings still does not render, and that is the point.** The design draws it, but
 * shipping it now would mean a row that does nothing — and a menu of dead rows teaches
 * the user not to open the menu. Apps has since earned its place in the body: it draws
 * only what the agent is actually offering, and its card falls back to an explanation
 * rather than to switched-off icons when there is nothing on offer.
 */
@Composable
fun MenuPanelScreen(
    state: MenuUiState,
    onBack: () -> Unit,
    onSignOut: () -> Unit,
    onOpenApp: (String) -> Unit,
    onEnterEditApps: () -> Unit,
    onExitEditApps: () -> Unit,
    onMoveApp: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    var confirming by rememberSaveable { mutableStateOf(false) }

    // Back leaves arranging before it leaves the panel — the same expectation any
    // transient mode sets, and it means the owner is never one press from the chat while
    // the icons are still wiggling.
    BackHandler(enabled = state.editingApps, onBack = onExitEditApps)

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        // Consumed below, once, as safeDrawing — the default (systemBars) plus a
        // second padding here would double-count the inset.
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
                // Top and horizontal only — the BOTTOM inset is deliberately left to the
                // account footer, which consumes it itself. Pad the whole column for it and
                // the footer stops short of the gesture bar, leaving a strip of page colour
                // below a differently-coloured bar: a visible seam. Letting the footer's
                // background run under the gesture bar and padding its CONTENTS instead
                // makes the two read as one surface.
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                    ),
                ),
        ) {
            // The header deliberately mirrors the chat's top bar, because it REPLACES it:
            // a leading slot exactly MARK_CANVAS wide, then the title at the same size.
            // Left to their own layouts the two titles land ~30dp apart and two points
            // apart in size, and the transition between the screens shows that as a lurch.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = TOP_BAR_START_PADDING,
                        end = 10.dp,
                        top = 6.dp,
                        bottom = 6.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.size(MARK_CANVAS),
                    contentAlignment = Alignment.Center,
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
                Text(
                    text = "Menu",
                    fontSize = TOP_BAR_TITLE_SIZE,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                )

                // Leaving arranging is a screen-level action, so it sits in the screen's
                // own bar rather than on the Apps heading — and quiet rather than accented,
                // because it ends a mode instead of confirming anything.
                if (state.editingApps) {
                    Text(
                        text = "Done",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = colors.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(colors.chipBackground)
                            .clickable(onClick = onExitEditApps)
                            // The pill stays small; the 48dp target is invisible padding
                            // around it rather than a bigger label.
                            .heightIn(min = 48.dp)
                            .wrapContentHeight(Alignment.CenterVertically)
                            .padding(horizontal = 16.dp),
                    )
                }
            }

            // The grid appears once the agent is actually offering something this build
            // can open; with nothing on offer the empty state explains itself instead.
            // Settings does NOT render: that one is still a real dead row.
            //
            // MENU_CONTENT_MARGIN, not a number typed here: everything that lands in this
            // body later has to line up with it, and a margin that is a literal at three
            // call sites is a margin that will be four different numbers later.
            AppsSection(
                modifier = Modifier
                    .padding(horizontal = MENU_CONTENT_MARGIN)
                    .padding(top = 8.dp),
                editing = state.editingApps,
            ) {
                if (state.apps.isNotEmpty()) {
                    AppsGrid(
                        tiles = state.apps,
                        editing = state.editingApps,
                        onOpen = onOpenApp,
                        onEnterEdit = onEnterEditApps,
                        onMove = onMoveApp,
                    )
                } else {
                    AppsEmptyContent()
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            HorizontalDivider(color = colors.borderCard)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    // Faded and unreachable while arranging. Sign-out is the most
                    // destructive thing on this screen and dragging happens with a finger
                    // travelling across it, so it is taken out of reach for the duration
                    // rather than left one stray release away.
                    .alpha(if (state.editingApps) 0.35f else 1f)
                    // Colour FIRST, inset SECOND. The background is painted across the full
                    // height including the gesture-bar strip; only the contents are pushed
                    // up clear of it. Reverse the order and the strip goes back to page
                    // colour and the seam returns.
                    .background(colors.menuFooter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                    .padding(horizontal = MENU_CONTENT_MARGIN, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                // No initial-avatar: it is a placeholder for a picture that does not
                // exist, on a screen with exactly one account. The name is the whole
                // identity here.
                Text(
                    text = state.displayName,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )

                // Quiet and de-emphasised, per the design: it is the least-used action
                // on the screen and the only destructive one. The text stays small; the
                // 48dp touch target is invisible padding around it, not a bigger label.
                Text(
                    text = if (state.signingOut) "Signing out…" else "Sign out",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textTertiary,
                    modifier = Modifier
                        .clickable(enabled = !state.signingOut && !state.editingApps) { confirming = true }
                        .heightIn(min = 48.dp)
                        .wrapContentHeight(Alignment.CenterVertically)
                        .padding(horizontal = 8.dp),
                )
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
