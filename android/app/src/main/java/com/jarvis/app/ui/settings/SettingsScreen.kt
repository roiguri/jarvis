package com.jarvis.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarvis.app.BuildConfig
import com.jarvis.app.data.live.LIVE_VOICE_OPTIONS
import com.jarvis.app.data.live.LiveAvatarFraming
import com.jarvis.app.data.live.LiveMode
import com.jarvis.app.data.live.LivePreferences
import com.jarvis.app.data.theme.ThemeChoice
import com.jarvis.app.ui.components.CONTENT_MAX_WIDTH
import com.jarvis.app.ui.components.ConfirmDialog
import com.jarvis.app.ui.components.GLYPH_AVATAR_FRAME
import com.jarvis.app.ui.components.GLYPH_BELL
import com.jarvis.app.ui.components.GLYPH_CAPTIONS
import com.jarvis.app.ui.components.GLYPH_CHEVRON_RIGHT
import com.jarvis.app.ui.components.GLYPH_MOON
import com.jarvis.app.ui.components.GLYPH_VOICE_WAVE
import com.jarvis.app.ui.components.SegmentedSwitch
import com.jarvis.app.ui.components.SvgGlyph
import com.jarvis.app.ui.components.TopBar
import com.jarvis.app.ui.components.UnreadBackButton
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
    unreadCount: Int = 0,
) {
    val theme by viewModel.theme.collectAsStateWithLifecycle()
    val account by viewModel.state.collectAsStateWithLifecycle()
    val nextAlarm by viewModel.nextAlarm.collectAsStateWithLifecycle()
    val livePrefs by viewModel.livePrefs.collectAsStateWithLifecycle()
    var showVoicePicker by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current

    LifecycleResumeEffect(Unit) {
        viewModel.refreshNextAlarm()
        onPauseOrDispose {}
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            // An overlay destination paints its own ground: the chat stays composed beneath it
            // while it arrives.
            .background(MaterialTheme.colorScheme.background),
    ) {
        TopBar {
            UnreadBackButton(onBack = onBack, unreadCount = unreadCount)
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
                // Horizontal only: the bar below consumes the bottom inset itself, and padding for it
                // here too would leave a strip of page colour above the bar's own.
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(modifier = Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxWidth()) {
                SectionLabel("APPEARANCE")
                ThemeCard(selected = theme, onSelect = viewModel::selectTheme)

                SectionLabel("LIVE")
                LiveSettingsCard(
                    prefs = livePrefs,
                    onOpenVoicePicker = { showVoicePicker = true },
                    onSelectFraming = viewModel::selectLiveFraming,
                    onToggleCaptions = viewModel::toggleLiveCaptions,
                    onSelectMode = viewModel::selectLiveMode,
                )

                SectionLabel("DEVICE")
                NotificationsCard(
                    onClick = {
                        context.startActivity(appNotificationSettingsIntent(context.packageName))
                    },
                )
                Spacer(modifier = Modifier.height(10.dp))
                WakeUpAlarmCard(
                    state = nextAlarm,
                    onToggle = viewModel::toggleNextAlarm,
                )

            }
        }

        SignOutBar(
            displayName = account.displayName,
            signingOut = account.signingOut,
            onConfirmed = viewModel::signOut,
        )
    }

    if (showVoicePicker) {
        VoicePickerSheet(
            currentVoice = livePrefs.voice,
            onConfirm = { voice ->
                viewModel.selectLiveVoice(voice)
                showVoicePicker = false
            },
            onDismiss = { showVoicePicker = false },
        )
    }
}

@Composable
private fun LiveSettingsCard(
    prefs: LivePreferences,
    onOpenVoicePicker: () -> Unit,
    onSelectFraming: (LiveAvatarFraming) -> Unit,
    onToggleCaptions: (Boolean) -> Unit,
    onSelectMode: (LiveMode) -> Unit,
) {
    val colors = LocalJarvisColors.current
    val voiceTagline = LIVE_VOICE_OPTIONS.firstOrNull { it.id == prefs.voice }?.tagline
    val voiceSubtitle = if (voiceTagline != null) "${prefs.voice} · $voiceTagline" else prefs.voice

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderField, CARD_SHAPE),
    ) {
        // 1. Voice picker row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onOpenVoicePicker)
                .padding(horizontal = 15.dp, vertical = 14.dp),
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
                SvgGlyph(pathData = GLYPH_VOICE_WAVE, size = 19.dp, tint = colors.iconPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Voice",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = voiceSubtitle,
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            SvgGlyph(
                pathData = GLYPH_CHEVRON_RIGHT,
                size = 19.dp,
                tint = colors.textQuaternary,
                strokeWidth = 2.2f,
            )
        }

        HorizontalDivider(
            color = colors.borderCard,
            modifier = Modifier.padding(start = TILE_INDENT, end = 15.dp),
        )

        // 2. Avatar framing row (Bust | Full)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 15.dp, vertical = 14.dp),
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
                SvgGlyph(pathData = GLYPH_AVATAR_FRAME, size = 19.dp, tint = colors.iconPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Avatar framing",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "Bust or full body",
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    color = colors.textSecondary,
                )
            }
            SegmentedSwitch(
                options = listOf(LiveAvatarFraming.BUST.label, LiveAvatarFraming.FULL.label),
                selectedIndex = if (prefs.framing == LiveAvatarFraming.FULL) 1 else 0,
                onSelect = { idx ->
                    onSelectFraming(if (idx == 1) LiveAvatarFraming.FULL else LiveAvatarFraming.BUST)
                },
            )
        }

        HorizontalDivider(
            color = colors.borderCard,
            modifier = Modifier.padding(start = TILE_INDENT, end = 15.dp),
        )

        // 3. Live captions toggle row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(
                    value = prefs.captionsEnabled,
                    role = Role.Switch,
                    onValueChange = onToggleCaptions,
                )
                .padding(horizontal = 15.dp, vertical = 14.dp),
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
                SvgGlyph(pathData = GLYPH_CAPTIONS, size = 19.dp, tint = colors.iconPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Live captions",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "Show live transcript below Jarvis",
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    color = colors.textSecondary,
                )
            }
            Switch(
                checked = prefs.captionsEnabled,
                onCheckedChange = null,
            )
        }

        HorizontalDivider(
            color = colors.borderCard,
            modifier = Modifier.padding(start = TILE_INDENT, end = 15.dp),
        )

        // 4. Live engine mode row (Live | Pipeline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 15.dp, vertical = 14.dp),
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
                SvgGlyph(pathData = GLYPH_VOICE_WAVE, size = 19.dp, tint = colors.iconPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Voice engine",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "Gemini Live or one-brain pipeline",
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    color = colors.textSecondary,
                )
            }
            SegmentedSwitch(
                options = listOf(LiveMode.GEMINI_LIVE.label, LiveMode.PIPELINE.label),
                selectedIndex = if (prefs.mode == LiveMode.PIPELINE) 1 else 0,
                onSelect = { idx ->
                    onSelectMode(if (idx == 1) LiveMode.PIPELINE else LiveMode.GEMINI_LIVE)
                },
            )
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.07.em,
        color = LocalJarvisColors.current.textTertiary,
        modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 9.dp),
    )
}

@Composable
private fun NotificationsCard(onClick: () -> Unit) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderField, CARD_SHAPE)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 14.dp),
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
            SvgGlyph(pathData = GLYPH_BELL, size = 19.dp, tint = colors.iconPrimary)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Notifications",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "Managed in Android settings",
                fontSize = 12.5.sp,
                lineHeight = 16.sp,
                color = colors.textSecondary,
            )
        }
        SvgGlyph(
            pathData = GLYPH_CHEVRON_RIGHT,
            size = 19.dp,
            tint = colors.textQuaternary,
            strokeWidth = 2.2f,
        )
    }
}

@Composable
private fun WakeUpAlarmCard(
    state: NextAlarmUiState,
    onToggle: (Boolean) -> Unit,
) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderField, CARD_SHAPE)
            .toggleable(
                value = state.enabled,
                enabled = !state.syncing,
                role = Role.Switch,
                onValueChange = onToggle,
            )
            .padding(horizontal = 15.dp, vertical = 14.dp),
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
                text = "Wake-up alarm",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = state.statusLine,
                fontSize = 12.5.sp,
                lineHeight = 16.sp,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(
            checked = state.enabled,
            onCheckedChange = null,
            enabled = !state.syncing,
        )
    }
}

/**
 * The screen's floor: pinned below the scrolling content, so sign-out and the version line stay
 * put whatever the content's height.
 *
 * The colour is painted across the full height including the gesture-bar strip and the inset is
 * applied after it, so only the contents are pushed clear of the bar. Reverse the order and the
 * strip goes back to page colour, leaving a seam. The horizontal insets and the width ceiling go
 * on the contents for the same reason, so the colour still reaches the screen's edges.
 */
@Composable
private fun SignOutBar(displayName: String, signingOut: Boolean, onConfirmed: () -> Unit) {
    val colors = LocalJarvisColors.current
    var confirming by rememberSaveable { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(color = colors.borderCard)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.menuFooter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .widthIn(max = CONTENT_MAX_WIDTH)
                    .fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !signingOut, role = Role.Button) { confirming = true }
                        // The 48dp floor sits OUTSIDE the padding, so it is the row's whole height
                        // that clears it rather than its text plus whatever the padding adds.
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 22.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        // Turned to point away from the door rather than into it. The glyph ships
                        // pointing the way you would walk IN, which is the opposite of what this
                        // row does.
                        modifier = Modifier.size(28.dp).rotate(180f),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (signingOut) "Signing out…" else "Sign out",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                        )
                        // No initial-avatar: it is a placeholder for a picture that does not
                        // exist, on a device with exactly one account.
                        //
                        // Always drawn, even with nothing to say. It is filled in from the stored
                        // session rather than being known at composition, so a line that appeared
                        // only once its content arrived would grow the bar a frame after the
                        // screen opened.
                        Text(
                            text = displayName,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = colors.textTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.heightIn(min = 16.dp),
                        )
                    }
                }
                // Version only, and "your hub" rather than its address: what this page states
                // about the connection is never an identifier. "Paired", not "connected": the
                // line is static, so it may only claim what stays true while offline.
                Text(
                    text = "Jarvis ${BuildConfig.VERSION_NAME} · paired with your hub",
                    fontSize = 12.sp,
                    color = colors.textTertiary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                )
            }
        }
    }

    if (confirming) {
        ConfirmDialog(
            title = "Sign out?",
            body = "This device will be signed out and revoked on the server. " +
                "You'll need your password to sign back in.",
            confirmLabel = "Sign out",
            dismissLabel = "Cancel",
            onConfirm = {
                confirming = false
                onConfirmed()
            },
            onDismiss = { confirming = false },
        )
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
