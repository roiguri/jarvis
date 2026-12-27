package com.jarvis.app.ui.live

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.WindowManager
import androidx.core.app.ActivityCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import com.jarvis.app.data.actions.BlockActionCoordinator
import com.jarvis.app.data.cache.MessageCache
import com.jarvis.app.data.live.LiveAvatarFraming
import com.jarvis.app.data.live.LivePreferences
import com.jarvis.app.data.live.LiveSessionController
import com.jarvis.app.data.live.LiveMood
import com.jarvis.app.data.live.LiveState
import com.jarvis.app.ui.chat.attachments.AttachSheet
import com.jarvis.app.ui.chat.attachments.attachmentFileProviderUri
import com.jarvis.app.ui.chat.attachments.newCameraCaptureFile
import com.jarvis.app.ui.components.TouchTargetBox
import com.jarvis.app.ui.components.rememberReducedMotion
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * Full-screen Jarvis Live Mode surface featuring the 3D Filament [JarvisAvatar3D].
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
    onOpenInChat: () -> Unit = onMinimize,
    livePrefs: LivePreferences = LivePreferences(),
) {
    val ui by controller.uiState.collectAsStateWithLifecycle()
    val cards by controller.cards.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val colors = LocalJarvisColors.current

    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    var micAskedOnce by rememberSaveable { mutableStateOf(false) }
    var cameraDeniedNotice by remember { mutableStateOf<String?>(null) }
    var openTray by remember { mutableStateOf(LiveTray.NONE) }
    var pendingCameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var gestureSeq by remember { mutableIntStateOf(0) }
    var gestureTrigger by remember { mutableStateOf<Pair<Int, AvatarGesture>?>(null) }

    val triggerEndCall: () -> Unit = {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        openTray = LiveTray.NONE
        controller.endSession()
        onClose()
    }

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
        if (granted) {
            cameraDeniedNotice = null
            launchCamera()
        } else {
            cameraDeniedNotice = "Camera permission needed to take photos"
        }
    }
    LaunchedEffect(cameraDeniedNotice) {
        if (cameraDeniedNotice != null) {
            kotlinx.coroutines.delay(2_600L)
            cameraDeniedNotice = null
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        micAskedOnce = true
        val hasMic = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
        if (hasMic) {
            permissionDenied = false
            if (!controller.uiState.value.isActive) {
                controller.startSession()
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
        if (hasMic) {
            if (controller.uiState.value.state == LiveState.IDLE) {
                controller.startSession()
            }
        } else if (!permissionDenied) {
            micPermLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
    }

    // A call can end without this screen's End button — the notification's Hang up, a headset,
    // the idle timeout, Telecom. Leave with it rather than strand the user on a dead call; an
    // ERROR stays, because this screen is where its message is shown.
    var sawActiveCall by remember { mutableStateOf(false) }
    LaunchedEffect(ui.state) {
        if (ui.isActive) {
            sawActiveCall = true
        } else if (sawActiveCall && ui.state == LiveState.IDLE) {
            sawActiveCall = false
            openTray = LiveTray.NONE
            onClose()
        }
    }

    // Subtle haptic tick + greeting wave when a new call connects and the mic goes hot.
    LaunchedEffect(ui.readySeq) {
        if (ui.readySeq > 0 && controller.takeGreeting()) {
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            gestureSeq += 1
            gestureTrigger = gestureSeq to AvatarGesture.WAVE
        }
    }

    DisposableEffect(controller) {
        onDispose { controller.takeGreeting() }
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
        if (openTray != LiveTray.NONE) {
            openTray = LiveTray.NONE
        } else if (ui.isActive) {
            onMinimize()
        } else {
            controller.endSession()
            onClose()
        }
    }

    val stateDotColor = when {
        ui.muted || ui.onHold -> colors.warning
        ui.state == LiveState.SPEAKING -> colors.warning
        ui.state == LiveState.THINKING -> MaterialTheme.colorScheme.primary
        ui.state == LiveState.LISTENING -> colors.success
        ui.state == LiveState.ERROR -> MaterialTheme.colorScheme.error
        else -> colors.textTertiary
    }

    val userSpeaking = !ui.muted && !ui.onHold && ui.micLevel > LiveSessionController.VOICE_LEVEL
    val stateLabel = when {
        permissionDenied -> "Microphone denied"
        ui.onHold -> "On hold · phone call"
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

    val density = LocalDensity.current
    val navBarHeightDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
    val trayOpen = openTray != LiveTray.NONE
    val subtitleAlpha by animateFloatAsState(
        targetValue = if (trayOpen) 0f else 1f,
        animationSpec = tween(durationMillis = 150),
        label = "liveSubtitleAlpha",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Static stage column: Jarvis (weight 1f), subtitles, dock, and fixed bottom spacer
        // matching the closed LiveActionBar (70dp) + navBarHeightDp. Because the rising action bar
        // and trays are overlaid below, opening a tray slides over the subtitle space and NEVER
        // shrinks or shifts Jarvis.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Ultra-clean top bar: ONLY the quiet centered state pill (system Back minimizes to Chat).
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier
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
                    text = ui.idleSecondsLeft?.let { "Silent for 5 min · ending in $it s" }
                        ?: cameraDeniedNotice
                        ?: ui.attachmentNotice
                        ?: stateLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (ui.idleSecondsLeft != null) {
                    TextButton(onClick = { controller.keepGoing() }) {
                        Text(text = "Keep going", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            val avatarMode = when (ui.state) {
                LiveState.SPEAKING -> AvatarMode.SPEAKING
                LiveState.THINKING -> AvatarMode.THINKING
                LiveState.LISTENING -> AvatarMode.LISTENING
                else -> AvatarMode.IDLE
            }

            val avatarExpression = when (ui.mood) {
                LiveMood.NEUTRAL -> AvatarExpression.NEUTRAL
                LiveMood.HAPPY -> AvatarExpression.HAPPY
                LiveMood.CONCERNED -> AvatarExpression.EMPATHETIC
                LiveMood.SURPRISED -> AvatarExpression.SURPRISED
                LiveMood.UNSURE -> AvatarExpression.UNSURE
            }

            // Fixed-position full-width center stage: waving/pointing hands never clip horizontally,
            // and Jarvis stays anchored regardless of subtitle height or open bottom trays.
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val avatarCrop = when (livePrefs.framing) {
                    LiveAvatarFraming.BUST -> AvatarCrop.BUST_CHAT
                    LiveAvatarFraming.FULL -> AvatarCrop.FULL_BODY
                }
                JarvisAvatar3D(
                    mode = avatarMode,
                    prosodyAnalyzer = controller.prosodyAnalyzer,
                    expression = avatarExpression,
                    crop = avatarCrop,
                    userMicLevel = if (ui.muted || ui.onHold) 0f else ui.micLevel,
                    gestureTrigger = gestureTrigger,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            // Fixed-height scrollable dual subtitle tray strictly below Jarvis (never shifts avatar).
            val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
            val subtitleScroll = rememberScrollState()
            LaunchedEffect(ui.userCaption, ui.assistantCaption) {
                subtitleScroll.animateScrollTo(subtitleScroll.maxValue)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isLandscape) 64.dp else 116.dp)
                    .padding(horizontal = 28.dp, vertical = 6.dp)
                    .graphicsLayer { alpha = subtitleAlpha },
                contentAlignment = Alignment.Center,
            ) {
                if (ui.state == LiveState.ERROR || permissionDenied) {
                    val activity = context as? Activity
                    val permanentlyDenied = permissionDenied && micAskedOnce &&
                        activity != null &&
                        !ActivityCompat.shouldShowRequestPermissionRationale(
                            activity,
                            Manifest.permission.RECORD_AUDIO,
                        )
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                    ) {
                        Text(
                            text = when {
                                permanentlyDenied -> "Microphone access is blocked in system settings."
                                permissionDenied -> "Microphone access is needed for Live voice."
                                else -> "Tap Retry below to reconnect."
                            },
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(MaterialTheme.colorScheme.primary)
                                .clickable {
                                    when {
                                        permanentlyDenied -> {
                                            val intent = Intent(
                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                Uri.fromParts("package", context.packageName, null),
                                            )
                                            runCatching { context.startActivity(intent) }
                                        }
                                        permissionDenied -> {
                                            micPermLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                                        }
                                        else -> controller.startSession()
                                    }
                                }
                                .padding(horizontal = 20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = when {
                                    permanentlyDenied -> "Open Settings"
                                    permissionDenied -> "Allow microphone"
                                    else -> "Retry"
                                },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                } else if (livePrefs.captionsEnabled) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(subtitleScroll),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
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
                                fontSize = 16.sp,
                                lineHeight = 22.sp,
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
                    .padding(horizontal = 16.dp)
                    .graphicsLayer { alpha = subtitleAlpha },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                if (ui.lastSharedPhotoUri != null) {
                    val photoBg = when {
                        ui.uploadingAttachment || ui.photoStaged -> MaterialTheme.colorScheme.surface
                        else -> colors.successSurface
                    }
                    val photoBorder = when {
                        ui.photoStaged -> MaterialTheme.colorScheme.primary
                        ui.uploadingAttachment -> colors.borderCard
                        else -> colors.successBorder
                    }
                    val photoTextColor = when {
                        ui.uploadingAttachment || ui.photoStaged -> MaterialTheme.colorScheme.onSurface
                        else -> colors.onSuccessSurface
                    }
                    val photoLabel = when {
                        ui.uploadingAttachment -> "Sharing…"
                        ui.photoStaged -> "Photo ready · Tap or ask"
                        else -> "✓ Photo sent"
                    }
                    val canSendPhoto = ui.photoStaged && !ui.uploadingAttachment
                    Row(
                        modifier = Modifier
                            .height(48.dp)
                            .drawBehind {
                                val pillH = LIVE_DOCK_PILL_HEIGHT.toPx()
                                val top = (size.height - pillH) / 2f
                                val strokeW = 1.dp.toPx()
                                val radius = CornerRadius(pillH / 2f, pillH / 2f)
                                drawRoundRect(
                                    color = photoBg,
                                    topLeft = Offset(0f, top),
                                    size = Size(size.width, pillH),
                                    cornerRadius = radius,
                                )
                                drawRoundRect(
                                    color = photoBorder,
                                    topLeft = Offset(strokeW / 2f, top + strokeW / 2f),
                                    size = Size(size.width - strokeW, pillH - strokeW),
                                    cornerRadius = radius,
                                    style = Stroke(width = strokeW),
                                )
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TouchTargetBox(
                            onClick = { controller.sendStagedPhotos() },
                            enabled = canSendPhoto,
                            minWidth = 48.dp,
                            minHeight = 48.dp,
                        ) { rippleModifier ->
                            Row(
                                modifier = Modifier
                                    .height(LIVE_DOCK_PILL_HEIGHT)
                                    .clip(RoundedCornerShape(topStart = 999.dp, bottomStart = 999.dp))
                                    .then(rippleModifier)
                                    .padding(start = 8.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                AsyncImage(
                                    model = ui.lastSharedPhotoUri,
                                    contentDescription = "Shared photo",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape),
                                )
                                Text(
                                    text = photoLabel,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = photoTextColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 180.dp),
                                )
                            }
                        }
                        TouchTargetBox(
                            onClick = { controller.dismissSharedPhoto() },
                            minWidth = 48.dp,
                            minHeight = 48.dp,
                            modifier = Modifier.semantics { contentDescription = "Dismiss shared photo" },
                        ) { rippleModifier ->
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .then(rippleModifier),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "×",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textTertiary,
                                )
                            }
                        }
                    }
                }
                LiveElementDock(
                    messageCache = messageCache,
                    cards = cards,
                    actionCoordinator = actionCoordinator,
                    imageLoader = imageLoader,
                    attachmentBaseUrl = attachmentBaseUrl,
                    jarvisSpeaking = ui.state == LiveState.SPEAKING,
                    onPointAtCard = {
                        gestureSeq += 1
                        gestureTrigger = gestureSeq to AvatarGesture.POINT
                    },
                    onCloseCard = controller::closeCard,
                    onCardsPointed = controller::markPointed,
                    onOpenInChat = onOpenInChat,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }

            // Quiet centered mic capture soundwave right above LiveActionBar (zero overlap with
            // subtitles or dock pills, and fixed height so Jarvis never shifts).
            LiveMicSoundwave(
                micLevel = if (ui.muted || ui.onHold || ui.state == LiveState.SPEAKING) 0f else ui.micLevel,
                active = ui.isActive && !ui.muted && !ui.onHold,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .graphicsLayer { alpha = subtitleAlpha },
            )

            // Reserves the exact closed LiveActionBar (70dp) + system nav bar footprint.
            Spacer(Modifier.height(70.dp + navBarHeightDp))
        }

        if (trayOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { openTray = LiveTray.NONE },
            )
        }

        // Overlaid bottom bar + mutually exclusive full-bleed trays (AttachSheet / AudioRouteSheet):
        // rises directly over the subtitle/dock space while keeping Jarvis's size 100% static.
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
        ) {
            LiveActionBar(
                audioRoute = ui.audioRoute,
                muted = ui.muted,
                openTray = openTray,
                onToggleAttach = {
                    openTray = if (openTray == LiveTray.ATTACH) LiveTray.NONE else LiveTray.ATTACH
                },
                onToggleAudioRoute = {
                    if (openTray == LiveTray.AUDIO_ROUTE) {
                        openTray = LiveTray.NONE
                    } else {
                        openTray = LiveTray.AUDIO_ROUTE
                    }
                },
                onToggleMute = { controller.toggleMute() },
                onEndCall = triggerEndCall,
            )

            val trayAnimMs = 200
            AnimatedVisibility(
                visible = openTray == LiveTray.ATTACH,
                enter = expandVertically(
                    animationSpec = tween(trayAnimMs, easing = LinearOutSlowInEasing),
                    expandFrom = Alignment.Top,
                ) + fadeIn(tween(trayAnimMs, easing = LinearOutSlowInEasing)),
                exit = shrinkVertically(
                    animationSpec = tween(trayAnimMs, easing = LinearOutSlowInEasing),
                    shrinkTowards = Alignment.Top,
                ) + fadeOut(tween(trayAnimMs, easing = LinearOutSlowInEasing)),
            ) {
                AttachSheet(
                    onDismissRequest = { openTray = LiveTray.NONE },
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

            AnimatedVisibility(
                visible = openTray == LiveTray.AUDIO_ROUTE,
                enter = expandVertically(
                    animationSpec = tween(trayAnimMs, easing = LinearOutSlowInEasing),
                    expandFrom = Alignment.Top,
                ) + fadeIn(tween(trayAnimMs, easing = LinearOutSlowInEasing)),
                exit = shrinkVertically(
                    animationSpec = tween(trayAnimMs, easing = LinearOutSlowInEasing),
                    shrinkTowards = Alignment.Top,
                ) + fadeOut(tween(trayAnimMs, easing = LinearOutSlowInEasing)),
            ) {
                AudioRouteSheet(
                    options = ui.audioOptions,
                    onSelect = { controller.selectAudioOption(it) },
                    onDismissRequest = { openTray = LiveTray.NONE },
                )
            }

            // Paint the navigation bar strip in `surface` when a tray is open (so the tray reaches
            // flush to the physical bottom edge) and `background` when closed — exact ChatScreen pattern.
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(navBarHeightDp)
                    .background(
                        if (trayOpen) MaterialTheme.colorScheme.surface
                        else MaterialTheme.colorScheme.background,
                    ),
            )
        }
    }
}

private val MIC_WAVE_WEIGHTS = floatArrayOf(0.36f, 0.54f, 0.76f, 0.94f, 1.0f, 0.94f, 0.76f, 0.54f, 0.36f)

/**
 * Quiet reactive mic-capture soundwave strip for Live Mode.
 *
 * Rests as subtle flat dots when quiet and smoothly ripples in height as soon as speech crosses
 * [LiveSessionController.VOICE_LEVEL]. Runs its frame clock only while actively hearing speech so
 * idle silence costs zero animation frames.
 */
@Composable
private fun LiveMicSoundwave(
    micLevel: Float,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    val reducedMotion = rememberReducedMotion()
    val hearing = active && micLevel > LiveSessionController.VOICE_LEVEL
    val boosted = if (hearing) {
        ((micLevel - LiveSessionController.VOICE_LEVEL) / 0.35f).coerceIn(0.18f, 1f)
    } else {
        0f
    }
    val smoothEnergyState = animateFloatAsState(
        targetValue = boosted,
        animationSpec = tween(durationMillis = if (hearing) 70 else 180),
        label = "liveMicWaveEnergy",
    )
    val phaseState = remember { mutableFloatStateOf(0f) }
    val twoPi = (2.0 * PI).toFloat()
    LaunchedEffect(hearing, reducedMotion) {
        if (!hearing || reducedMotion) return@LaunchedEffect
        var lastMs = withFrameMillis { it }
        while (true) {
            val nowMs = withFrameMillis { it }
            val dtSec = ((nowMs - lastMs).coerceIn(0L, 100L)) / 1000f
            lastMs = nowMs
            phaseState.floatValue = (phaseState.floatValue + dtSec * 9.5f) % twoPi
        }
    }

    val successColor = colors.success
    val idleColor = colors.textQuaternary

    // Draw inside Canvas so animated energy/phase reads happen only during draw (zero per-frame
    // recomposition/layout overhead alongside Filament JarvisAvatar3D).
    Canvas(modifier = modifier) {
        val energy = smoothEnergyState.value
        val phase = phaseState.floatValue
        val barColor = when {
            energy > 0.05f -> successColor.copy(alpha = (0.45f + 0.55f * energy).coerceIn(0f, 1f))
            active -> idleColor.copy(alpha = 0.45f)
            else -> idleColor.copy(alpha = 0.2f)
        }
        val barWidthPx = 2.5.dp.toPx()
        val gapPx = 4.dp.toPx()
        val totalW = MIC_WAVE_WEIGHTS.size * barWidthPx + (MIC_WAVE_WEIGHTS.size - 1) * gapPx
        val startX = (size.width - totalW) / 2f
        val corner = CornerRadius(barWidthPx / 2f, barWidthPx / 2f)

        MIC_WAVE_WEIGHTS.forEachIndexed { idx, weight ->
            val ripple = if (!reducedMotion && energy > 0.05f) {
                0.68f + 0.32f * sin(phase + idx * 0.85f)
            } else {
                1f
            }
            val barHeightPx = (3f + 15f * energy * weight * ripple).dp.toPx()
            val x = startX + idx * (barWidthPx + gapPx)
            val y = (size.height - barHeightPx) / 2f
            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, y),
                size = Size(barWidthPx, barHeightPx),
                cornerRadius = corner,
            )
        }
    }
}
