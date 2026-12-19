package com.jarvis.app.ui.settings

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.jarvis.app.data.live.LIVE_VOICE_OPTIONS
import com.jarvis.app.data.live.LiveVoiceOption
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * Lightweight bundled-asset voice preview player backed by Android [MediaPlayer].
 * Stops any prior clip before starting the next and releases cleanly on dispose.
 */
private class VoicePreviewPlayer(private val context: Context) {
    private var player: MediaPlayer? = null

    fun play(assetPath: String, onFinished: () -> Unit) {
        stop()
        val mp = MediaPlayer()
        val started = runCatching {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            context.assets.openFd(assetPath).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            mp.setOnCompletionListener { finishedMp ->
                stop(finishedMp)
                onFinished()
            }
            mp.setOnErrorListener { failedMp, _, _ ->
                stop(failedMp)
                onFinished()
                true
            }
            mp.prepare()
            mp.start()
            true
        }.getOrDefault(false)

        if (started) {
            player = mp
        } else {
            runCatching { mp.release() }
            onFinished()
        }
    }

    fun stop(target: MediaPlayer? = null) {
        val current = player ?: return
        if (target != null && current !== target) return
        player = null
        runCatching {
            if (current.isPlaying) current.stop()
        }
        runCatching { current.release() }
    }
}

/**
 * Bottom sheet for previewing and explicitly selecting Jarvis's Live voice.
 *
 * Tapping a voice row highlights it as the draft choice and immediately plays its bundled
 * ~2.5s Gemini 4 Live sample. The choice is only persisted when the user taps the explicit
 * **Select** button at the bottom; dismissing the sheet leaves the saved voice unchanged.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoicePickerSheet(
    currentVoice: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = LocalJarvisColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val previewPlayer = remember(context) { VoicePreviewPlayer(context.applicationContext) }

    var draftVoice by remember(currentVoice) { mutableStateOf(currentVoice) }
    var playingVoice by remember { mutableStateOf<String?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(previewPlayer, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                previewPlayer.stop()
                playingVoice = null
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            previewPlayer.stop()
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            previewPlayer.stop()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 18.dp)
                .padding(bottom = 16.dp),
        ) {
            Text(
                text = "Jarvis voice",
                fontSize = 19.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = "Tap a voice to hear a preview, then confirm below.",
                fontSize = 13.sp,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(14.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LIVE_VOICE_OPTIONS.forEach { option ->
                    VoiceOptionRow(
                        option = option,
                        isSelected = option.id == draftVoice,
                        isPlaying = option.id == playingVoice,
                        onClick = {
                            val wasPlayingThis = playingVoice == option.id
                            draftVoice = option.id
                            if (wasPlayingThis) {
                                previewPlayer.stop()
                                playingVoice = null
                            } else {
                                playingVoice = option.id
                                previewPlayer.play(option.assetPath) {
                                    if (playingVoice == option.id) {
                                        playingVoice = null
                                    }
                                }
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            Button(
                onClick = {
                    previewPlayer.stop()
                    playingVoice = null
                    onConfirm(draftVoice)
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                Text(
                    text = "Select $draftVoice",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun VoiceOptionRow(
    option: LiveVoiceOption,
    isSelected: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalJarvisColors.current
    val accent = MaterialTheme.colorScheme.primary
    val rowShape = RoundedCornerShape(14.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(
                if (isSelected) accent.copy(alpha = 0.09f) else MaterialTheme.colorScheme.surface,
            )
            .border(
                width = if (isSelected) 1.5.dp else 1.dp,
                color = if (isSelected) accent else colors.borderField,
                shape = rowShape,
            )
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(if (isPlaying) accent else colors.chipBackground),
            contentAlignment = Alignment.Center,
        ) {
            if (isPlaying) {
                Box(
                    modifier = Modifier
                        .size(11.dp)
                        .clip(RoundedCornerShape(2.5.dp))
                        .background(MaterialTheme.colorScheme.onPrimary),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Preview ${option.id}",
                    tint = colors.iconPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = option.id,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = if (isSelected) accent else MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = if (isPlaying) "Playing preview…" else option.tagline,
                fontSize = 12.5.sp,
                color = if (isPlaying) accent else colors.textSecondary,
            )
        }

        if (isSelected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = "Selected",
                tint = accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
