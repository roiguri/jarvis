package com.jarvis.app.ui.live

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import coil3.ImageLoader
import com.jarvis.app.data.live.LiveAudioRoute
import com.jarvis.app.ui.chat.ChatInputBar
import com.jarvis.app.ui.chat.ComposerPreview
import com.jarvis.app.ui.chat.SlashMenu
import com.jarvis.app.ui.chat.VoiceCaptureState
import com.jarvis.app.ui.theme.JarvisTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pixel-level alignment contract between [ChatInputBar] and [LiveActionBar]:
 * both bars must occupy the exact same screen coordinates so Chat ↔ Live transitions
 * morph seamlessly in place without jumping, and button state changes must never shift layout.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class LiveActionBarAlignmentTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun liveActionBarMatchesChatInputBarExactBounds() {
        var showLive by mutableStateOf(false)

        composeRule.setContent {
            val ctx = LocalContext.current
            JarvisTheme(darkTheme = false, dynamicColor = false) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (!showLive) {
                        ChatInputBar(
                            state = rememberTextFieldState(),
                            focusRequester = remember { FocusRequester() },
                            onSend = {},
                            slashMenu = SlashMenu(isOpen = false, matches = emptyList()),
                            commands = emptyList(),
                            onSlashCommandSelected = {},
                            onSlashMenuDismissed = {},
                            onAddAttachmentsClick = {},
                            attachSheetOpen = false,
                            documents = emptyList(),
                            onRemoveDocument = {},
                            captureState = VoiceCaptureState.Idle,
                            recordingElapsedMs = 0L,
                            onRecordPress = {},
                            onRecordRelease = {},
                            onRecordCancel = {},
                            onRecordLock = {},
                            voicePaused = false,
                            voiceCaptureLive = false,
                            voiceWaveformSamples = emptyList(),
                            onLockedDiscard = {},
                            onLockedPause = {},
                            onLockedResume = {},
                            onLockedSend = {},
                            linkPreview = ComposerPreview.Hidden,
                            linkPreviewImageLoader = ImageLoader(ctx),
                            onDismissLinkPreview = {},
                            reply = null,
                            replyBaseUrl = null,
                            replyImageLoader = ImageLoader(ctx),
                            onCancelReply = {},
                            onStartLive = {},
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .testTag("bottom_bar"),
                        )
                    } else {
                        LiveActionBar(
                            audioRoute = LiveAudioRoute.SPEAKER,
                            muted = false,
                            openTray = LiveTray.NONE,
                            onToggleAttach = {},
                            onToggleAudioRoute = {},
                            onToggleMute = {},
                            onEndCall = {},
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .testTag("bottom_bar"),
                        )
                    }
                }
            }
        }

        val chatBarBounds = composeRule.onNodeWithTag("bottom_bar").getUnclippedBoundsInRoot()

        showLive = true
        composeRule.waitForIdle()

        val liveBarBounds = composeRule.onNodeWithTag("bottom_bar").getUnclippedBoundsInRoot()

        assertEquals("Left edge must match", chatBarBounds.left.value, liveBarBounds.left.value, 0.5f)
        assertEquals("Right edge must match", chatBarBounds.right.value, liveBarBounds.right.value, 0.5f)
        assertEquals("Top edge must match", chatBarBounds.top.value, liveBarBounds.top.value, 0.5f)
        assertEquals("Bottom edge must match", chatBarBounds.bottom.value, liveBarBounds.bottom.value, 0.5f)
    }

    @Test
    fun liveActionBarButtonsDoNotShiftOnStateChange() {
        var muted by mutableStateOf(false)
        var route by mutableStateOf(LiveAudioRoute.SPEAKER)

        composeRule.setContent {
            JarvisTheme(darkTheme = false, dynamicColor = false) {
                Box(modifier = Modifier.fillMaxSize()) {
                    LiveActionBar(
                        audioRoute = route,
                        muted = muted,
                        openTray = LiveTray.NONE,
                        onToggleAttach = {},
                        onToggleAudioRoute = {},
                        onToggleMute = {},
                        onEndCall = {},
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }

        val attachBefore = composeRule.onNodeWithContentDescription("Attach").getUnclippedBoundsInRoot()
        val routeBefore = composeRule.onNodeWithContentDescription("Audio output").getUnclippedBoundsInRoot()
        val muteBefore = composeRule.onNodeWithContentDescription("Mute microphone").getUnclippedBoundsInRoot()
        val endBefore = composeRule.onNodeWithContentDescription("End Live session").getUnclippedBoundsInRoot()

        muted = true
        route = LiveAudioRoute.BLUETOOTH
        composeRule.waitForIdle()

        val attachAfter = composeRule.onNodeWithContentDescription("Attach").getUnclippedBoundsInRoot()
        val routeAfter = composeRule.onNodeWithContentDescription("Audio output").getUnclippedBoundsInRoot()
        val muteAfter = composeRule.onNodeWithContentDescription("Unmute microphone").getUnclippedBoundsInRoot()
        val endAfter = composeRule.onNodeWithContentDescription("End Live session").getUnclippedBoundsInRoot()

        assertEquals(attachBefore, attachAfter)
        assertEquals(routeBefore, routeAfter)
        assertEquals(muteBefore, muteAfter)
        assertEquals(endBefore, endAfter)
    }
}
