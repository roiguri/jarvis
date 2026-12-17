package com.jarvis.app.ui.live

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.jarvis.app.data.actions.BlockActionCoordinator
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.live.LiveAudioRoute
import com.jarvis.app.data.live.LiveSessionController
import com.jarvis.app.data.live.LiveState
import com.jarvis.app.ui.chat.attachments.AttachSheet
import com.jarvis.app.ui.chat.attachments.attachmentFileProviderUri
import com.jarvis.app.ui.chat.attachments.newCameraCaptureFile
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * Full-screen Jarvis Live Mode surface featuring the native 60/120 Hz Compose [JarvisAvatar].
 *
 * Uses only theme tokens (`MaterialTheme.colorScheme` / `LocalJarvisColors`) so
 * `scripts/ci/check_android_theme.py` stays green across Light and Dark themes.
 */
@Composable
fun LiveScreen(
    controller: LiveSessionController,
    messageCache: MessageCache,
    actionCoordinator: BlockActionCoordinator,
    imageLoader: ImageLoader,
    attachmentBaseUrl: String?,
    onMinimize: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui by controller.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val colors = LocalJarvisColors.current

    var permissionDenied by remember { mutableStateOf(false) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var gestureSeq by remember { mutableIntStateOf(0) }
    var gestureTrigger by remember { mutableStateOf<Pair<Int, AvatarGesture>?>(null) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) controller.uploadAndSendPhoto(uri)
    }
    val filePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) controller.uploadAndSendPhoto(uri)
    }
    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { captured ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (captured && uri != null) controller.uploadAndSendPhoto(uri)
    }
    val launchCamera: () -> Unit = {
        val file = newCameraCaptureFile(context.cacheDir)
        val uri = attachmentFileProviderUri(context, file)
        pendingCameraUri = uri
        cameraLauncher.launch(uri)
    }
    val cameraPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) launchCamera()
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val hasMic = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            permissionDenied = false
            if (!controller.uiState.value.isActive) {
                controller.startSession()
            } else {
                controller.refreshAudioRoute()
            }
        } else {
            permissionDenied = true
        }
    }

    LaunchedEffect(Unit) {
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val hasBt = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT,
        ) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            controller.startSession()
            if (!hasBt) {
                micPermLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
            }
        } else {
            micPermLauncher.launch(
                arrayOf(
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.BLUETOOTH_CONNECT,
                ),
            )
        }
    }

    // Subtle haptic tick + greeting wave when Gemini 4 Live signals `ready` and the mic goes hot.
    LaunchedEffect(ui.readySeq) {
        if (ui.readySeq > 0) {
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            gestureSeq += 1
            gestureTrigger = gestureSeq to AvatarGesture.WAVE
        }
    }

    // Cancel any active avatar gesture immediately on user barge-in.
    LaunchedEffect(ui.interruptSeq) {
        if (ui.interruptSeq > 0) {
            gestureSeq += 1
            gestureTrigger = gestureSeq to AvatarGesture.NONE_CANCEL
        }
    }

    // Keep screen awake while Live is visible.
    DisposableEffect(view) {
        val window = (context as? android.app.Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    BackHandler {
        if (showAttachSheet) {
            showAttachSheet = false
        } else if (ui.isActive) {
            onMinimize()
        } else {
            controller.endSession()
            onClose()
        }
    }

    val stateDotColor = when {
        ui.muted || ui.ringMuted -> colors.warning
        ui.state == LiveState.SPEAKING -> colors.warning
        ui.state == LiveState.THINKING -> MaterialTheme.colorScheme.primary
        ui.state == LiveState.LISTENING -> colors.success
        ui.state == LiveState.ERROR -> MaterialTheme.colorScheme.error
        else -> colors.textTertiary
    }

    val userSpeaking = !ui.muted && !ui.ringMuted && ui.micLevel > 0.08f
    val stateLabel = when {
        permissionDenied -> "Microphone denied"
        ui.ringMuted -> "Paused for incoming call"
        ui.muted -> "Muted"
        ui.state == LiveState.CONNECTING -> "Connecting…"
        ui.state == LiveState.RECONNECTING -> "Reconnecting…"
        ui.state == LiveState.THINKING && userSpeaking -> "Working · Hearing you"
        ui.state == LiveState.THINKING -> "Thinking…"
        ui.state == LiveState.SPEAKING -> "Speaking"
        ui.state == LiveState.LISTENING && userSpeaking -> "Hearing you"
        ui.state == LiveState.LISTENING -> "Listening"
        ui.state == LiveState.ERROR -> ui.errorMessage ?: "Connection error"
        else -> "Live"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.statusBars),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Clean top bar: minimize chevron on the left + quiet centered state pill.
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, colors.borderCard, CircleShape)
                    .clickable {
                        if (ui.isActive) onMinimize() else {
                            controller.endSession()
                            onClose()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "‹",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(999.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, colors.borderCard, RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(stateDotColor),
                )
                Text(
                    text = ui.attachmentNotice ?: stateLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        val avatarMode = when (ui.state) {
            LiveState.SPEAKING -> AvatarMode.SPEAKING
            LiveState.THINKING -> AvatarMode.THINKING
            LiveState.LISTENING -> AvatarMode.LISTENING
            else -> AvatarMode.IDLE
        }

        // Fixed-position full-width center stage: waving/pointing hands never clip horizontally,
        // and Jarvis stays anchored regardless of subtitle height.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            JarvisAvatar(
                mode = avatarMode,
                prosodyAnalyzer = controller.prosodyAnalyzer,
                crop = AvatarCrop.BUST_CHAT,
                userMicLevel = if (ui.muted || ui.ringMuted) 0f else ui.micLevel,
                gestureTrigger = gestureTrigger,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp),
            )
        }

        // Fixed-height scrollable dual subtitle tray strictly below Jarvis (never shifts avatar).
        val subtitleScroll = rememberScrollState()
        LaunchedEffect(ui.userCaption, ui.assistantCaption) {
            subtitleScroll.animateScrollTo(subtitleScroll.maxValue)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(88.dp)
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (ui.state == LiveState.ERROR || permissionDenied) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                ) {
                    Text(
                        text = "Tap Retry below to reconnect.",
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .clickable {
                                if (permissionDenied) {
                                    micPermLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                                } else {
                                    controller.startSession()
                                }
                            }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = "Retry",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(subtitleScroll),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (ui.userCaption.isNotBlank()) {
                        Text(
                            text = ui.userCaption.trim(),
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = colors.textTertiary,
                            textAlign = TextAlign.Center,
                            style = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (ui.assistantCaption.isNotBlank()) {
                        Text(
                            text = ui.assistantCaption.trim(),
                            fontSize = 15.sp,
                            lineHeight = 21.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onBackground,
                            textAlign = TextAlign.Center,
                            style = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        // Fixed-height slot for the unified Live Element Dock + shared photo confirmation pill
        // so appearing/dismissing items never shift Jarvis's avatar position.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            if (ui.lastSharedPhotoUri != null) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (ui.uploadingAttachment) MaterialTheme.colorScheme.surface else colors.successSurface,
                        )
                        .border(
                            1.dp,
                            if (ui.uploadingAttachment) colors.borderCard else colors.successBorder,
                            RoundedCornerShape(999.dp),
                        )
                        .padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    AsyncImage(
                        model = ui.lastSharedPhotoUri,
                        contentDescription = "Shared photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape),
                    )
                    Text(
                        text = if (ui.uploadingAttachment) "Sharing…" else "✓ Photo sent",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (ui.uploadingAttachment) MaterialTheme.colorScheme.onSurface else colors.onSuccessSurface,
                    )
                    Text(
                        text = "×",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.textTertiary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { controller.dismissSharedPhoto() }
                            .padding(horizontal = 3.dp),
                    )
                }
            }
            LiveElementDock(
                messageCache = messageCache,
                actionCoordinator = actionCoordinator,
                imageLoader = imageLoader,
                attachmentBaseUrl = attachmentBaseUrl,
                onElementArrived = {
                    gestureSeq += 1
                    gestureTrigger = gestureSeq to AvatarGesture.POINT
                },
                onOpenInChat = onMinimize,
                modifier = Modifier.weight(1f, fill = false),
            )
        }

        // Cohesive bottom control panel (mirrors ChatScreen's composer + attachment tray and
        // extends seamlessly behind the navigation bar all the way to the physical bottom edge).
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(
                    width = 1.dp,
                    color = colors.borderHairline,
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                )
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(
                            if (showAttachSheet) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.background,
                        )
                        .border(
                            1.dp,
                            if (showAttachSheet) MaterialTheme.colorScheme.primary else colors.borderCard,
                            CircleShape,
                        )
                        .clickable { showAttachSheet = !showAttachSheet },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (showAttachSheet) "×" else "+",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (showAttachSheet) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    )
                }

                val routeLabel = when (ui.audioRoute) {
                    LiveAudioRoute.BLUETOOTH -> "Bluetooth"
                    LiveAudioRoute.SPEAKER -> "Speaker"
                    LiveAudioRoute.EARPIECE -> "Earpiece"
                }
                Box(
                    modifier = Modifier
                        .height(46.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.background)
                        .border(1.dp, colors.borderCard, RoundedCornerShape(999.dp))
                        .clickable { controller.cycleAudioRoute() }
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = routeLabel,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                Box(
                    modifier = Modifier
                        .height(46.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (ui.muted) colors.destructiveSurface else MaterialTheme.colorScheme.background,
                        )
                        .border(
                            1.dp,
                            if (ui.muted) MaterialTheme.colorScheme.error else colors.borderCard,
                            RoundedCornerShape(999.dp),
                        )
                        .clickable { controller.toggleMute() }
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (ui.muted) "Unmute" else "Mute",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (ui.muted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }

                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error)
                        .clickable {
                            controller.endSession()
                            onClose()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "✕",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onError,
                    )
                }
            }

            AnimatedVisibility(
                visible = showAttachSheet,
                enter = expandVertically(expandFrom = Alignment.Bottom),
                exit = shrinkVertically(shrinkTowards = Alignment.Bottom),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = colors.borderDivider, thickness = 1.dp)
                    AttachSheet(
                        onDismissRequest = { showAttachSheet = false },
                        onPickPhotos = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        onCapturePhoto = {
                            val hasCam = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.CAMERA,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasCam) {
                                launchCamera()
                            } else {
                                cameraPermLauncher.launch(Manifest.permission.CAMERA)
                            }
                        },
                        onPickFiles = {
                            filePickerLauncher.launch(arrayOf("image/*"))
                        },
                    )
                }
            }
        }
    }
}
