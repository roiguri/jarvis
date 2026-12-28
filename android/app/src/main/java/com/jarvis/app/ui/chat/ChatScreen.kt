package com.jarvis.app.ui.chat

import androidx.compose.runtime.CompositionLocalProvider
import com.jarvis.app.ui.chat.attachments.ImageEditorScreen
import com.jarvis.app.ui.chat.attachments.originalPick
import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import coil3.ImageLoader
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import com.jarvis.app.data.attachments.AttachmentSaveOutcome
import com.jarvis.app.data.attachments.AttachmentSaver
import com.jarvis.app.data.audio.AudioPlaybackController
import com.jarvis.app.data.cache.CachedMessage
import com.jarvis.app.data.cache.SendState
import com.jarvis.app.data.composer.ComposerLanding
import com.jarvis.app.data.composer.ComposerRequest
import com.jarvis.app.data.composer.ComposerRequests
import com.jarvis.app.data.model.ATTACHMENT_MAX_BYTES
import com.jarvis.app.data.model.MAX_ATTACHMENTS_PER_MESSAGE
import com.jarvis.app.data.model.ReplyQuote
import com.jarvis.app.data.model.capPicks
import com.jarvis.app.data.model.isVideoMime
import com.jarvis.app.data.navigation.NavigationIntent
import com.jarvis.app.data.navigation.NavigationIntents
import com.jarvis.app.data.network.AttachmentFileDownloader
import com.jarvis.app.ui.chat.attachments.AttachSheet
import com.jarvis.app.ui.chat.attachments.AttachSheetState
import com.jarvis.app.ui.chat.attachments.FullscreenMediaViewer
import com.jarvis.app.ui.chat.attachments.GalleryTarget
import com.jarvis.app.ui.chat.attachments.GalleryItem
import com.jarvis.app.ui.chat.attachments.GalleryTargetSaver
import com.jarvis.app.ui.chat.attachments.LocalVideoMedia
import com.jarvis.app.ui.chat.attachments.MediaPreviewScreen
import com.jarvis.app.ui.chat.attachments.PendingAttachmentFactory
import com.jarvis.app.ui.chat.attachments.StagingOutcome
import com.jarvis.app.ui.chat.attachments.VideoTrimScreen
import com.jarvis.app.ui.chat.attachments.refusalMessages
import com.jarvis.app.ui.chat.attachments.attachmentFileProviderUri
import com.jarvis.app.ui.chat.attachments.coilCacheReader
import com.jarvis.app.ui.chat.attachments.formatAttachmentSize
import com.jarvis.app.ui.chat.attachments.newCameraCaptureFile
import com.jarvis.app.ui.chat.attachments.onCameraPermissionResult
import com.jarvis.app.ui.chat.attachments.oversizedPick
import com.jarvis.app.ui.components.ActionToastHost
import com.jarvis.app.ui.components.BannerTone
import com.jarvis.app.ui.components.ConfirmDialog
import com.jarvis.app.ui.components.TrashGlyph
import com.jarvis.app.ui.components.InlineBanner
import com.jarvis.app.ui.components.RetryGlyph
import com.jarvis.app.ui.components.ToastAction
import com.jarvis.app.ui.components.rememberActionToastState
import com.jarvis.app.ui.components.rememberReducedMotion
import com.jarvis.app.ui.theme.LocalJarvisColors
import com.jarvis.app.data.voice.onRecordAudioPermissionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * How long a message takes to fade in, and to dissolve away. Symmetric on purpose: arriving
 * and leaving are the same event seen from opposite ends, and they should feel like it.
 *
 * **A fade-in is only safe because a page lands in ONE database transaction.** Written
 * row-by-row, Room's invalidation tracker would fire once per row, the list would re-emit
 * once per row, and the messages would arrive one at a time — each shoving the one above it
 * upward. No animation spec fixes that; a fade-in would only make many separate fades of
 * it. See `MessageCache.merge`. The animation is honest only because the data is.
 */
private const val MESSAGE_FADE_MILLIS = 260

/** How long the attach tray takes to grow into view from the bottom, and shrink back on dismiss. */
private const val ATTACH_TRAY_ANIMATION_MILLIS = 240

/** How long the hub-reachability banner takes to fade and expand in under the top bar, and back out. */
private const val BANNER_ANIMATION_MILLIS = 200

/**
 * Both ends of the visible message range, from ONE scan of `visibleItemsInfo` — the shared basis
 * for every scroll-derived feature in [ChatScreen], so none re-walks the layout for itself.
 *
 * [topmostEpochDay] is the day of the message in the topmost visible slot (reverse layout:
 * highest on screen), read by the sticky pill; null when that slot is not a loaded message, because
 * no date is known for it. [newestVisibleServerId] is the newest message on screen the hub has
 * seen (lowest on screen), read by advance-on-read — how far the read cursor may follow the reader
 * down. Unsent rows carry no serverId and are skipped: they are never unread.
 */
internal data class VisibleMessages(
    val topmostEpochDay: Long?,
    val newestVisibleServerId: Int?,
)

/**
 * The pure core of [ChatScreen]'s shared visibility scan: which messages a FROZEN set of visible
 * layout keys actually names, resolved against the CURRENT loaded messages by KEY, never by
 * position. The list's keys are a message's `localId` and, for an unloaded slot, a placeholder
 * key that [messageByKey] does not know — so a placeholder resolves to nothing and is never
 * seen, never advanced over as read.
 *
 * A stopped activity (backgrounded, not killed) freezes recomposition and layout — the positions
 * [visibleKeys] was captured from stop moving — but not composition's own coroutines, and Paging's
 * collector lives in composition: a merge landing while stopped still delivers a new generation of
 * messages underneath a layout that is no longer updating. Indexing into that frozen layout answers
 * "what is at this POSITION now", which silently drifts to name whichever message a live merge has
 * since put there — including one that had not even arrived when the layout froze. A key can't
 * drift that way: once resolved it either still names the message it named when the layout froze
 * or it names nothing at all (evicted from memory) — never a different, newer occupant of the
 * same slot.
 *
 * [visibleKeys] must carry the ORDER `visibleItemsInfo` itself reports (bottom-to-top in this
 * reverse-layout list) — that ordering is a property of what was ON SCREEN, not of what the keys
 * currently resolve to, so it is exactly as valid after a content swap underneath as before it.
 * [epochDayOf] answers the topmost message's day — one timestamp parsed per evaluation, for
 * that message alone.
 */
internal fun resolveVisibleMessages(
    visibleKeys: List<Any>,
    messageByKey: (Any) -> CachedMessage?,
    epochDayOf: (CachedMessage) -> Long?,
): VisibleMessages {
    // Only the topmost SLOT counts: if that is empty or evicted the pill has no date to show, and
    // reaching past it for a lower message would name a day the reader is not looking at.
    val topmostEpochDay = visibleKeys.lastOrNull()?.let(messageByKey)?.let(epochDayOf)

    // From the BOTTOM (first in the frozen order) up, the newest message the hub has seen.
    // Unsent rows (no serverId) are skipped: they are never unread and can never be a read-cursor
    // value.
    var newestVisibleServerId: Int? = null
    for (key in visibleKeys) {
        val serverId = messageByKey(key)?.serverId
        if (serverId != null) {
            newestVisibleServerId = serverId
            break
        }
    }

    return VisibleMessages(topmostEpochDay, newestVisibleServerId)
}

/**
 * The chat thread — the app's home. History only: paged from the hub, rendered oldest to
 * newest. Nothing here composes a message; that arrives with the outbox.
 *
 * [imageLoader] is Coil's, wired once in `AppContainer` with the attachment auth interceptor
 * and disk cache — every image cell in the thread shares it rather than each building its own.
 * [fileDownloader] is the file chip's download-to-cache counterpart, sharing the same authed
 * client `AppContainer` builds [imageLoader] from. [audioPlayback] is the voice-note player's
 * own single-instance state, also `AppContainer`-owned — see [AudioPlaybackController]'s own
 * doc for why it lives outside this screen rather than as one of its `remember`ed values.
 * [attachmentSaver] is the save-to-device machinery both the fullscreen viewer's own Save button
 * and the selection bar's bulk Save share, `AppContainer`-owned for the same reason as the other
 * two.
 *
 * The fullscreen gallery's open/closed state lives here, not in any one row: every row's tap
 * writes to the same `galleryTarget`, so [FullscreenMediaViewer] renders once, as a sibling of
 * the `Scaffold` below, over the whole screen rather than only its content area.
 *
 * [navigationIntents] is read for exactly one thing: whether the return that is about to happen
 * (or has just happened) is a notification tap, claimed synchronously inside the same effect that
 * calls [ChatViewModel.onChatForegroundReturn] — see that call's own note on why the claim lives
 * there rather than in a separate collector.
 */
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onOpenDrawer: () -> Unit,
    onOpenSearch: () -> Unit,
    imageLoader: ImageLoader,
    linkPreviewImageLoader: ImageLoader,
    fileDownloader: AttachmentFileDownloader,
    audioPlayback: AudioPlaybackController,
    attachmentSaver: AttachmentSaver,
    composerRequests: ComposerRequests,
    navigationIntents: NavigationIntents,
    onContentReady: () -> Unit = {},
    onChatForegrounded: () -> Unit = {},
    /**
     * A share has just landed in the composer. For whatever is covering this screen and has to get
     * out of the way — the apps drawer, today. Fired from the collector that claims the request,
     * because by then it is already gone from [composerRequests] and cannot be observed there.
     */
    onComposerRequestApplied: () -> Unit = {},
    onOpenLive: (() -> Unit)? = null,
    liveActive: Boolean = false,
) {
    val lazyPagingItems = viewModel.messages.collectAsLazyPagingItems()
    val listState = rememberLazyListState()
    val colors = LocalJarvisColors.current
    val context = LocalContext.current
    // What the RESUMED-scoped visibility collectors further down key their `repeatOnLifecycle`
    // on — see the follow-scroll and advance-on-read effects' own notes on why they exist only
    // in that window.
    val lifecycleOwner = LocalLifecycleOwner.current

    // Hoisted above the effects below, rather than staying beside the rest of the mic's own state
    // further down — a locked take still capturing when the chat leaves the foreground has to be
    // stopped from inside the `ON_PAUSE` effect below, which runs before `context` would
    // otherwise be read.
    val voiceCacheDir: () -> File = { context.cacheDir }

    // Both effects below fire on a rotation too — `MainActivity` declares no
    // `android:configChanges`, so a rotation destroys and recreates the Activity and runs every
    // lifecycle callback the recreate passes through. `isChangingConfigurations` is what tells
    // that apart from the user actually leaving. The recorder lives on `ChatViewModel`, so it
    // survives a configuration change on its own — stopping capture on every `ON_PAUSE` regardless
    // of cause would take that away by a different path than losing the recorder itself would.
    val activity = LocalActivity.current

    // The live SSE connection and a playing voice note are both foreground-only, dropped the
    // moment the chat stops or leaves composition — neither has anywhere else the user could
    // reach it from. The refresh() is §6b ("the sync runs on every foreground"): it catches
    // history up AND clears a stale "couldn't reach the hub" error, which a failed RemoteMediator
    // refresh does not re-run on its own. onChatForegrounded fires after connect() rather than
    // before — connect() only launches the SSE coroutine, it does not wait for the stream to
    // establish, but ordering it first means the shade is cleared no earlier than the connection
    // being kicked off, never before anything has started catching the chat back up.
    LifecycleStartEffect(Unit) {
        // Must run before connect(): a genuine return resets the divider snapshot, the landing
        // and EventStream's own catch-up flag (§6c) — connect()'s stream would otherwise race
        // past that reset and leave the catch-up flag permanently stuck (ChatViewModel's own doc
        // on `onChatForegroundReturn` has the full reasoning). A no-op on a rotation, the only
        // case ReadSession does not count as a departure — this shares the edge deliberately, not
        // by default. Notification taps are claimed reactively below rather than here because
        // Android delivers `onNewIntent` after `onStart` (between `onStart` and `onResume`), or
        // without `onStart` at all when tapped from the shade while Chat is already visible.
        viewModel.onChatForegroundReturn()
        // Also on a rotation, which the call above ignores: cheap, and the one edge that always
        // follows a deep sleep or a clock change.
        viewModel.rejudgePins()
        viewModel.connect()
        lazyPagingItems.refresh()
        onChatForegrounded()
        onStopOrDispose {
            viewModel.disconnect()
            audioPlayback.pauseForBackground()
        }
    }

    // Single consumer for notification taps across every delivery path: cold start, background
    // resume (`onStart` -> `onNewIntent` -> `onResume`), shade tap while already on Chat
    // (`onPause` -> `onNewIntent` -> `onResume`), and pop-back from a mini-app/Search/Settings.
    // `consumeNotificationTap` claims only a tap (leaving any pairing link untouched) and clears
    // the slot once so a rotation or later return never replays the forced landing.
    LaunchedEffect(navigationIntents) {
        navigationIntents.pending.collect { intent ->
            if (intent is NavigationIntent.NotificationTap && navigationIntents.consumeNotificationTap()) {
                viewModel.onNotificationTap()
                onChatForegrounded()
            }
        }
    }

    // The effect above only clears a stale hub-error on RE-entering the foreground; a stream
    // that drops and reattaches WHILE already foregrounded (a flaky connection, not a
    // backgrounded app) needs its own trigger, since a failed RemoteMediator refresh never
    // re-runs on its own. `retry()` is a no-op off this signal whenever the mediator isn't
    // actually in error, so it cannot double-fire against the refresh above or a send's own
    // retry (see onSend below).
    LaunchedEffect(Unit) {
        viewModel.reconnected.collect { lazyPagingItems.retry() }
    }

    // A still-capturing LOCKED take is foreground-only too, but stopped from `ON_PAUSE` rather
    // than from `onStopOrDispose`'s own `ON_STOP` above — `ON_STOP` looked right and was wrong on
    // hardware: switching to another real app can leave it firing over a second behind `ON_PAUSE`
    // (measured on device), and `ChatViewModel.stopVoiceTakeOnBackground`'s own doc has the rest
    // of why that gap matters. Stopping here is best-effort and never a send: leaving the app is
    // not a send gesture, so this only ever stops capture, leaving the locked bar up over
    // whatever was recorded for its own discard or send to resolve later.
    // `stopVoiceTakeOnBackground` acts only on a LOCKED take — a still-held, unlocked mic is
    // untouched by this effect.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        val isConfigChange = activity?.isChangingConfigurations == true
        // Books the pause — and where the reader was standing when it started (§6c) — that the
        // next foreground return keys its landing on; see ChatViewModel.onChatBackgrounded's own
        // doc. Unconditional: ReadSession is what tells a rotation apart from a real pause, not
        // this call site, so it always has to hear about it.
        viewModel.onChatBackgrounded(isConfigChange)
        if (!isConfigChange) {
            viewModel.stopVoiceTakeOnBackground(voiceCacheDir)
        }
    }

    // Report to the splash (MainActivity) when the thread's first page is ready, so the splash
    // is held over the load and fades out onto a populated chat rather than a blank one. Fires
    // on first content OR a settled-empty refresh; both are data-driven, so this resolves whether
    // or not the frame has been allowed to draw (the held splash blocks the draw). Fires once —
    // a no-op callback on every entry that isn't the cold start into Chat waiting on it.
    LaunchedEffect(Unit) {
        snapshotFlow {
            lazyPagingItems.itemCount > 0 ||
                lazyPagingItems.loadState.refresh is LoadState.NotLoading
        }.first { it }
        onContentReady()
    }

    // The composer draft belongs to the ViewModel, which restores it from disk before anything
    // reads it and keeps it saved; this screen only renders it. The state also carries the field's
    // scroll position, which the composer uses to signal hidden text in a tall draft.
    val draftState = viewModel.draft
    val linkPreview by viewModel.linkPreview.collectAsState()
    val reply by viewModel.reply.collectAsState()

    // The slash menu's command list, and the pure state machine that filters it against the
    // live draft. `SlashMenuState` holds no Compose state of its own (by design — it is a plain
    // class the JVM tests exercise directly), so its `current` snapshot is copied into
    // `slashMenu` by hand on every edit, which is what makes recomposition see it change.
    val commands by viewModel.commands.collectAsState()
    // Loaded with the chat rather than on the first `/`: a sent message opening with a command
    // draws it as one, and that needs the list before anything is typed.
    LaunchedEffect(Unit) { viewModel.loadCommandsIfNeeded() }
    val slashMenuState = remember(commands) { SlashMenuState(commands) }
    var slashMenu by remember(slashMenuState) { mutableStateOf(slashMenuState.current) }

    // The one dismiss path shared by every trigger — back, and a tap over the chat/message area
    // below — so neither has to know how to update `slashMenuState` and its mirrored `slashMenu`
    // snapshot on its own.
    val dismissSlashMenu: () -> Unit = {
        slashMenuState.onDismissed()
        slashMenu = slashMenuState.current
    }

    // The `+` sheet's own open/closed state — same plain-holder-plus-mirror split as
    // `slashMenuState` above. Non-modal (see `AttachSheetState`'s own KDoc): the tray coexists
    // with typing and with the slash menu, so opening or closing it has nothing else to
    // coordinate with — `onAddAttachmentsClick` (the `+`/`×` button's own tap) is a plain toggle.
    val attachSheetState = remember { AttachSheetState() }
    var attachSheetOpen by remember { mutableStateOf(attachSheetState.isOpen) }
    val onAddAttachmentsClick: () -> Unit = {
        attachSheetState.toggle()
        attachSheetOpen = attachSheetState.isOpen
    }
    val onDismissAttachSheet: () -> Unit = {
        attachSheetState.dismiss()
        attachSheetOpen = attachSheetState.isOpen
    }

    // The Photo Picker's own multi-select, capped at the per-message limit before any per-pick
    // work runs (bounds decode, permission persist — `PendingAttachmentFactory`). `maxItems` also
    // caps the SYSTEM picker's own UI where the device honours it, but a device that falls back to
    // the legacy multi-select picker does not enforce it there — so `capPicks` stays the one place
    // a bundle can never exceed the cap regardless of which picker path the device took.
    val videoMedia = LocalVideoMedia.current
    val pendingAttachmentFactory = remember(context, videoMedia) {
        PendingAttachmentFactory(context.contentResolver, probeVideo = videoMedia::probe)
    }

    // Everything a staging attempt turned away, said out loud (§7b). The wording lives in
    // `refusalMessages` rather than here, so a pick and a share refuse in the same words.
    val sayStagingRefusals: (StagingOutcome) -> Unit = { outcome ->
        refusalMessages(outcome, ATTACHMENT_MAX_BYTES).forEach { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(MAX_ATTACHMENTS_PER_MESSAGE),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val capped = capPicks(uris)
        if (capped.size < uris.size) {
            // §7b: a dropped pick is said out loud, never silently discarded.
            Toast.makeText(
                context,
                "Only the first $MAX_ATTACHMENTS_PER_MESSAGE were added",
                Toast.LENGTH_SHORT,
            ).show()
        }
        // `viewModel.viewModelScope`, not a composition-scoped `rememberCoroutineScope()`: the
        // picker can return moments before a rotation tears this composable down, and a
        // composition-scoped launch would be cancelled mid-decode — the picks would vanish with
        // no preview and no signal, exactly the silent loss §7b forbids. The ViewModel outlives
        // that teardown, so the preview still opens once processing finishes.
        viewModel.viewModelScope.launch {
            val picks = capped.map { uri -> pendingAttachmentFactory.create(uri) }
            sayStagingRefusals(
                viewModel.stage(ComposerRequest(attachments = picks, landing = ComposerLanding.Preview)),
            )
        }
    }
    val onPickPhotos: () -> Unit = {
        photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
    }

    // The Camera tile: a capture is a pick like any other once it lands here — it rides the
    // same `pendingAttachmentFactory` and the same preview `onPickPhotos` opens, just built from
    // the tile's own permission + intent instead of a picker result.
    //
    // `TakePicture` writes the photo straight into the URI it is launched with, so there is no
    // separate "read the result back" step the way a picker's return value needs — only whether
    // the capture happened at all. The URI itself has to survive past the launch, since the
    // camera app owns the screen (and may own the process) until this callback fires; saved
    // rather than merely remembered for the same reason `galleryTarget` above is.
    var pendingCameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val cameraCaptureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { captured ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (captured && uri != null) {
            viewModel.viewModelScope.launch {
                val pick = pendingAttachmentFactory.createFromCapture(uri)
                sayStagingRefusals(
                    viewModel.stage(ComposerRequest(attachments = listOf(pick), landing = ComposerLanding.Preview)),
                )
            }
        }
        // `captured == false` is backing out of the camera app — a deliberate cancel, the same
        // as the Photo Picker returning no picks, not a failure to signal.
    }

    // A fresh cache file + its `FileProvider` URI, per shot. Both `newCameraCaptureFile` (creates
    // the cache subdirectory on first touch) and `attachmentFileProviderUri` (a `getCanonicalPath()`
    // disk read inside `FileProvider.getUriForFile`) touch disk, so this resolves off Main; only
    // `launch`, which starts the camera activity, runs back on it.
    val launchCameraCapture: () -> Unit = {
        viewModel.viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) {
                attachmentFileProviderUri(context, newCameraCaptureFile(context.cacheDir))
            }
            pendingCameraUri = uri
            cameraCaptureLauncher.launch(uri)
        }
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        onCameraPermissionResult(
            granted = granted,
            onGranted = launchCameraCapture,
            onDenied = {
                // A denial is a real dead end, not a deferred one — there is no retry affordance
                // left on screen once the system dialog closes, so silence here would be exactly
                // the "tap that appears to do nothing" §7b forbids.
                Toast.makeText(context, "Camera permission is needed to take a photo", Toast.LENGTH_SHORT).show()
            },
        )
    }
    val onCapturePhoto: () -> Unit = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchCameraCapture()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // The mic. `voiceGestureActive` is the one piece of this that still lives here: it tracks
    // the FINGER, and a finger cannot survive a rotation any more than the gesture itself can —
    // Android delivers a touch-cancel to the still-composed tree before tearing it down for a
    // config change, which reaches `MicButton`'s own pointer loop the same way any other
    // system-cancelled gesture already does (see that composable's own KDoc), so an unlocked hold
    // interrupted by a rotation ends through the ordinary release path below before recomposition
    // ever happens. Everything the gesture itself cannot own instead — the recorder, the lock
    // flag, the elapsed clock — lives on `ChatViewModel` now, for the same reason `stagedDocuments`
    // and `mediaPreview` already do there (see that class's own note on it): a locked take has
    // nothing further to do with the finger at all, so it needs to survive what the finger cannot.
    val haptics = LocalHapticFeedback.current
    var voiceGestureActive by remember { mutableStateOf(false) }
    val voiceLocked by viewModel.voiceLocked.collectAsState()
    val voiceElapsedMs by viewModel.voiceElapsedMs.collectAsState()
    val voicePaused by viewModel.voicePaused.collectAsState()
    val voiceCaptureLive by viewModel.voiceCaptureLive.collectAsState()
    val voiceWaveformSamples by viewModel.voiceWaveformSamples.collectAsState()
    // Both one-shot events, not state — see `ChatViewModel`'s own note on why a `StateFlow` would
    // re-fire either of these the moment a rotation resumes collection.
    LaunchedEffect(Unit) {
        viewModel.voiceHapticEvents.collect { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    }
    LaunchedEffect(Unit) {
        viewModel.voiceStartFailedEvents.collect { voiceGestureActive = false }
    }

    // The fullscreen gallery's own open/closed state, hoisted above the message list (every
    // row's `onMediaTap` writes here, so any photo or video opens the same viewer instance) and saved
    // ([GalleryTargetSaver]) rather than merely remembered — a rotation recreates this composable
    // from scratch, and only a saved value survives that to reopen the same gallery rather than
    // silently closing the viewer.
    var galleryTarget by rememberSaveable(stateSaver = GalleryTargetSaver) { mutableStateOf<GalleryTarget?>(null) }

    // Text and attachments reaching the composer from outside, claimed atomically so a rotation
    // cannot apply the same one twice. The ViewModel places them; this only claims, reports and
    // focuses.
    //
    // Two things gate the focus, not the text: the field is not in the tree at all while a voice
    // take holds the pill, and a share can arrive on the very first composition, before the field
    // has been placed — a `FocusRequester` cannot be used until it has. Waiting a frame covers the
    // second; the take covers the first, and there the words still land, only the keyboard does not.
    val composerFocusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // Waited for before the request is claimed, not after: a rotation cancelling this effect
        // mid-wait must leave the request pending rather than drop a claimed one.
        viewModel.awaitDraftRestored()
        composerRequests.pending.filterNotNull().collect {
            val request = composerRequests.consume() ?: return@collect
            // Nothing suspends between the claim and this call, so a rotation cannot cancel a
            // request already claimed. The restore was awaited above, so the call does not wait.
            val outcome = viewModel.applyComposerRequest(request)
            // Announced from here rather than left for the caller to spot on `pending`, because
            // `consume` has already emptied it by this line — anything watching that value for a
            // share landing is racing this collector and will usually lose.
            onComposerRequestApplied()
            // The photo viewer covers the composer the same way the drawer does: left open, a
            // share's words land in a field nobody can see, and sharing looks like it did nothing.
            galleryTarget = null
            sayStagingRefusals(outcome)
            if (request.text.isNotBlank() && viewModel.mediaPreview.value == null &&
                !voiceLocked && !voiceGestureActive
            ) {
                withFrameNanos {}
                composerFocusRequester.requestFocus()
            }
        }
    }
    var pendingShortcutVoice by rememberSaveable { mutableStateOf(false) }
    val recordAudioPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val fromShortcut = pendingShortcutVoice
        pendingShortcutVoice = false
        onRecordAudioPermissionResult(
            granted = granted,
            // Ordinary press-and-hold never auto-starts after the dialog closes because the finger
            // is long gone. A `jarvis://voice` deep link starts a locked hands-free take, so
            // granting permission from that path starts recording immediately.
            onGranted = {
                if (fromShortcut && !voiceGestureActive && !voiceLocked) {
                    onComposerRequestApplied()
                    galleryTarget = null
                    voiceGestureActive = true
                    viewModel.startLockedVoiceTake(voiceCacheDir)
                }
            },
            onDenied = {
                // The same dead end the camera denial is: the dialog is gone and nothing on screen
                // explains the silence, which is exactly the tap-that-does-nothing §7b forbids.
                Toast.makeText(context, "Microphone permission is needed to record a voice message", Toast.LENGTH_SHORT).show()
            },
        )
    }
    LaunchedEffect(navigationIntents) {
        navigationIntents.pending.collect { intent ->
            if (intent is NavigationIntent.StartVoiceMessage && navigationIntents.consumeStartVoiceMessage()) {
                if (voiceGestureActive || voiceLocked) return@collect
                onComposerRequestApplied()
                galleryTarget = null
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    voiceGestureActive = true
                    viewModel.startLockedVoiceTake(voiceCacheDir)
                } else {
                    pendingShortcutVoice = true
                    recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }
    }
    val onRecordPress: () -> Unit = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            voiceGestureActive = true
            viewModel.startVoiceTake(voiceCacheDir)
        } else {
            recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val onRecordRelease: () -> Unit = {
        // `!voiceLocked` is the release's own half of the lock handoff: a lock has already
        // claimed this take, and the finger lifting afterward — from `MicButton`'s own up event,
        // fired unconditionally — must find nothing left for it to do here. Stopping capture,
        // sending, or cancelling from a release once locked would all be the take ending on a
        // gesture that no longer owns it.
        if (voiceGestureActive && !voiceLocked) {
            voiceGestureActive = false
            viewModel.releaseVoiceTake(voiceCacheDir)
        }
    }
    val onRecordCancel: () -> Unit = {
        // Guarded the same way `onRecordRelease` is, and that guard is what makes the release
        // that follows a cancel a no-op: it always fires from `MicButton`'s own up event, but by
        // then `voiceGestureActive` is already false. A cancel can never reach here once locked —
        // the drag that fires it is gone along with the mic (see `ChatInputBar`'s own KDoc) — so
        // this needs no `voiceLocked` guard of its own.
        if (voiceGestureActive) {
            voiceGestureActive = false
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            viewModel.cancelVoiceTake(voiceCacheDir)
        }
    }
    val onRecordLock: () -> Unit = {
        // The gesture ends here; the take does not. This leaves `voiceGestureActive` set —
        // deliberately: `onLockedDiscard`/`onLockedSend` are what clear it on the way back to
        // `Idle`, and both need it true going in the same way `onRecordCancel` does. Nothing
        // between here and there may clear it early, or `captureState` would fall through to
        // `Holding` the instant a lock latches.
        if (voiceGestureActive && !voiceLocked) {
            viewModel.lockVoiceTake()
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    val onLockedDiscard: () -> Unit = {
        // The same shape `onRecordCancel` gives a still-holding cancel, minus the gesture-active
        // guard that button no longer applies to: a lock has already cleared the finger from the
        // equation, so only `voiceLocked` gates this.
        if (voiceLocked) {
            voiceGestureActive = false
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            viewModel.discardLockedVoiceTake(voiceCacheDir)
        }
    }
    val onLockedSend: () -> Unit = {
        // The same stop-then-send `onRecordRelease` runs on an ordinary release, reachable here
        // from a tap instead — see that function's own note on why a release itself must not.
        if (voiceLocked) {
            voiceGestureActive = false
            viewModel.sendLockedVoiceTake(voiceCacheDir)
        }
    }
    val onLockedPause: () -> Unit = {
        // Gated on `voiceLocked` the same way `onLockedDiscard`/`onLockedSend` are, for the same
        // consistency — `VoiceRecorder.pause` is already a safe no-op on anything but a live
        // recording, so this guard is belt-and-suspenders, not the thing making it safe.
        if (voiceLocked) {
            viewModel.pauseVoiceTake(voiceCacheDir)
        }
    }
    val onLockedResume: () -> Unit = {
        if (voiceLocked) {
            viewModel.resumeVoiceTake(voiceCacheDir)
        }
    }

    // The Files tile: SAF's own multi-select, arbitrary MIME — unlike the Photo Picker there is
    // no `maxItems` this contract can enforce for us, so the per-message cap is entirely
    // `addStagedDocuments`'s own job (`PickedFile.kt`), the same way `capPicks` is the one place
    // a Photo Picker bundle can never exceed it either. Picks stage directly into the composer's
    // own chip row rather than opening a preview — the document half of the design's two
    // composition paths never shares the media path's staging surface.
    val stagedDocuments by viewModel.stagedDocuments.collectAsState()
    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        // `viewModel.viewModelScope`, not a composition-scoped scope — same reason the Photo
        // Picker's own callback uses it: the picker can return moments before a rotation tears
        // this composable down, and a picked file must still reach the chip row rather than
        // vanishing with the coroutine that was decoding it.
        viewModel.viewModelScope.launch {
            val picks = uris.map { uri -> pendingAttachmentFactory.createDocument(uri).attachment }
            sayStagingRefusals(
                viewModel.stage(ComposerRequest(attachments = picks, landing = ComposerLanding.Chips)),
            )
        }
    }
    val onPickFiles: () -> Unit = { documentPickerLauncher.launch(arrayOf("*/*")) }

    // Rebuilding `slashMenuState` when `commands` arrives (empty → fetched) re-seeds it with the
    // CURRENT draft below, so a menu typed before the fetch resolved opens the moment it does,
    // rather than waiting for the next keystroke.
    //
    // `distinctUntilChanged()`: `TextFieldState.text` carries selection/composition alongside
    // the characters, so it invalidates on more than an edit — losing focus, or the system
    // reclaiming it, touches it too. Without this, that non-edit would still reach
    // `onDraftChanged`, which resets a prior dismissal (see its own KDoc: "any edit... clears a
    // prior dismissal") for an interaction that was never an edit at all.
    LaunchedEffect(slashMenuState) {
        snapshotFlow { draftState.text.toString() }
            .distinctUntilChanged()
            .collect { draft ->
                // The fetch itself only ever runs once per process (CommandsCache); calling this
                // on every '/'-prefixed edit is just how the screen names "the first plausible
                // need", not a repeated network request.
                if (draft.startsWith("/")) viewModel.loadCommandsIfNeeded()
                slashMenuState.onDraftChanged(draft)
                // Asked on every emission, not once: rebuilding `slashMenuState` when the
                // commands arrive re-seeds it with this same restored text, which must not open it.
                if (viewModel.isUntouchedRestore(draft)) slashMenuState.onDismissed()
                slashMenu = slashMenuState.current
            }
    }

    // The active message selection. `MessageSelection` holds no Compose state of its own — same
    // split as `SlashMenuState` above — so `selectedIds` is copied out by hand on every mutation,
    // which is what makes a long-press or an exit actually recompose the screen.
    val messageSelection = remember { MessageSelection() }
    var selectedIds by remember { mutableStateOf(messageSelection.selectedIds) }
    val enterSelection: (Long) -> Unit = { id ->
        messageSelection.enter(id)
        selectedIds = messageSelection.selectedIds
    }
    // Tap-to-extend, while a selection is already active: adds or removes exactly the tapped
    // message, leaving the rest of the set untouched — the entry gesture (long-press) and the
    // extend gesture (tap) are deliberately different calls, not one another's alias.
    val toggleSelection: (Long) -> Unit = { id ->
        messageSelection.toggle(id)
        selectedIds = messageSelection.selectedIds
    }
    val exitSelection: () -> Unit = {
        messageSelection.clear()
        selectedIds = messageSelection.selectedIds
    }
    // The bar's own ✕ calls `exitSelection` directly; this is the system-back half of the same
    // exit, enabled only while there is a selection to leave — otherwise back does whatever it
    // would do on this screen with none of this in play.
    BackHandler(enabled = selectedIds.isNotEmpty(), onBack = exitSelection)

    // Stick to the bottom. When a new message lands — a live reply, or your own send — follow
    // it down IF you were at the bottom watching. Scrolled up to read something old, stay put:
    // the jump-to-newest affordance for that case belongs to the unread model (§6c). A
    // reverse-layout list does not move itself for a new newest row, so this is what makes a
    // live reply appear rather than sit below the fold.
    //
    // The follow flag flips only on a *settled user scroll*, never on a content shift. A plain
    // "is the newest row visible now" check would read the index a reconnect's backlog merge
    // had already pushed up and wrongly conclude you had scrolled away — under-reacting exactly
    // where a burst of missed messages lands while you sit at the bottom.
    //
    // `viewModel.followBottom` — not a local `remember` — for the same reason `hasLanded` just
    // below already is not: a rotation recreates this composable, and only a value that survives
    // that can answer "where did the reader leave from" truthfully. §6c keys a return's landing
    // on exactly that answer, never on elapsed time, so a `remember`ed flag reset to `true` by the
    // rotation itself would make every rotation claim "was at the bottom" and re-land — the very
    // glitch a configuration change is supposed to be invisible to.
    val followBottom by viewModel.followBottom.collectAsState()
    val setFollowBottom: (Boolean) -> Unit = viewModel::setFollowBottom

    // The open position resolves once per VISIT, not once per composable (§6c): held exactly
    // where the reader left it if they left scrolled up in history, else at the unread divider if
    // there is unread, else at the bottom (never auto-scroll past unread on open).
    // `viewModel.hasLanded` — not a local `remember` — is what makes a re-decide possible at all:
    // a rotation recreates this composable, and only a ViewModel-owned flag survives that to hold
    // the landing instead of re-running it against a boundary that has since moved. On a genuine
    // foreground return `ChatViewModel.onChatForegroundReturn` drops it back to false, and the two
    // effects below re-arm exactly as they do on the very first visit — otherwise a
    // background-and-return's bottom-anchored first frame would scroll to the newest and mark the
    // whole unread run read before the divider is ever landed on again.
    val hasLanded by viewModel.hasLanded.collectAsState()

    // The newest message, which the follow-scroll and the thinking indicator both key on. Null while
    // slot 0 is not loaded: both wait rather than guess at a newest message, and a reader who
    // jumped far back (newest evicted) is not moved.
    val newestLocalId by remember { derivedStateOf { lazyPagingItems.itemSnapshotList.getOrNull(0)?.localId } }

    // Follow the newest message down when you are at the bottom. Keyed on the IDENTITY of the
    // newest row — index 0 of the snapshot is the newest, the cache being newest-first — rather
    // than the item count: *who* is newest is the exact question, and a staged send or an SSE
    // reply both answer it, where a count is an indirect proxy that can move for reasons the
    // scroll should ignore (and, with a `maxSize` window, need not move at all). Gated on
    // `followBottom`, so a reply arriving while you read older history never yanks the view (§6c).
    // `collectLatest` over `hasLanded`, not a one-shot `first { it }`: a genuine return drops
    // `hasLanded` back to false, and the inner collector must stop following the newest row for
    // that window too — resuming it before the fresh landing resolves is the same premature-scroll
    // bug a re-armed advance-on-read guards against just below.
    //
    // Scoped to `Lifecycle.State.RESUMED`, not merely launched once: a STOPPED activity freezes
    // recomposition and layout but not composition's own coroutines, so an unscoped collector
    // would go on watching Paging's live snapshot and calling `animateScrollToItem` with nobody
    // looking — the same armed-across-background shape the advance-on-read collector below has,
    // and the one that actually corrupts the read cursor there (see that effect's own note).
    // `repeatOnLifecycle` cancels this block below RESUMED and restarts it on every return, ordered
    // against `onChatForegroundReturn` by the platform itself: that reset runs at `ON_START` (the
    // `LifecycleStartEffect` above), this collector does not exist again until `ON_RESUME`, and
    // `ON_START` always precedes `ON_RESUME` — so the reset is provably complete before this ever
    // sees a frame.
    LaunchedEffect(listState, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.hasLanded.collectLatest { landed ->
                if (!landed) return@collectLatest
                snapshotFlow { newestLocalId }
                    .distinctUntilChanged()
                    .collect { newestLocalId ->
                        if (newestLocalId != null && followBottom) {
                            listState.animateScrollToItem(0)
                        }
                    }
            }
        }
    }

    // The jump-to-newest button shows exactly while the newest row is scrolled off the bottom.
    // Reverse layout: index 0 is the newest, at the bottom, so `firstVisibleItemIndex > 0` means
    // it has scrolled out of view above — the same signal `followBottom` reads, but live (this
    // recomputes as you scroll, not only when the scroll settles). Kept unread-blind on purpose:
    // visibility is a plain scroll-to-newest affordance; the unread count rides on it separately,
    // as the badge `JumpToNewestOverlay` passes through — gated on its own `unreadNow > 0`.
    val showJumpButton by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }

    // The device's own 12/24-hour preference, not a choice of ours. Read here rather than
    // baked into the model: it is a system setting, and hard-coding either convention makes
    // the app wrong for half the world.
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)

    // "Today" and "Yesterday" are claims about the CURRENT date, and this composable can
    // outlive one. Leave the app open past midnight and yesterday's pill goes on saying
    // "Today" until something happens to force a resync — a label that is confidently,
    // silently wrong, which is the worst kind. So the date is state, and it ticks.
    val zone = remember { ZoneId.systemDefault() }
    val today by produceState(initialValue = LocalDate.now(zone), zone) {
        while (true) {
            val now = ZonedDateTime.now(zone)
            // Sleep to the next local midnight, not for a fixed 24h: a fixed interval drifts
            // across a DST change and would relabel the thread an hour early or late.
            val nextMidnight = now.toLocalDate().plusDays(1).atStartOfDay(zone)
            delay(Duration.between(now, nextMidnight).toMillis().coerceAtLeast(1_000L))
            value = LocalDate.now(zone)
        }
    }

    // The paged thread is newest-first (the cache orders it that way so Paging's cold-start anchor
    // lands on the newest row — MessageDao / chat.md), which is what a reverse-layout list wants:
    // index 0 is the newest, at the bottom.
    // The entry boundary the unread divider is drawn from (§6c): frozen for the visit, so the
    // divider holds its place while advance-on-read moves the live cursor past it.
    val readSnapshot by viewModel.readSnapshot.collectAsState()
    val boundaryState by viewModel.unreadBoundary.collectAsState()
    // What an inbound image cell needs to form its own fetch URL (architecture §6).
    val baseUrl by viewModel.baseUrl.collectAsState()
    // `caughtUp` and `landingLeftAtBottom` are what the open-position decision itself reads —
    // frozen for this visit the same way `readSnapshot` is (§6c). `unreadNow` below is NOT one of
    // them: the decision reads `viewModel.unreadCountNow()` fresh from the cache instead (see that
    // function's own doc for the requery-lag race a collected copy would lose). This collected
    // copy is display-only — the jump-FAB's badge, further down.
    val caughtUp by viewModel.caughtUp.collectAsState()
    val unreadNow by viewModel.unreadCount.collectAsState(initial = 0)
    val landingLeftAtBottom by viewModel.landingLeftAtBottom.collectAsState()
    // Whether THIS visit's landing is a notification tap's override (§6c) — `viewModel.landingForced`'s
    // own doc has why `landingLeftAtBottom` alone cannot carry this. Read only by the landing
    // effect's own AtBottom branch below.
    val landingForced by viewModel.landingForced.collectAsState()
    val isThinking by viewModel.isThinking.collectAsState()
    val thinkingTier by viewModel.tier.collectAsState()
    // Keyed by serverId — the tap this row's own block is mid-flight on, timed out
    // on, or failed to send, per `ChatViewModel.tapBlockAction`'s own doc.
    val blockTaps by viewModel.blockTaps.collectAsState()

    // The hub is serving a contract this build was not compiled against, so the app can no longer be
    // sure it parses the hub's replies: the screen blocks sending and tapping rather than throw 422s
    // the user cannot act on (architecture §7c's tripwire).
    val updateRequired by viewModel.updateRequired.collectAsState()

    // A tapped search hit, claimed once. `consume` — not a read — so a rotation cannot replay
    // a landing the first pass already made.
    LaunchedEffect(Unit) {
        val intent = navigationIntents.pending.value
        if (intent is NavigationIntent.ShowMessage) {
            navigationIntents.consume()
            viewModel.focusMessage(intent.id)
        }
    }
    val focus by viewModel.focus.collectAsState()
    // The searched message stays picked out after the landing, so the eye finds what the tap
    // asked for. Deliberately NOT rememberSaveable: after a rotation the reader is looking at
    // the thread already; re-painting the highlight would re-answer a question they stopped
    // asking. The first press anywhere starts its EXIT rather than clearing it — a tint that
    // vanishes in one frame reads as a glitch, not a dismissal — and the id is only dropped
    // once the fade has finished, so the row keeps drawing until there is nothing to draw.
    var highlightedServerId by remember { mutableStateOf<Int?>(null) }
    var highlightLeaving by remember { mutableStateOf(false) }
    val highlightReducedMotion = rememberReducedMotion()
    val highlightAlpha by animateFloatAsState(
        targetValue = if (highlightLeaving) 0f else 1f,
        // Reduced motion snaps rather than merely speeding up — the same contract every other
        // animation in this file honours.
        animationSpec = if (highlightReducedMotion) snap() else tween(HIGHLIGHT_FADE_MILLIS),
        finishedListener = { settled ->
            if (settled == 0f) {
                highlightedServerId = null
                highlightLeaving = false
            }
        },
        label = "searchHighlightFade",
    )

    // The list as drawn: one slot per message in the cache, newest first, null where a slot's page
    // is not loaded. A slot's index IS its message's absolute position, so the same index names
    // the same message before and after any reload — nothing below converts between list space
    // and message space.
    val slots = lazyPagingItems.itemSnapshotList
    // The loaded messages alone, for the readers that have no use for positions.
    val messages = slots.items

    // Pins live right now, from the one list the ViewModel keeps current: a pin that lapses while
    // the screen is up loses its mark, leaves the bar and becomes pinnable again at that instant.
    val activePins by viewModel.activePins.collectAsState()
    val shownPin by viewModel.shownPin.collectAsState()
    val activePinIds = remember(activePins) { activePins.mapTo(HashSet()) { it.pin.serverId } }
    // The selection, resolved to messages from the cache by id rather than from the pager's
    // window: a jump evicts the selected rows from memory and they must still be there to act on,
    // and a message selected from the pinned bar needs no special case. Each result carries the
    // ids it was read for, so the previous selection's rows are never mistaken for the current
    // one's while the new query is in flight.
    val resolution by produceState(initialValue = emptySet<Long>() to emptyList<CachedMessage>(), selectedIds) {
        // Captured at launch: `selectedIds` is live state, and an answer for the old ids landing
        // after it changed must not be tagged with the new ones.
        val ids = selectedIds
        viewModel.messagesByLocalIds(ids).collect { value = ids to it }
    }
    // Rows answered for a previous selection are never acted on: while the read for the current
    // ids is in flight the selection resolves to nothing, so the bar's actions are absent for that
    // frame rather than offered over the wrong messages.
    val selectedMessages = if (resolution.first == selectedIds) resolution.second else emptyList()
    // The selection ends when its messages no longer exist — a history rebuild — and only once
    // the read for the current ids has answered, so an in-flight query never reads as "gone".
    LaunchedEffect(resolution, selectedIds) {
        if (resolution.first == selectedIds && selectionResolvedToNothing(selectedIds, selectedMessages)) exitSelection()
    }

    // Copy and Share both act on the CURRENT resolved selection, then
    // hand it to their own `MessageAction` — Copy over the same `LocalClipboard`/`ClipEntry`
    // pattern `CodeCopyButton` (`ui/richtext/RichText.kt`) already uses for a single code block,
    // Share over `Intent.ACTION_SEND`(`_MULTIPLE`), handing over only bytes already on the
    // device — `attachmentCacheFile`, or Coil's own disk cache copied into it — and never
    // fetching over the network. Neither needs its own join logic;
    // both read `joinForExport`, already thread-ordered.
    val clipboard = LocalClipboard.current
    val copyAction = remember(clipboard) { CopyAction(clipboard) }
    // The same [imageLoader] every inline image surface already renders through — reading its
    // disk cache (never fetching from it) is what lets Share resolve a photo that was only ever
    // rendered, never explicitly downloaded. Handed over as a supplier, not called here: resolving
    // it is a disk read, and this line runs on the composing thread — `coilCacheReader`'s own doc
    // has the rest.
    val coilCache = remember(imageLoader) { coilCacheReader { imageLoader.diskCache } }
    val shareAction = remember(context, coilCache) {
        ShareAction(
            context = context,
            cacheDir = { context.cacheDir },
            // Read fresh on every share, not the composition-scoped `baseUrl` snapshot above —
            // this lambda is captured once by `remember` and must not go stale across a session
            // reconnect.
            baseUrl = { viewModel.baseUrl.value },
            coilCache = coilCache,
            onUnavailable = {
                Toast.makeText(context, "Couldn't share — one of the selected items isn't downloaded", Toast.LENGTH_SHORT).show()
            },
        )
    }
    val actionScope = rememberCoroutineScope()
    val onCopySelection: () -> Unit = {
        val selected = selectedMessages
        actionScope.launch { copyAction.perform(selected) }
    }
    val onShareSelection: () -> Unit = {
        val selected = selectedMessages
        actionScope.launch { shareAction.perform(selected) }
    }
    // Reply is offered where Pin is: exactly one message, and one the hub has accepted — the
    // quote is addressed by hub id. Unlike Pin it stays offered on a message that is already pinned.
    val showReply = remember(selectedMessages) { selectionCanReply(selectedMessages) }
    // The one entry into a reply, for the selection bar and the swipe alike.
    val replyTo: (CachedMessage) -> Unit = { message ->
        viewModel.startReply(message)
        // The keyboard comes up so the answer can be typed; absent while a voice take holds the pill.
        runCatching { composerFocusRequester.requestFocus() }
    }
    val onReplySelection: () -> Unit = {
        selectedMessages.singleOrNull()?.let(replyTo)
        exitSelection()
    }
    // The message the duration drawer is choosing for, by local id; saved so a rotation reopens it.
    var pinTargetLocalId by rememberSaveable { mutableStateOf<Long?>(null) }
    val showPin = remember(selectedMessages, activePinIds) {
        selectionCanPin(selectedMessages, activePinIds)
    }
    val onPinSelection: () -> Unit = {
        pinTargetLocalId = selectedIds.singleOrNull()
    }
    val showUnpin = remember(selectedMessages, activePinIds) {
        selectionCanUnpin(selectedMessages, activePinIds)
    }
    // Not saved across a rotation: a toast caught mid-rotation is simply lost, which neither
    // repeats its message nor runs its Undo.
    val toastState = rememberActionToastState()
    val onUnpinSelection: () -> Unit = {
        val serverId = selectedMessages.singleOrNull()?.serverId
        val pin = activePins.firstOrNull { it.pin.serverId == serverId }?.pin
        if (pin != null) {
            viewModel.unpinMessage(pin.serverId)
            toastState.show("Unpinned", ToastAction("Undo") { viewModel.restorePin(pin) })
        }
        exitSelection()
    }
    // Copy's own enablement — see `SelectionBar`'s own doc: false exactly when nothing selected
    // has text a clipboard could receive.
    val copyEnabled = remember(selectedMessages) {
        selectionCarriesText(selectedMessages)
    }
    // Whether every attachment in the selection is already on the device — the ONE disk-read
    // Share and Save both gate on (`selectionAttachmentsPresent`), computed exactly once here
    // rather than once per action: a second `LaunchedEffect` running the identical check would be
    // a second thing to go stale, in the same change that exists partly to avoid that. Starts
    // `false` (never a stale "enabled" hanging over from the previous selection) and settles once
    // the check resolves, the same "starts conservative, promotes once confirmed" shape
    // `FileAttachmentCell`'s own cache check already follows.
    var selectionAttachmentsLocal by remember { mutableStateOf(false) }
    LaunchedEffect(selectedMessages) {
        val selected = selectedMessages
        selectionAttachmentsLocal = selectionAttachmentsPresent({ context.cacheDir }, viewModel.baseUrl.value, coilCache, selected)
    }
    // Share's own enablement — `selectionIsShareCoherent` is checked first and short-circuits on
    // a mixed text/media selection; no presence check is worth reading twice for a selection
    // Share is going to refuse either way.
    val shareEnabled = remember(selectedMessages, selectionAttachmentsLocal) {
        selectionIsShareCoherent(selectedMessages) && selectionAttachmentsLocal
    }

    // The selection bar's own bulk Save — every attachment in the selection, kind-routed by
    // `AttachmentSaver.saveAttachment` itself (image/video/everything-else), reported as one
    // honest summary rather than a flat success (§7b). No progress is surfaced while a batch
    // runs — see `SaveAction`'s own doc for why that was tried and reversed — so `savingSelection`
    // is a plain flag, never a count: it only dims the button for the span of the call and blocks
    // a second tap on the same selection mid-batch.
    var savingSelection by remember { mutableStateOf(false) }
    // "You just saved THIS selection" — held only for as long as `selectedIds` itself doesn't
    // change, never re-derived by comparing against what was saved: the `LaunchedEffect` below
    // resets this the instant `selectedIds` changes to ANY new value, including one that later
    // happens to match an earlier selection again, so the claim is never re-checked, only ever
    // discarded — the same reason `FullscreenMediaViewer`'s own per-image memory resets on
    // teardown rather than by comparing a reopened target against the one before it (a `Set`
    // rebuilt to the same content would otherwise read as "unchanged" under equality, which is
    // exactly the trap that memory avoids). Only a FULLY successful batch sets it
    // ([allAttachmentsSaved]) — a partial failure must leave Save live, or the failures it left
    // behind have no way back in (§7b).
    var justFullySavedThisSelection by remember { mutableStateOf(false) }
    LaunchedEffect(selectedIds) { justFullySavedThisSelection = false }
    val saveAction = remember(coilCache) {
        SaveAction(
            attachmentSaver = attachmentSaver,
            // Read fresh on every attachment, not the composition-scoped `baseUrl` snapshot above
            // — the same reasoning `shareAction`'s own `baseUrl` lambda already gives.
            baseUrl = { viewModel.baseUrl.value },
            coilCache = coilCache,
            onResult = { outcomes ->
                savingSelection = false
                if (allAttachmentsSaved(outcomes)) justFullySavedThisSelection = true
                Toast.makeText(context, saveSummaryMessage(outcomes), Toast.LENGTH_LONG).show()
            },
        )
    }
    val onSaveSelection: () -> Unit = {
        val selected = selectedMessages
        savingSelection = true
        actionScope.launch { saveAction.perform(selected) }
    }
    // Save's own enablement: every selected message carries an attachment (the true mirror of
    // `copyEnabled` — see `selectionHasAttachments`'s own doc), every one of them already on the
    // device (Save never fetches, the same rule Share applies and the same disk read as
    // `shareEnabled` above), and this exact selection was not just fully saved.
    val saveEnabled = remember(selectedMessages, selectionAttachmentsLocal, justFullySavedThisSelection) {
        selectionHasAttachments(selectedMessages) &&
            selectionAttachmentsLocal &&
            !justFullySavedThisSelection
    }

    // The fullscreen viewer's own Save button. The viewer owns the button's own state (which page
    // is running, its progress, which pages already finished) — this is only the byte-moving step
    // it calls to do that, plus telling the user what happened. The `Attachment` itself is looked
    // up fresh from the current paged snapshot rather than carried on `GalleryItem` (which
    // deliberately holds only an id and a URL — see its own KDoc), the same "read the live
    // snapshot at the moment of the tap, rather than carry a copy forward" approach
    // `onCopySelection`/`onShareSelection`/`shareEnabled` above already take for a selection.
    //
    // Returns `null`, never a widened `AttachmentSaveOutcome`, when the attachment itself never
    // resolved: `AttachmentSaveOutcome` is `attachmentSaver.saveAttachment`'s own three-way
    // result, and "never got as far as attempting a save" is not a fourth way that call can end —
    // it is a condition of THIS lookup, resolved before `attachmentSaver.saveAttachment` — the one
    // suspend call in this whole function — is ever reached. `AttachmentSaveOutcome` stays exactly
    // three cases for this reason: a selection's own attachments (`SaveAction`, `MessageAction.kt`)
    // come straight off `CachedMessage.attachments`, with no equivalent "might not resolve" step,
    // so a case only this lookup can produce has no business on a type meant to describe what
    // `saveAttachment` itself decided.
    val onSaveMedia: suspend (GalleryItem, (Float?) -> Unit) -> AttachmentSaveOutcome? = { item, onProgress ->
        val attachment = messages.firstNotNullOfOrNull { message ->
            message.attachments.firstOrNull { it.id == item.attachmentId }
        }
        val noun = if (item.isVideo) "video" else "image"
        if (attachment == null) {
            // The message this item belonged to fell out of the loaded page window between the
            // tap and this lookup — the same edge Share already accepts for a stale selection,
            // never a crash, just nothing to save (§7b: said plainly, not swallowed).
            Toast.makeText(context, "Couldn't save — the $noun is no longer available", Toast.LENGTH_SHORT).show()
            null
        } else {
            val outcome = attachmentSaver.saveAttachment(
                attachment = attachment,
                url = item.url,
                coilCache = coilCache,
                download = fileDownloader::download,
                onProgress = onProgress,
            )
            val message = when (outcome) {
                AttachmentSaveOutcome.Saved -> if (item.isVideo) "Saved to Movies/Jarvis" else "Saved to Pictures/Jarvis"
                AttachmentSaveOutcome.FetchFailed -> "Couldn't save — couldn't download the $noun"
                AttachmentSaveOutcome.WriteFailed -> "Couldn't save — couldn't write to the gallery"
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            outcome
        }
    }

    // The message that carries the unread band: the id the ViewModel froze for this visit, found in
    // Room rather than in the loaded window, so it holds however far back the unread run starts.
    // Null — no band — when nothing is unread or no read message is cached to anchor it.
    val unreadBoundary: Int? = boundaryState?.serverId

    // Which edge of a selected message borders an ALSO-selected neighbour, keyed by `localId`.
    // Recomputed whenever the selection itself changes, not just when the slots do — a toggle
    // mid-run has to reshape the band immediately. A header or an unloaded slot between two
    // messages breaks the run.
    val selectionRunEdges = remember(IdentityKey(slots), selectedIds, unreadBoundary, today, zone) {
        runEdges(slots, selectedIds) { index -> headerAt(slots, index, unreadBoundary, today, zone) }
    }

    // ---------------------------------------------------------------- topmost visible message
    //
    // The one message the sticky day-pill needs, and the newest one the read cursor may follow.
    // Rather than each walking `visibleItemsInfo` itself, the scan runs once here and each
    // consumer reads its own field off the result.
    //
    // The only inversion this relies on: `reverseLayout = true` means index 0 is the newest, at
    // the BOTTOM, so reversed, `visibleItemsInfo.last()` is the TOPMOST item on screen.
    //
    // The loaded messages by key. Derived rather than remembered per snapshot: the scan below is
    // built once and must see every later page, and a derivation reads the current snapshot
    // wherever it is read from.
    val loadedByLocalId by remember {
        derivedStateOf { lazyPagingItems.itemSnapshotList.items.associateBy { it.localId } }
    }
    // `listState.layoutInfo.visibleItemsInfo` is FROZEN while the activity is stopped (backgrounded,
    // not killed) — layout does not run without an active window — but the loaded messages are not:
    // Paging's collector lives in composition, which keeps running regardless. Resolving by KEY
    // (`resolveVisibleMessages`) rather than the frozen `.index` is what keeps a pinned layout
    // naming the messages it actually showed, never whichever new message a live merge has since
    // shuffled into the same slot underneath it — see that function's own doc.
    val visibleMessages = remember {
        derivedStateOf {
            resolveVisibleMessages(
                visibleKeys = listState.layoutInfo.visibleItemsInfo.map { it.key },
                messageByKey = { key -> (key as? Long)?.let { loadedByLocalId[it] } },
                epochDayOf = { message -> messageDay(message.createdAt, zone)?.toEpochDay() },
            )
        }
    }

    // ---------------------------------------------------------------- the sticky pill
    //
    // The design pins the day under the top bar while that day's messages scroll past. There
    // is no `stickyHeader` for this: in a reverseLayout list it pins to the layout's start,
    // which visually is the BOTTOM — the wrong edge.
    //
    // So it is hand-built, and DELIBERATELY WITHOUT TOUCHING ITEM OFFSETS. Offsets are the one
    // thing in a reversed list whose coordinate space I would have to establish empirically,
    // and the whole feature can be expressed without them:
    //
    //   the pinned day == the day of the TOPMOST VISIBLE MESSAGE.
    //
    // The hand-off falls out for free. A day's own header sits ABOVE that day's first message,
    // so it can only be visible when nothing older is on screen — which is exactly when the
    // pinned pill is showing that same day. So: hide the header whose day is the pinned one, and
    // the overlay stands in for it. Scroll one notch further, an older message appears above it,
    // the pinned day becomes the older one, and the header reappears in the flow and rides down
    // with the content. That is what "unpinning" is. While the topmost visible slot is still
    // empty there is no date to pin, so the pill is absent.
    //
    // Wrapped in its own `derivedStateOf` so this recomposes only when the DAY changes, not on
    // every change to the shared derivation above (e.g. the newest-visible id ticking as you
    // scroll).
    val stickyDay by remember { derivedStateOf { visibleMessages.value.topmostEpochDay } }

    // The list position of the message that carries the unread band, or -1 when there is no band.
    // The loaded position when the message is on hand (a live arrival moves it), else the absolute
    // position Room gave for the visit. The re-arm below reads it.
    val dividerIndex by remember {
        derivedStateOf {
            val boundary = boundaryState
            val id = boundary?.serverId
            if (id == null) {
                -1
            } else {
                lazyPagingItems.itemSnapshotList.indexOfFirst { it?.serverId == id }
                    .takeIf { it >= 0 } ?: boundary.position
            }
        }
    }

    // The landing for a tapped search hit. The ViewModel has already put the message in the cache
    // and asked Room for its absolute position, and the list's index IS that position, so this is
    // a scroll. **It confirms rather than hopes**: a live arrival between the count and the scroll
    // pushes every older message one position down, so after the scroll the slot is checked to hold
    // the target and, if it does not, the position is asked for once more. Two attempts at most, so
    // a landing always resolves — a second arrival inside that window moves the reader a row, not
    // a hundred.
    LaunchedEffect(focus) {
        val request = focus
        if (request !is FocusRequest.At) return@LaunchedEffect
        // Not at the bottom any more, so the follow-scroll must not yank us back to it — the
        // same guard the unread-divider landing takes for the same reason.
        setFollowBottom(false)
        var position = request.position
        for (attempt in 1..2) {
            listState.scrollToItemCentered(position)
            // The slot's page loads as the scroll composes it; wait for it. A position past the
            // list's end is NOT an answer: after a walk the cache already holds the target while
            // the list still has its old, shorter length, and taking that as "settled" spends the
            // attempt and leaves the scroll clamped to the old end. Bounded: a page that never
            // loads must not hold the landing, so a timeout reads as "the target is not there".
            val held = withTimeoutOrNull(LANDING_WAIT_MILLIS) {
                snapshotFlow { loadedSlot(lazyPagingItems.itemSnapshotList, position) }
                    .first { it != null }
            }
            // The first scroll measured the slot while it was still an empty placeholder, which
            // is a different height from the message that has loaded into it: centre again.
            if (held != null) listState.scrollToItemCentered(position)
            if (held?.serverId == request.id || attempt == 2) break
            position = viewModel.positionOf(request.id) ?: break
        }
        // Picked out until the reader presses anywhere — the landing is an answer to a tap,
        // and this is the answer pointing at itself. `leaving` is reset too: a new landing
        // during a previous highlight's fade must arrive at full strength, not mid-exit.
        highlightLeaving = false
        highlightedServerId = request.id
        // Cleared here rather than in the ViewModel: this is the only place that knows the
        // scroll actually happened (`docs/design/chat.md`).
        viewModel.clearFocus(request)
    }

    // Arms the jump FAB's NEXT tap: false targets the live oldest unread (read from Room, so it
    // exists however long the run), true targets the newest. Set once a tap has landed on the oldest unread; cleared
    // below if the reader scrolls back up past the divider, so a reader who changed their mind
    // gets the same landing a fresh open would give rather than a jump straight to the newest.
    var fabArmedForNewest by remember { mutableStateOf(false) }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) {
                setFollowBottom(listState.firstVisibleItemIndex == 0)
                // reverseLayout makes `firstVisibleItemIndex` the index at the BOTTOM of the
                // viewport, so a value greater than the divider's index means the bottom of the
                // screen shows a row OLDER than the divider — the reader has scrolled up past the
                // unread section.
                //
                // Keyed on the FROZEN `dividerIndex`, not the live oldest unread the tap itself
                // targets: that one shifts the instant advance-on-read marks the just-landed
                // message read, so resetting off it would fire right after the first tap and
                // wrongly undo the arm before a second tap could ever reach it. The frozen divider
                // does not move, so it is the stable anchor for "has the reader scrolled back out
                // of the unread section".
                if (fabArmedForNewest && dividerIndex >= 0 &&
                    listState.firstVisibleItemIndex > dividerIndex
                ) {
                    fabArmedForNewest = false
                }
            }
        }
    }

    // Advance the read cursor as the reader scrolls newer messages into view: `last_read_id`
    // follows the newest message on screen the hub has seen (§6c). Progressive — what you have
    // scrolled past is read, and reaching the bottom marks everything read — so it reads the
    // NEWEST-visible end of the shared scan, not the topmost. Whether a given id is an actual
    // advance (a smaller one, from a scroll back up, is not) is `ReadSession.advance`'s own call —
    // this only reports what is visible and writes what it is told to.
    // A genuine return that left the reader scrolled up in history does not move them at all
    // (§6c) — `viewModel.landingLeftAtBottom` carries that verdict in, frozen for this visit by
    // `ChatViewModel.onChatForegroundReturn` rather than tracking the live `followBottom`, which
    // starts moving again the moment this effect lands. Left from the bottom (or nothing has been
    // booked yet — the very first visit, or a rebuild), land on the oldest unread message, once
    // per visit: with unread present, that message opens as the ONLY unread one on screen —
    // anchored at the BOTTOM of the viewport, same as the ordinary open-at-newest position, just
    // applied to the oldest unread instead of the true newest. Everything newer stays off-screen
    // below, so you scroll DOWN to reach it and only what you actually reach is marked read
    // (advance-on-read is gated on this, and its general "visible is read" rule already covers
    // this landing spot — no special-casing needed). With none, the default bottom position
    // stands — no scroll, so the cold-start launch path is untouched.
    //
    // The verdict itself — keep position, divider, bottom, or wait — is
    // `ReadSession.decideLanding`'s call (see its own doc for the race between Paging's load and
    // the SSE catch-up that decides the divider-or-bottom branch); this effect only feeds it what
    // is cached and acts on what comes back. The band's position and the read anchor come from
    // the ViewModel's frozen boundary, which is cache-wide, so a run longer than what is loaded
    // still has a target. A landing that waits on its slot can be restarted by the slots changing
    // underneath it; it re-decides from the same frozen boundary and converges once the slot is
    // held. `hasLanded` is a key, not just a guard in the body: a genuine foreground
    // return drops it, and that drop alone must be enough to make this effect reconsider even in
    // the rare frame where `readSnapshot`/`caughtUp`/`landingLeftAtBottom` haven't recomposed yet.
    //
    // The unread count is `viewModel.unreadCountNow()` — read from Room inside the decision, on
    // purpose, and the collected `unreadNow` above must never replace it. The collected copy lags
    // `caughtUp` by a requery hop, so on a foreground return it still reads the pre-background
    // zero in exactly the frame this effect fires — and "caught up with zero unread" is the
    // land-at-the-bottom verdict, over messages the catch-up had already merged. That count is
    // also deliberately NOT a key: the fresh read makes it redundant as a trigger, and every
    // state it could announce arrives through a `slots` emission anyway.
    LaunchedEffect(
        IdentityKey(slots), readSnapshot, boundaryState, caughtUp, hasLanded, landingLeftAtBottom, landingForced,
    ) {
        if (hasLanded) return@LaunchedEffect
        if (readSnapshot == null) return@LaunchedEffect
        // Once caught up the boundary is re-read from Room (post-merge by construction): the
        // visit-start answer predates the catch-up that usually brings the unread.
        val boundary = (if (caughtUp) viewModel.refreshBoundary() else boundaryState)
            ?: return@LaunchedEffect
        when (
            val verdict = viewModel.readSession.decideLanding(
                dividerIndex = if (boundary.serverId != null) boundary.position else -1,
                caughtUp = caughtUp,
                rowsLoaded = messages.isNotEmpty(),
                unreadNow = viewModel.unreadCountNow(),
                hasReadAnchor = boundary.hasReadAnchor,
                leftAtBottom = landingLeftAtBottom,
                forced = landingForced,
            )
        ) {
            is LandingVerdict.AtDivider -> {
                // Not at the bottom, so the follow-scroll must not yank us there.
                setFollowBottom(false)
                // Open ON the oldest unread message, the same way the cold-start launch opens on
                // the newest: `scrollToItem(index)` anchors `index` to the layout's start, which
                // in a reverse layout is the BOTTOM — so this alone makes the oldest unread the
                // only unread message on screen, with the divider and read history above it (as
                // much of it as is loaded) and every newer unread message off-screen below. No
                // further scroll is needed or wanted: a reverse-layout list already refuses to
                // leave blank space at the far edge, so if there is not enough read history
                // loaded above the divider to fill the viewport on its own, it pulls in a little
                // more of the unread run to fill the gap instead — an accepted edge case on a
                // thin read history, not a position to fight with a second scroll. `verdict.forced`
                // needs no read here: a tap with unread present already lands on the oldest
                // unread, which is exactly what this branch already does — nothing left to force.
                listState.landOnMessage(
                    id = checkNotNull(boundary.serverId),
                    startAt = verdict.index,
                    slots = { lazyPagingItems.itemSnapshotList },
                    positionOf = viewModel::positionOf,
                    animate = false,
                )
                viewModel.land()
            }
            is LandingVerdict.AtBottom -> {
                // Ordinary case: the viewport is already at the bottom by construction (a fresh
                // visit's list defaults there; a genuine unforced return that left the reader at
                // the bottom never moved it away), so nothing here may touch it — an
                // unconditional scroll would yank a reader who scrolled up mid-catch-up, the
                // exact jump `M17.3` exists to prevent. Only §6c's override earns a scroll: a
                // notification tap is an explicit ask to be shown the thread, and the viewport it
                // is overriding was left somewhere else entirely, not merely un-scrolled.
                if (verdict.forced) {
                    setFollowBottom(true)
                    listState.scrollToItem(0)
                }
                viewModel.land()
            }
            // The reader left scrolled up in history — hold exactly there. `followBottom` is
            // already false (it is what `landingLeftAtBottom` was booked from), so nothing here
            // scrolls or re-arms the follow-scroll effect; the jump-FAB's badge (`unreadNow`)
            // carries the count from here until the reader asks to be moved.
            LandingVerdict.KeepPosition -> viewModel.land()
            LandingVerdict.Wait -> Unit
        }
    }

    // `collectLatest` over `hasLanded`, the same re-arming shape the follow-scroll effect above
    // uses and for the same reason: the cursor may advance only INSIDE a landed session, so the
    // rows a return newly measures are not read by the act of returning. A genuine foreground
    // return drops `hasLanded`, which cancels whatever this was mid-collecting and holds the
    // cursor still until the next landing resolves; a one-shot `first { it }` would only ever gate
    // the very first visit, letting every later return mark its own newly-measured rows read on
    // their first layout pass — exactly the "returning reads it" mistake this gate exists to rule
    // out.
    //
    // Scoped to `Lifecycle.State.RESUMED`: a STOPPED activity (backgrounded, not killed) freezes
    // recomposition and layout — `visibleItemsInfo` stops moving — but composition's own
    // coroutines keep running, and Paging's collector lives in composition. An FCM tickle merging
    // new messages into Room while stopped still reaches `visibleMessages` above; `hasLanded`
    // alone does not stop it, since it stays `true` across a background — only a genuine RETURN
    // resets it, and none has happened yet while merely stopped. RESUMED-scoping is what keeps
    // this collector from existing at all outside the resumed window, closing the gap `hasLanded`
    // alone cannot reach; `hasLanded` still gates the resumed-but-not-yet-landed window inside it,
    // the two compose rather than one subsuming the other. `repeatOnLifecycle` cancels below
    // RESUMED and restarts on every return, ordered against `onChatForegroundReturn` by the
    // platform itself — see the follow-scroll effect's own note on why `ON_START` always precedes
    // `ON_RESUME`.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.hasLanded.collectLatest { landed ->
                if (!landed) return@collectLatest
                snapshotFlow { visibleMessages.value.newestVisibleServerId }
                    .distinctUntilChanged()
                    .collect { serverId ->
                        viewModel.readSession.advance(serverId)?.let(viewModel::markRead)
                    }
            }
        }
    }

    // Landscape leaves ~1080px of height. The keyboard takes most of it, and the top bar
    // — whose mark is a 76dp canvas — takes ~220px more. What remained was less than a
    // composer's own height, so a Column would clip it: typing in landscape, you could not
    // see what you were typing into.
    //
    // So the top bar stands down while the keyboard is up in landscape. The list shrinks
    // instead, which is the right thing to sacrifice when the user is mid-sentence, and
    // the menu is one keyboard-dismiss away rather than gone.
    //
    // Deliberately NOT a landscape *layout*: this app has no landscape design for chat, so this
    // is the narrowest change that keeps portrait's controls reachable without inventing one.
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val isLandscape =
        LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    Scaffold(
        topBar = {
            if (!(imeVisible && isLandscape)) {
                if (selectedIds.isNotEmpty()) {
                    SelectionBar(
                        count = selectedIds.size,
                        onExit = exitSelection,
                        onCopy = onCopySelection,
                        onShare = onShareSelection,
                        onSave = onSaveSelection,
                        copyEnabled = copyEnabled,
                        shareEnabled = shareEnabled,
                        saveEnabled = saveEnabled,
                        saving = savingSelection,
                        showReply = showReply,
                        onReply = onReplySelection,
                        showPin = showPin,
                        onPin = onPinSelection,
                        showUnpin = showUnpin,
                        onUnpin = onUnpinSelection,
                    )
                } else {
                    ChatTopBar(onOpenDrawer = onOpenDrawer, onOpenSearch = onOpenSearch)
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
        // Zero, because this screen consumes its own bottom inset below. Scaffold's
        // default is `systemBars`, which would pad the content up by the NAV BAR — and
        // then `imePadding` would pad it up by the keyboard on top of that. The two do
        // not stack: the keyboard is drawn OVER the nav bar, so its inset already spans
        // that space. Counting both left a nav-bar-high gap between the list and the
        // keyboard.
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                // `padding` still carries the top bar's height — it is not only insets.
                .padding(padding)
                .background(MaterialTheme.colorScheme.background)
                // safeDrawing is the UNION of the system bars, the IME and the display
                // CUTOUT, resolved for us — and, in landscape, the notch. Horizontal is not
                // optional: rotate the phone and the cutout is on the side, where the list
                // would otherwise run underneath it. Top is omitted because the top bar
                // consumes it itself. Bottom rides on the composer+tray Column's own
                // `imePadding()` plus its trailing nav-bar strip instead (below), so neither
                // inset is a padding this Column has to re-derive.
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        ) {
            // The shown live pin, held between the bar and the thread; the sticky day pill stays
            // the thread's, below it. Absent — not an empty row — when nothing is pinned.
            shownPin?.let { shown ->
                val pinLine = remember(shown.pinned.message) { pinPreviewLine(shown.pinned.message) }
                PinnedBar(
                    text = pinLine,
                    position = shown.position,
                    total = shown.total,
                    dimmed = selectedIds.isNotEmpty(),
                    onTap = viewModel::onPinnedBarTap,
                    onLongPress = { enterSelection(shown.pinned.message.localId) },
                )
            }
            // Pinned above the thread, not floating over it: a refresh that fails leaves
            // whatever is already cached exactly where it was, so this pushes the list down
            // rather than covering the newest message. Tap to retry — a failed RemoteMediator
            // refresh does not re-run itself, so without this the banner would outlive a hub
            // that has since come back. Sending (see onSend) and a stream reattach (above) also
            // retry it, since either one proves the hub reachable again.
            // Persistent and non-dismissable, and with no exit animation unlike the reachability
            // banner below: it tracks the hub's live contract_version, so it clears itself only if the
            // hub and this build come back into agreement. It sits above the blocked region so it
            // stays lit and legible, and pairs with the frozen composer and thread — it says why
            // interaction stopped.
            if (updateRequired) {
                InlineBanner(
                    message = "Update the app — this version can't talk to the hub.",
                    tone = BannerTone.Warning,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            val bannerReducedMotion = rememberReducedMotion()
            val bannerAnimationMillis = if (bannerReducedMotion) 0 else BANNER_ANIMATION_MILLIS
            // The thread could not land on a tapped hit. It stays where it is and says why,
            // rather than moving somewhere arbitrary or silently doing nothing (§7b).
            (focus as? FocusRequest.Unavailable)?.let { unavailable ->
                InlineBanner(
                    message = unavailable.message,
                    tone = BannerTone.Warning,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clickable { viewModel.clearFocus() },
                )
            }

            AnimatedVisibility(
                visible = lazyPagingItems.loadState.refresh is LoadState.Error,
                enter = fadeIn(tween(bannerAnimationMillis)) + expandVertically(tween(bannerAnimationMillis)),
                exit = fadeOut(tween(bannerAnimationMillis)) + shrinkVertically(tween(bannerAnimationMillis)),
            ) {
                InlineBanner(
                    message = "Couldn't reach the hub · tap to retry",
                    tone = BannerTone.Warning,
                    icon = { tint -> RetryGlyph(tint) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clickable { lazyPagingItems.retry() },
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    // The whole thread goes inert while the app can't safely talk to the hub, the
                    // same way the composer does. Blocking here — the one place every block renders
                    // — is what makes it total: any interactive block, including kinds added later,
                    // is disabled by construction, with no per-block wiring to remember.
                    .then(if (updateRequired) Modifier.blockedWhileStale() else Modifier),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        // The unread band bleeds past this inset to the screen edges; they share
                        // one constant so the bleed undoes exactly the inset applied here.
                        .padding(horizontal = CHAT_LIST_HORIZONTAL_INSET)
                        // Clears the search-landing highlight on the first press anywhere in
                        // the thread — a scroll included, since a scroll begins with one.
                        // Observed at the Initial pass and never consumed, so the press still
                        // does whatever it was for; keyed on the highlight so this observer
                        // exists only while there is something to clear.
                        .pointerInput(highlightedServerId != null && !highlightLeaving) {
                            if (highlightedServerId == null || highlightLeaving) return@pointerInput
                            awaitPointerEventScope {
                                awaitPointerEvent(PointerEventPass.Initial)
                                highlightLeaving = true
                            }
                        },
                    // **The list is built from the bottom up, and that is what fixes the launch.**
                    //
                    // A normal LazyColumn starts at the top, so opening the chat meant scrolling
                    // to the newest message — and to *animate* there, Compose must lay out every
                    // item in between. On a fifty-message thread that is fifty layouts on the
                    // main thread, at the exact moment the splash mark is flying and the first
                    // page is arriving. It looked like the app was hanging, and what you
                    // actually saw was your own history scrolling past.
                    //
                    // Reversed, index 0 is the newest and it starts at the bottom. There is no
                    // scroll on open, so there is nothing to animate through and nothing to lay
                    // out in between. The problem is deleted rather than hidden.
                    //
                    // The cost is that every scroll derivation inverts: "the top of the thread"
                    // is now the END of the list. See `stickyDay` above, which is the one
                    // derivation here that would otherwise be backwards.
                    reverseLayout = true,
                ) {
                    // One item per message, keyed by `localId` (an unloaded slot by its position), so
                    // list position IS message position. Reading `lazyPagingItems[index]` is the
                    // access that arms Paging's prefetch — nothing else has to tell it where the
                    // reader is.
                    //
                    // Items fade in and dissolve out; none ever MOVES. `animateItem`'s three
                    // specs are taken one at a time because its defaults give all three and only
                    // two are wanted: `placementSpec = null`, so a freshly-loaded page does not
                    // visibly slide into place — that is the launch stall's symptom in a different
                    // coat, and the reverse layout removed the scroll only for placement
                    // animation to put the movement straight back.
                    items(
                        count = lazyPagingItems.itemCount,
                        key = lazyPagingItems.itemKey { it.localId },
                        contentType = lazyPagingItems.itemContentType { "message" },
                    ) { index ->
                        val message = lazyPagingItems[index]
                        if (message == null) {
                            MessagePlaceholder()
                        } else {
                            val itemModifier = Modifier.animateItem(
                                fadeInSpec = tween(MESSAGE_FADE_MILLIS, easing = LinearOutSlowInEasing),
                                placementSpec = null,
                                fadeOutSpec = tween(MESSAGE_FADE_MILLIS, easing = LinearOutSlowInEasing),
                            )
                            val decoration = decorate(message, slots, index, unreadBoundary, today, zone)
                            val runEdges = selectionRunEdges[message.localId]
                            // The indicator rides on the newest message instead of taking a list
                            // item of its own: an item here would put list position and message
                            // position out of step again, and would insert and resize at the
                            // reverse layout's anchor edge. Riding an existing, keyed item costs
                            // none of that.
                            //
                            // Gated on the message being the user's own: when the reply lands it
                            // becomes the newest message, so the indicator stops being drawn in
                            // the SAME composition that draws the reply — one layout change, with
                            // no timing to coordinate between the two. The cost is that an agent
                            // still working after sending a message shows nothing; it
                            // under-claims rather than over-claims (§7b).
                            val showThinkingUnder = isThinking &&
                                message.localId == newestLocalId &&
                                message.role == "user"
                            val thinkingFade =
                                if (rememberReducedMotion()) 0 else MESSAGE_FADE_MILLIS
                            Column(modifier = itemModifier) {
                                // The headers ride on the message they introduce, above it, so
                                // the list keeps exactly one item per message. The day header
                                // is hidden, NOT removed, while the pinned pill stands in for
                                // it: it must still take up its space, or unpinning it would
                                // grow the list by a pill's height and shove the thread down.
                                decoration.dayLabel?.let { label ->
                                    DayDivider(
                                        label = label,
                                        modifier = Modifier.alpha(
                                            if (decoration.epochDay == stickyDay) 0f else 1f,
                                        ),
                                    )
                                }
                                if (decoration.unreadHeader) UnreadDivider()
                                CompositionLocalProvider(LocalDeclaredCommands provides commands) {
                                    MessageRow(
                                        role = message.role,
                                        text = message.text,
                                        localId = message.localId,
                                        imageLoader = imageLoader,
                                        fileDownloader = fileDownloader,
                                        audioPlayback = audioPlayback,
                                        time = formatMessageTime(message.createdAt, is24Hour),
                                        source = message.source,
                                        pinned = message.serverId in activePinIds,
                                        sendState = message.uiSendState(),
                                        onRetry = { viewModel.retry(message) },
                                        onDiscardRequest = { viewModel.requestMessageDiscard(message.localId) },
                                        isSelected = message.localId in selectedIds,
                                        highlightAlpha =
                                            if (highlightedServerId != null &&
                                                message.serverId == highlightedServerId
                                            ) {
                                                highlightAlpha
                                            } else {
                                                0f
                                            },
                                        selectionActive = selectedIds.isNotEmpty(),
                                        mergeAbove = runEdges?.mergeAbove ?: false,
                                        mergeBelow = runEdges?.mergeBelow ?: false,
                                        onLongPress = { enterSelection(message.localId) },
                                        onTap = { toggleSelection(message.localId) },
                                        attachments = message.attachments,
                                        pendingAttachments = message.pendingAttachments,
                                        blocks = message.blocks,
                                        baseUrl = baseUrl,
                                        replyTo = message.replyTo,
                                        onQuoteTap = message.replyTo?.let { quote -> { viewModel.onQuoteTap(quote) } },
                                        onReplySwipe = if (selectionCanReply(listOf(message))) {
                                            { replyTo(message) }
                                        } else {
                                            null
                                        },
                                        onMediaTap = { items, startIndex ->
                                            galleryTarget = GalleryTarget(items, startIndex)
                                        },
                                        // Both null for an unsynced (serverId-less) row — a block only
                                        // ever arrives on a message the hub has already seen, so a
                                        // still-QUEUED row never has one to tap.
                                        blockTapState = message.serverId?.let { blockTaps[it] },
                                        onBlockTap = message.serverId?.let { messageId ->
                                            { actionId: String, values: JsonObject? ->
                                                viewModel.tapBlockAction(messageId, actionId, values)
                                            }
                                        },
                                    )
                                }
                                AnimatedVisibility(
                                    visible = showThinkingUnder,
                                    enter = fadeIn(tween(thinkingFade)) +
                                        expandVertically(tween(thinkingFade)),
                                    exit = fadeOut(tween(thinkingFade)) +
                                        shrinkVertically(tween(thinkingFade)),
                                ) {
                                    ThinkingIndicator(tier = thinkingTier)
                                }
                            }
                        }
                    }
                }

                // The pinned pill, floating over the thread. This sits on top of real
                // messages, and a pill that swallowed a tap meant for the text behind it
                // would be a bug nobody would think to look for. A Box with no click
                // modifier does not consume touches — nothing here may.
                stickyDay?.let { day ->
                    DayPill(
                        label = dayLabel(LocalDate.ofEpochDay(day), today),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp),
                    )
                }

                // The two states with nothing behind them: still discovering the first page, and
                // having genuinely received an empty thread. Both are quiet and centred — neither is
                // an error, so neither gets the banner below. The tell between them is
                // `append.endOfPaginationReached`, which turns true only once the mediator has
                // actually walked to the end and found nothing (an empty newest page on REFRESH,
                // then a null back-cursor on APPEND). A bare `itemCount == 0` cannot tell "empty"
                // from "not loaded yet", so it flashed "No messages yet" in the gap after REFRESH
                // finished but before the fetched page had rendered.
                when {
                    lazyPagingItems.itemCount == 0 &&
                        lazyPagingItems.loadState.refresh !is LoadState.Error &&
                        !lazyPagingItems.loadState.append.endOfPaginationReached ->
                        CircularProgressIndicator(
                            modifier = Modifier.align(Alignment.Center).size(28.dp),
                            color = colors.textSecondary,
                            strokeWidth = 2.dp,
                        )
                    lazyPagingItems.itemCount == 0 &&
                        lazyPagingItems.loadState.refresh !is LoadState.Error ->
                        Text(
                            text = "No messages yet",
                            color = colors.textSecondary,
                            fontSize = 14.sp,
                            modifier = Modifier.align(Alignment.Center),
                        )
                }

                // ------------------------------------------------------------ FAB arrival bounce
                //
                // A scale pulse when unread grows WHILE the FAB is already on screen —
                // a "something new landed" cue, distinct from `JumpToNewestOverlay`'s own pop-in
                // (its `AnimatedVisibility` scaleIn/fadeIn), which already announces the FAB's
                // first appearance. Gating on `wasJumpButtonVisible`, not just the live
                // `showJumpButton`, keeps a message that arrives on the SAME frame the FAB first
                // appears from stacking the hop on top of the pop-in.
                var previousUnreadNow by remember { mutableStateOf(unreadNow) }
                var wasJumpButtonVisible by remember { mutableStateOf(showJumpButton) }
                var bounceTrigger by remember { mutableStateOf(0) }
                LaunchedEffect(unreadNow, showJumpButton) {
                    if (unreadNow > previousUnreadNow && showJumpButton && wasJumpButtonVisible) {
                        bounceTrigger++
                    }
                    previousUnreadNow = unreadNow
                    wasJumpButtonVisible = showJumpButton
                }

                // The pulse's live scale factor (1f = rest). ONE Animatable, so a burst of arrivals
                // collapses to a single pulse rather than queueing N: calling `animateTo` again on
                // an already-running Animatable cancels the in-flight animation, and the sequence
                // below simply restarts from wherever it had reached.
                val fabPulseScale = remember { Animatable(1f) }
                val reducedMotion = rememberReducedMotion()
                LaunchedEffect(bounceTrigger) {
                    // `bounceTrigger == 0` is the initial composition, not a real trigger. Reduced
                    // motion still updates the badge count (that's data, not animation) — only the
                    // pulse itself is skipped, the same accessibility contract `rememberReducedMotion`'s
                    // other callers honour.
                    if (bounceTrigger == 0 || reducedMotion) return@LaunchedEffect
                    // A quick grow, then a springy settle back — the spring's slight overshoot is the
                    // secondary bob, so no explicit second pulse is needed.
                    fabPulseScale.animateTo(1.18f, tween(130, easing = FastOutSlowInEasing))
                    fabPulseScale.animateTo(
                        1f,
                        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                    )
                }

                // Floats at the bottom-end of the thread, above the composer. Its badge is
                // `unreadNow`: a reply landing while scrolled up bumps the same count, so the FAB
                // doubles as the new-message indicator with no extra wiring.
                //
                // Two-stage tap, gated on unread being present (else there is nothing to stage
                // through, so it goes straight to the newest — the ordinary single-stage jump).
                // Armed for the oldest-unread landing: targets the LIVE oldest unread, asked of
                // Room at tap time, not the frozen divider — that one is snapshotted at entry, so
                // once the reader has read part of the unread run it names an already-read row and
                // a tap there would land on stale ground.
                // `followBottom` off so the follow-scroll does not immediately yank back to the
                // bottom. Already armed (a second tap, or the reader scrolled back up past the
                // frozen divider — see the reset below, which anchors on it rather than on this
                // live index): go to the newest and re-arm `followBottom`, so a reply or send after
                // the jump keeps the view pinned to the bottom — the same "show me the newest"
                // intent a send has.
                val onJumpClick: () -> Unit = {
                    if (unreadNow > 0 && !fabArmedForNewest) {
                        setFollowBottom(false)
                        fabArmedForNewest = true
                        actionScope.launch {
                            val target = viewModel.oldestUnreadTarget()
                            if (target == null) {
                                // Everything was read between the badge and the tap: straight to
                                // the newest, as an unarmed tap with nothing unread would.
                                fabArmedForNewest = false
                                setFollowBottom(true)
                                listState.scrollToNewest()
                            } else {
                                listState.landOnMessage(
                                    id = target.first,
                                    startAt = target.second,
                                    slots = { lazyPagingItems.itemSnapshotList },
                                    positionOf = viewModel::positionOf,
                                    animate = true,
                                )
                            }
                        }
                    } else {
                        actionScope.launch {
                            listState.scrollToNewest()
                        }
                        setFollowBottom(true)
                        fabArmedForNewest = false
                    }
                }
                JumpToNewestOverlay(
                    visible = showJumpButton,
                    count = unreadNow,
                    onClick = onJumpClick,
                    pulseScale = fabPulseScale,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        // Bottom is trimmed under the side inset on purpose: the disc floats above
                        // the composer, so an equal 16.dp reads as a larger gap below than beside.
                        .padding(end = 16.dp, bottom = 4.dp),
                )

                // Tap-outside-to-dismiss for the slash menu, scoped to the chat/message area only
                // — the composer sits in its own `Row` below this `Box`, so it is never covered
                // and keeps every one of its own gestures (typing, caret, the ghost-text accept
                // swipe). The real popover floats in its own window above this content, so a tap
                // that actually lands on it is caught there first and never reaches this layer;
                // what lands here is, by construction, "outside" it. Last child, so it wins
                // hit-testing over the list/pill/FAB beneath it while the menu is open — present
                // only then, so it costs nothing the rest of the time.
                if (slashMenu.isOpen) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .pointerInput(Unit) {
                                detectTapGestures(onTap = { dismissSlashMenu() })
                            },
                    )
                }

                // Drawn over the thread's bottom edge — directly above the composer, which carries the
                // keyboard inset itself, so the toast is never under either. After the slash-menu
                // dismiss layer, so that layer cannot swallow taps on the action.
                ActionToastHost(
                    state = toastState,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                )
            }

            // The composer's own inset is the keyboard alone. The nav bar is handled below, as a
            // fixed-height coloured strip rather than a padding — so the only thing that animates
            // on open/close is the tray's own content height, never an inset riding along inside it.
            val reducedMotion = rememberReducedMotion()
            val trayAnimationMillis = if (reducedMotion) 0 else ATTACH_TRAY_ANIMATION_MILLIS

            // The strip's colour crossfades between the tray's own surface (open — it reads as
            // that surface continuing down to the physical edge) and the ordinary chat background
            // (closed), on the tray's own timing. A colour has no layout impact, unlike the inset
            // it replaces, so animating it here can never reintroduce the geometry the tray's own
            // transition is built to hold constant.
            val stripColor by animateColorAsState(
                targetValue = if (attachSheetOpen) {
                    MaterialTheme.colorScheme.surface
                } else {
                    MaterialTheme.colorScheme.background
                },
                animationSpec = tween(trayAnimationMillis, easing = LinearOutSlowInEasing),
                label = "navBarStripColor",
            )

            Column(modifier = Modifier.imePadding()) {
                ChatInputBar(
                    state = draftState,
                    focusRequester = composerFocusRequester,
                    onSend = {
                        viewModel.send()
                        // A send is a deliberate "show me what I just wrote", even if you had
                        // scrolled up: the follow flag goes on, and the send scrolls to the newest
                        // itself. It cannot leave that to the newest-row effect above — from deep
                        // in history the newest slot is not loaded, reads as "not yet", and
                        // nothing loads it while the reader stays there.
                        setFollowBottom(true)
                        actionScope.launch { listState.scrollToNewest() }
                        // A send that reaches the hub proves it is reachable, so clear any stale
                        // "couldn't reach the hub" refresh error at the same time.
                        lazyPagingItems.retry()
                    },
                    slashMenu = slashMenu,
                    commands = commands,
                    onSlashCommandSelected = { command ->
                        // The trailing space is what closes the menu: the state machine above treats
                        // any space as "the name is finished, an argument has started" and the next
                        // collected draft change closes it — no separate dismiss call needed here.
                        viewModel.acceptSlashCommand(command.name)
                    },
                    onSlashMenuDismissed = dismissSlashMenu,
                    onAddAttachmentsClick = onAddAttachmentsClick,
                    attachSheetOpen = attachSheetOpen,
                    documents = stagedDocuments,
                    onRemoveDocument = viewModel::removeStagedDocument,
                    captureState = when {
                        voiceLocked -> VoiceCaptureState.Locked
                        voiceGestureActive -> VoiceCaptureState.Holding
                        else -> VoiceCaptureState.Idle
                    },
                    recordingElapsedMs = voiceElapsedMs,
                    onRecordPress = onRecordPress,
                    onRecordRelease = onRecordRelease,
                    onRecordCancel = onRecordCancel,
                    onRecordLock = onRecordLock,
                    voicePaused = voicePaused,
                    voiceCaptureLive = voiceCaptureLive,
                    voiceWaveformSamples = voiceWaveformSamples,
                    onLockedDiscard = onLockedDiscard,
                    onLockedPause = onLockedPause,
                    onLockedResume = onLockedResume,
                    onLockedSend = onLockedSend,
                    linkPreview = linkPreview,
                    linkPreviewImageLoader = linkPreviewImageLoader,
                    onDismissLinkPreview = viewModel::dismissLinkPreview,
                    reply = reply,
                    replyBaseUrl = baseUrl,
                    replyImageLoader = imageLoader,
                    onCancelReply = viewModel::cancelReply,
                    onStartLive = onOpenLive,
                    liveActive = liveActive,
                    modifier = if (updateRequired) Modifier.blockedWhileStale() else Modifier,
                )

                AnimatedVisibility(
                    visible = attachSheetOpen,
                    enter = expandVertically(
                        animationSpec = tween(trayAnimationMillis, easing = LinearOutSlowInEasing),
                        expandFrom = Alignment.Top,
                    ) + fadeIn(tween(trayAnimationMillis, easing = LinearOutSlowInEasing)),
                    exit = shrinkVertically(
                        animationSpec = tween(trayAnimationMillis, easing = LinearOutSlowInEasing),
                        shrinkTowards = Alignment.Top,
                    ) + fadeOut(tween(trayAnimationMillis, easing = LinearOutSlowInEasing)),
                ) {
                    AttachSheet(
                        onDismissRequest = onDismissAttachSheet,
                        onPickPhotos = onPickPhotos,
                        onCapturePhoto = onCapturePhoto,
                        onPickFiles = onPickFiles,
                    )
                }

                // The nav bar's own footprint, painted rather than padded, so the tray's surface
                // (or the chat background) reaches the physical bottom edge instead of stopping
                // above the bar. Its height tracks only the IME inset, never `attachSheetOpen` —
                // that is what keeps it out of the tray's animation entirely. Ordinarily that is
                // exactly the nav bar's own height; once the keyboard rises far enough to already
                // cover that same strip (its own inset reaches past the nav bar's), the strip
                // collapses to zero rather than doubling the gap between the keyboard and the tray.
                val density = LocalDensity.current
                val stripHeightPx = (
                    WindowInsets.navigationBars.getBottom(density) - WindowInsets.ime.getBottom(density)
                    ).coerceAtLeast(0)
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(with(density) { stripHeightPx.toDp() })
                        .background(stripColor),
                )
            }
        }
    }

    // A sibling of `Scaffold`, not nested inside it: the viewer is full-bleed over the WHOLE
    // screen (status bar included, via its own `safeDrawing` inset handling — see
    // `FullscreenMediaViewer`), not just the Scaffold's content area under its top bar.
    galleryTarget?.let { target ->
        FullscreenMediaViewer(
            target = target,
            imageLoader = imageLoader,
            // Looked up from the live snapshot, like Save's: a video whose message left the loaded
            // window says so on its page rather than playing something no longer in the thread.
            mediaFor = { id -> messages.firstNotNullOfOrNull { message -> message.attachments.firstOrNull { it.id == id } } },
            downloader = fileDownloader,
            onDismiss = { galleryTarget = null },
            onSave = onSaveMedia,
        )
    }

    // Looked up from the live snapshot by id: if the message fell out of the loaded window while the
    // drawer was open there is nothing left to name, and the drawer simply does not draw.
    pinTargetLocalId?.let { localId ->
        val target = messages.firstOrNull { it.localId == localId }
        val targetServerId = target?.serverId
        if (target != null && targetServerId != null) {
            PinDurationDrawer(
                message = target,
                is24Hour = is24Hour,
                onPick = { duration ->
                    viewModel.pinMessage(targetServerId, duration)
                    toastState.show(duration.toastText)
                    pinTargetLocalId = null
                    exitSelection()
                },
                onDismiss = { pinTargetLocalId = null },
            )
        }
    }

    // Hoisted in the ViewModel, not remembered here (see `MediaPreviewState`'s own KDoc) — a
    // rotation recreates this whole composable, and only a ViewModel-owned value survives that to
    // reopen the same picks, page and caption rather than discarding them.
    val mediaPreview by viewModel.mediaPreview.collectAsState()
    val captionFieldState by viewModel.captionField.collectAsState()
    // The ViewModel creates and drops the two together, so this only ever waits on both for the
    // compiler's sake — there is no state in which one is up without the other.
    val previewState = mediaPreview
    val captionField = captionFieldState
    if (previewState != null && captionField != null) {
        MediaPreviewScreen(
            state = previewState,
            captionField = captionField,
            imageLoader = imageLoader,
            onIndexChange = viewModel::setMediaPreviewIndex,
            onRemoveCurrent = viewModel::removeCurrentMediaPreviewPick,
            onCaptionFocusTaken = viewModel::onCaptionFocused,
            // The same two producers the attach sheet already uses. Both come back through
            // `stage(landing = Preview)`, which adds to an open preview instead of replacing it,
            // so neither needed a path of its own for this.
            onAddPhotos = onPickPhotos,
            onCapturePhoto = onCapturePhoto,
            onEditPhoto = viewModel::openPhotoEditor,
            onTrimVideo = viewModel::openTrimEditor,
            onRequestDiscard = viewModel::requestCloseMediaPreview,
            onConfirmDiscard = viewModel::closeMediaPreview,
            onCancelDiscard = viewModel::cancelCloseMediaPreview,
            // The size pre-check runs here, before the preview closes or anything stages — a
            // refusal leaves the preview open with every pick still in it, rather than closing
            // on a send that was never going to reach the hub (§7b).
            onSend = {
                val oversized = oversizedPick(previewState.picks, ATTACHMENT_MAX_BYTES)
                if (oversized != null) {
                    Toast.makeText(
                        context,
                        "${oversized.displayName ?: if (isVideoMime(oversized.mimeType)) "This video" else "This photo"} is over the " +
                            "${formatAttachmentSize(ATTACHMENT_MAX_BYTES.toInt())} limit",
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    viewModel.sendMediaPreview()
                }
            },
        )
        // Composed after the preview, so it draws over it and its Back handler wins while open.
        val editor = previewState.editor
        val editing = editor?.let { originalPick(previewState, it.localId) }
        if (editor != null && editing != null) {
            ImageEditorScreen(
                original = editing,
                session = editor,
                imageLoader = imageLoader,
                onSelectTool = viewModel::selectPhotoEditTool,
                onRotate = viewModel::rotatePhotoEdit,
                onCrop = viewModel::setPhotoEditCrop,
                onCropAspect = viewModel::setPhotoEditCropAspect,
                onResetCrop = viewModel::resetPhotoEditCrop,
                onStroke = viewModel::addPhotoEditStroke,
                onUndoStroke = viewModel::undoPhotoEditStroke,
                onRedoStroke = viewModel::redoPhotoEditStroke,
                onPenColor = viewModel::setPhotoEditPenColor,
                onPenSize = viewModel::setPhotoEditPenSize,
                onRevert = viewModel::revertPhotoEdit,
                onCancel = viewModel::cancelPhotoEdit,
                onKeepEditing = viewModel::keepPhotoEdit,
                onDiscardEdits = viewModel::discardPhotoEdit,
                onDone = viewModel::finishPhotoEdit,
            )
        }
        val trimSession = previewState.trimEditor
        val trimming = trimSession?.let { originalPick(previewState, it.localId) }
        if (trimSession != null && trimming != null) {
            VideoTrimScreen(
                original = trimming,
                session = trimSession,
                onRange = viewModel::setTrimRange,
                onReset = viewModel::resetTrim,
                onCancel = viewModel::cancelTrim,
                onDone = viewModel::finishTrim,
            )
        }
    }

    // The failed-bubble footer's own "Discard" — held in the ViewModel (see its own KDoc) rather
    // than remembered here, for the same rotation-survives-the-confirm reason `mediaPreview`'s own
    // discard is. Reuses the app's one confirm dialog rather than new chrome: its onDismiss (a tap
    // outside, system Back) already routes to "keep", never to the delete, so no stray dismissal
    // can be read as confirming — only the explicit "Discard" button does.
    val discardTarget by viewModel.discardTarget.collectAsState()
    if (discardTarget != null) {
        ConfirmDialog(
            title = "Discard message?",
            body = "This message was never sent, and discarding it can't be recovered.",
            confirmLabel = "Discard",
            dismissLabel = "Keep",
            onConfirm = viewModel::confirmMessageDiscard,
            onDismiss = viewModel::cancelMessageDiscard,
            icon = { tint -> TrashGlyph(tint) },
        )
    }
}

/**
 * The jump-to-newest button with its show/hide animation, pulled into its own composable so
 * `AnimatedVisibility` resolves to the plain overload — inside the screen's `Column`/`Box` the
 * scoped `ColumnScope.AnimatedVisibility` shadows it and will not take a `BoxScope` `align`. The
 * caller supplies the alignment via [modifier] from its own `BoxScope`.
 *
 * [count] rides straight through to the badge with no animation of its own: it shares the FAB's
 * `AnimatedVisibility` rather than getting one, so it only ever appears and vanishes together
 * with the FAB, never mid-visibility. That is deliberate, not an omission — the count reaching
 * zero coincides with the FAB itself dismissing (at the bottom, everything is read), so there is
 * no zero state left to animate.
 *
 * [pulseScale] is the new-arrival pulse's live scale factor (1f = rest), owned and driven by
 * [ChatScreen] (it is the one place with both `unreadNow` and `showJumpButton`). Read as `.value`
 * inside the `graphicsLayer` block below rather than taken as a plain `Float` parameter, so a
 * running pulse redraws this node every frame without recomposing it.
 */
@Composable
private fun JumpToNewestOverlay(
    visible: Boolean,
    count: Int,
    onClick: () -> Unit,
    pulseScale: Animatable<Float, AnimationVector1D>,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + scaleIn(initialScale = 0.9f),
        exit = fadeOut() + scaleOut(targetScale = 0.9f),
        modifier = modifier,
    ) {
        JumpToNewestButton(
            onClick = onClick,
            count = count,
            modifier = Modifier.graphicsLayer {
                scaleX = pulseScale.value
                scaleY = pulseScale.value
            },
        )
    }
}

/** The delivery mark a row should show: only user messages carry one; Jarvis's carry none. */
private fun CachedMessage.uiSendState(): SendState? =
    if (role == "user") runCatching { SendState.valueOf(sendState) }.getOrNull() else null

/**
 * Dims the composer and swallows every touch while the app can't safely talk to the hub. Consuming
 * in the initial pass is what makes it total: the event is marked used before any child gesture —
 * send, mic, attach, or the text field's own focus tap — is offered it. The "Update the app" banner
 * above says why it went inert.
 */
private fun Modifier.blockedWhileStale(): Modifier =
    alpha(STALE_COMPOSER_ALPHA).pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    }

private const val STALE_COMPOSER_ALPHA = 0.5f

/** The search highlight's exit. Slow enough to read as a dismissal, quick enough not to lag
 * the press that asked for it. */
private const val HIGHLIGHT_FADE_MILLIS = 350

/** How long a landing waits for its target's slot to load before treating it as not held. A
 * page that never arrives (a failed read, an eviction racing the jump) must still end in one
 * re-query and a finish, never a request left standing. */
private const val LANDING_WAIT_MILLIS = 1_500L

/**
 * Compares by reference. A snapshot list's own `equals` walks every element, and a composition
 * key is compared on every recomposition; the snapshot object is replaced whenever its content
 * changes, so identity is the cheap and sufficient question.
 */
private class IdentityKey(private val ref: Any) {
    override fun equals(other: Any?) = other is IdentityKey && other.ref === ref
    override fun hashCode() = System.identityHashCode(ref)
}

/**
 * Where the jump-to-newest button snaps to before it animates, or null when the animation alone
 * is short enough. [firstVisibleIndex] is the newest-first index of the topmost row: animating
 * from thousands of rows away runs through every slot in between, so a far start is cut to
 * [NEWEST_SNAP_INDEX] first and only the last stretch is animated.
 */
internal fun newestSnapIndex(firstVisibleIndex: Int): Int? =
    if (firstVisibleIndex > NEWEST_SNAP_BEYOND) NEWEST_SNAP_INDEX else null

private const val NEWEST_SNAP_BEYOND = 30
private const val NEWEST_SNAP_INDEX = 12

/** Scrolls to the newest message, animating the last stretch only when the start is far (see [newestSnapIndex]). */
private suspend fun LazyListState.scrollToNewest() {
    newestSnapIndex(firstVisibleItemIndex)?.let { scrollToItem(it) }
    animateScrollToItem(0)
}

/**
 * Scroll to [index] and leave it near the middle of the viewport, so a landed message arrives
 * with context on both sides rather than pinned to an edge.
 *
 * `scrollToItem` puts the item's start edge at the viewport's start, which in a reverse-layout
 * list is the BOTTOM, so the default places it at the bottom edge. A negative offset moves it
 * back from that edge by the same amount. The item has to be measured before half the spare room
 * is known, hence the two steps, and a slot that is still an empty placeholder measures as the
 * placeholder, so the caller centres again once the message has loaded. A message taller than
 * half the viewport has no spare room and stays where the first step put it.
 */
private suspend fun LazyListState.scrollToItemCentered(index: Int) {
    scrollToItem(index)
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return
    val spare = (info.viewportEndOffset - info.viewportStartOffset - item.size) / 2
    if (spare > 0) scrollToItem(index, -spare)
}

/**
 * Scrolls to the message [id] at absolute list position [startAt] and confirms it is there. The
 * list's index IS the message's position, so this is a scroll, but the slot's page loads as the
 * scroll composes it and a position past the list's current end is not an answer: the wait is
 * bounded by [LANDING_WAIT_MILLIS] so a page that never loads cannot hold the landing. The first
 * scroll measured the slot while it was still an empty placeholder, of a different height than the
 * message that loads into it, so it scrolls again once the slot holds a message. A live arrival
 * between the position and the scroll pushes everything older down, so a slot holding another
 * message asks [positionOf] once more; two attempts at most.
 *
 * The target ends at the bottom edge of the viewport (reverse layout anchors a plain
 * `scrollToItem` there): the oldest unread with read history above it.
 */
private suspend fun LazyListState.landOnMessage(
    id: Int,
    startAt: Int,
    slots: () -> List<CachedMessage?>,
    positionOf: suspend (Int) -> Int?,
    animate: Boolean,
) {
    var position = startAt
    for (attempt in 1..2) {
        if (animate && attempt == 1) animateScrollToItem(position) else scrollToItem(position)
        val held = withTimeoutOrNull(LANDING_WAIT_MILLIS) {
            snapshotFlow { loadedSlot(slots(), position) }.first { it != null }
        }
        if (held != null) scrollToItem(position)
        if (held?.serverId == id || attempt == 2) break
        position = positionOf(id) ?: break
    }
}
