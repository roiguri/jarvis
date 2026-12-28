package com.jarvis.app.ui.apps.collections

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jarvis.app.JarvisApplication
import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.data.apps.CollectionLayout
import com.jarvis.app.data.apps.CollectionSummaryDto
import com.jarvis.app.data.attachments.AttachmentSaveOutcome
import com.jarvis.app.data.model.Attachment
import com.jarvis.app.ui.apps.AppHeader
import com.jarvis.app.ui.apps.AppNotice
import com.jarvis.app.ui.apps.AppScreenArgs
import com.jarvis.app.ui.apps.AppStateNotice
import com.jarvis.app.ui.chat.attachments.FullscreenMediaViewer
import com.jarvis.app.ui.chat.attachments.GalleryItem
import com.jarvis.app.ui.chat.attachments.GalleryTarget
import com.jarvis.app.ui.chat.attachments.GalleryTargetSaver
import com.jarvis.app.ui.chat.attachments.attachmentUrl
import com.jarvis.app.ui.chat.attachments.coilCacheReader
import com.jarvis.app.ui.components.ActionToastHost
import com.jarvis.app.ui.components.ScreenNotice
import com.jarvis.app.ui.components.ToastAction
import com.jarvis.app.ui.components.dashedBorder
import com.jarvis.app.ui.components.rememberActionToastState
import com.jarvis.app.ui.shortcuts.AppPinShortcutButton
import com.jarvis.app.ui.shortcuts.CollectionShortcutSheet
import com.jarvis.app.ui.shortcuts.MiniAppPinShortcutButton
import com.jarvis.app.ui.theme.LocalJarvisColors
import kotlinx.coroutines.launch

private val CONTENT_PADDING = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 26.dp)
private val ROW_GAP = 9.dp
internal val CARD_RADIUS = 18.dp
private val ROW_SHAPE = RoundedCornerShape(CARD_RADIUS)
private val TOGGLE_SHAPE = RoundedCornerShape(16.dp)

/**
 * The collections app: its home list, and one collection opened from it.
 *
 * The opened collection is the screen's own state rather than a destination — see the app's
 * ViewModel — so back walks out of it before it leaves the app.
 */
@Composable
fun CollectionsApp(args: AppScreenArgs) {
    val container = (LocalContext.current.applicationContext as JarvisApplication).container
    val vm: CollectionsViewModel = viewModel(
        key = "collections:${args.ns}",
        factory = CollectionsViewModel.factory(
            container.sessionRepository,
            container.appQueryClient,
            args.ns,
        ),
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val open by vm.open.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val lingering by vm.lingering.collectAsStateWithLifecycle()
    val adding by vm.adding.collectAsStateWithLifecycle()
    val deleting by vm.deleting.collectAsStateWithLifecycle()
    val gone by vm.gone.collectAsStateWithLifecycle()
    val refreshingHome by vm.refreshingHome.collectAsStateWithLifecycle()
    val refreshingCollection by vm.refreshingCollection.collectAsStateWithLifecycle()
    val resolvedFiles by vm.resolvedFiles.collectAsStateWithLifecycle()
    val baseUrl by vm.baseUrl.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val imageLoader = container.attachmentImageLoader
    val fileDownloader = container.attachmentFileDownloader
    val audioPlayback = container.audioPlaybackController
    val attachmentSaver = container.attachmentSaver
    val coilCache = remember(imageLoader) { coilCacheReader { imageLoader.diskCache } }

    var galleryTarget by rememberSaveable(stateSaver = GalleryTargetSaver) { mutableStateOf(null) }
    val resolvedAttachmentsById = remember(resolvedFiles) {
        resolvedFiles.values.mapNotNull { (it as? FileResolution.Ready)?.attachment }.associateBy { it.id }
    }

    // One toast at a time, for writes and background refresh errors. It is drawn on the page, or
    // inside the item sheet while that is open, since the sheet is a window above the page.
    val toast = rememberActionToastState()

    val openMediaForItem: (CollectionItemDto, String) -> Unit = { item, tappedFileId ->
        val schema = ((open?.state as? CollectionUiState.Loaded)?.detail)?.collection?.schema
        if (schema != null) {
            val visualFiles = schema.fields.mapNotNull { field ->
                (decodeFieldValue(field.type, item.fields[field.name]) as? FieldValue.File)
                    ?.takeIf { it.isVisualMedia }
            }
            scope.launch {
                val resolved = visualFiles.mapNotNull { f ->
                    val att = vm.resolveFileNow(f.id) ?: return@mapNotNull null
                    Triple(f.id, att, f.isVideo)
                }
                val urlBase = vm.baseUrl.value
                if (resolved.isNotEmpty() && urlBase != null) {
                    val items = resolved.map { (_, att, isVid) ->
                        GalleryItem(
                            attachmentId = att.id,
                            url = attachmentUrl(urlBase, att.id),
                            isVideo = isVid || att.mimeType.startsWith("video/", ignoreCase = true),
                        )
                    }
                    val startIndex = resolved.indexOfFirst { it.first == tappedFileId }.coerceAtLeast(0)
                    galleryTarget = GalleryTarget(items = items, startIndex = startIndex)
                } else {
                    toast.show("Couldn't open file", isError = true)
                }
            }
        }
    }

    val onSaveMedia: suspend (GalleryItem, (Float?) -> Unit) -> AttachmentSaveOutcome? = { item, onProgress ->
        val attachment = resolvedAttachmentsById[item.attachmentId]
        val noun = if (item.isVideo) "video" else "image"
        if (attachment == null) {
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
            val msg = when (outcome) {
                AttachmentSaveOutcome.Saved -> "Saved $noun to gallery"
                AttachmentSaveOutcome.FetchFailed, AttachmentSaveOutcome.WriteFailed -> "Couldn't save $noun"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            outcome
        }
    }
    // The item whose Undo the toast on screen carries, so the button can be taken down the moment
    // it could not act: when that item has another write in flight, and when the collection it
    // belongs to is left. Kept separate from [refreshErrorTarget] so Retry toasts are never
    // dismissed by the undo guard.
    var undoItem by remember { mutableStateOf<Int?>(null) }
    var refreshErrorTarget by remember { mutableStateOf<CollectionsRefreshTarget?>(null) }
    val writing by vm.writing.collectAsStateWithLifecycle()
    // Keyed on the toast too, so a toast that arrives later is checked the moment it does.
    LaunchedEffect(open == null, writing, deleting, gone, toast.current?.id, refreshErrorTarget) {
        val shown = toast.current
        if (shown == null) {
            undoItem = null
            refreshErrorTarget = null
            return@LaunchedEffect
        }
        val item = undoItem
        if (item != null && shown.action != null && !undoCanAct(item, writing, collectionOpen = open != null, deleting = deleting, gone = gone)) {
            toast.dismiss(shown.id)
            undoItem = null
        } else if (
            (refreshErrorTarget == CollectionsRefreshTarget.COLLECTION && open == null) ||
            (refreshErrorTarget == CollectionsRefreshTarget.HOME && open != null)
        ) {
            toast.dismiss(shown.id)
            refreshErrorTarget = null
        }
    }
    LaunchedEffect(vm) {
        launch {
            vm.messages.collect { message ->
                refreshErrorTarget = null
                undoItem = message.undo?.itemId
                toast.show(
                    message.text,
                    message.undo?.let { undo -> ToastAction("Undo") { vm.undo(undo) } },
                )
            }
        }
        launch {
            vm.errors.collect {
                undoItem = null
                refreshErrorTarget = null
                toast.show(it, isError = true)
            }
        }
        launch {
            vm.refreshErrors.collect { err ->
                undoItem = null
                refreshErrorTarget = err.target
                toast.show(
                    message = err.message,
                    action = ToastAction("Retry") {
                        refreshErrorTarget = null
                        if (err.target == CollectionsRefreshTarget.HOME) {
                            vm.retry()
                        } else {
                            vm.retryCollection()
                        }
                    },
                )
            }
        }
    }

    // Survives rotation because it is where you were reading, not what was loaded.
    var showArchived by rememberSaveable { mutableStateOf(false) }

    // Which collection is open is the model's, so the platform no longer restores it for us:
    // saved here and replayed, which is the whole cost of opening it in place.
    var savedId by rememberSaveable { mutableIntStateOf(NONE) }
    var savedItemId by rememberSaveable { mutableIntStateOf(NONE) }
    var deepLinkConsumed by rememberSaveable { mutableStateOf(false) }
    var showPinSheet by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (savedId != NONE) {
            vm.restore(savedId, savedItemId.takeIf { it != NONE })
        } else if (!deepLinkConsumed) {
            val targetId = args.path.toIntOrNull()?.takeIf { it >= 0 }
            if (targetId != null) {
                deepLinkConsumed = true
                vm.restore(targetId, itemId = null)
            }
        }
    }
    LaunchedEffect(open?.id) {
        savedId = open?.id ?: NONE
        if (open == null) showPinSheet = false
    }
    LaunchedEffect(open?.itemId) { savedItemId = open?.itemId ?: NONE }

    // Inside a collection, back walks out one level — the sheet, then the collection — instead
    // of leaving the app.
    BackHandler(enabled = open != null) { vm.back() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        // The bar consumes the top inset itself — see [AppHeader].
        topBar = {
            val current = open
            if (current == null) {
                AppHeader(
                    icon = args.icon,
                    name = args.name,
                    // The tagline until there are counts to give; the slot is always drawn, so
                    // the title above it does not move when the answer lands.
                    subtitle = (state as? CollectionsUiState.Loaded)?.let { homeSubtitle(it.home.live) }
                        ?: args.tagline,
                    onBack = args.onBack,
                    unreadCount = args.unreadCount,
                    refreshing = refreshingHome,
                    trailing = {
                        MiniAppPinShortcutButton(ns = args.ns, label = args.name, iconRes = args.icon)
                    },
                )
            } else {
                val detail = (current.state as? CollectionUiState.Loaded)?.detail
                // The same items the rows and tabs are drawn from, deleted ones left out.
                val loaded = detail?.let { headerWithout(it, gone) }
                AppHeader(
                    icon = args.icon,
                    name = loaded?.name ?: current.name.ifEmpty { args.name },
                    subtitle = loaded?.let { collectionSubtitle(it) }.orEmpty(),
                    onBack = { vm.back() },
                    unreadCount = args.unreadCount,
                    refreshing = refreshingCollection,
                    trailing = {
                        if (current.state !is CollectionUiState.Gone) {
                            AppPinShortcutButton(onClick = { showPinSheet = true })
                        }
                    },
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                ),
        ) {
            val current = open
            if (current != null) {
                val layoutFlow = remember(current.id) { container.collectionLayoutStore.layoutFlow(current.id) }
                val layout by layoutFlow.collectAsStateWithLifecycle(initialValue = CollectionLayout.LIST)
                CollectionBody(
                    open = current,
                    onRetry = vm::retryCollection,
                    onBackToHome = { vm.closeCollection() },
                    onOpenItem = vm::openItem,
                    onCloseItem = vm::closeItem,
                    onPickSection = vm::pickSection,
                    onToggleTag = vm::toggleTag,
                    onClearTags = vm::clearTags,
                    onClearFilters = vm::clearFilters,
                    pending = pending,
                    lingering = lingering,
                    toast = toast,
                    onToggleItem = vm::toggleItem,
                    onSetStatus = vm::setStatus,
                    adding = adding,
                    added = vm.added,
                    onAddItem = vm::addItem,
                    writing = writing,
                    deleting = deleting,
                    gone = gone,
                    onAskDelete = vm::askDelete,
                    onKeepItem = vm::keepItem,
                    onConfirmDelete = vm::confirmDelete,
                    layout = layout,
                    onSelectLayout = { picked ->
                        scope.launch { container.collectionLayoutStore.setLayout(current.id, picked) }
                    },
                    resolvedFiles = resolvedFiles,
                    baseUrl = baseUrl,
                    imageLoader = imageLoader,
                    downloader = fileDownloader,
                    audioPlayback = audioPlayback,
                    onRequestFile = { fileId, force -> vm.ensureFileResolved(fileId, force) },
                    onOpenMedia = openMediaForItem,
                )
            } else {
                when (val home = state) {
                    CollectionsUiState.Loading -> CollectionsNotice(AppNotice.Loading, vm::retry)
                    CollectionsUiState.TimedOut -> CollectionsNotice(AppNotice.TimedOut, vm::retry)
                    is CollectionsUiState.Failed ->
                        CollectionsNotice(AppNotice.Failed(home.message), vm::retry)

                    is CollectionsUiState.Loaded -> {
                        if (home.home.isEmpty) {
                            // Loaded and truly empty — the one place "no collections" is said,
                            // and only because the agent answered with none. No retry: there is
                            // nothing to go wrong, and asking Jarvis in chat is how to start one.
                            ScreenNotice(
                                title = "No collections yet",
                                body = "Ask Jarvis in chat to start one.",
                                onRetry = null,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            CollectionsList(
                                home = home.home,
                                showArchived = showArchived,
                                onToggleArchived = { showArchived = !showArchived },
                                onOpen = { vm.openCollection(it.collectionId, it.name) },
                            )
                        }
                    }
                }
            }
            // Last, so it draws over the list. A loaded collection hosts its own, above its add bar,
            // and the item sheet its own inside its window, so this one serves the rest.
            if (current?.itemId == null && current?.state !is CollectionUiState.Loaded) {
                ActionToastHost(toast, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
            }
        }
    }

    galleryTarget?.let { target ->
        FullscreenMediaViewer(
            target = target,
            imageLoader = imageLoader,
            mediaFor = { id -> resolvedAttachmentsById[id] },
            downloader = fileDownloader,
            onDismiss = { galleryTarget = null },
            onSave = onSaveMedia,
        )
    }

    if (showPinSheet) {
        val current = open
        if (current != null) {
            val detail = (current.state as? CollectionUiState.Loaded)?.detail
            val pinName = detail?.collection?.name?.takeIf { it.isNotBlank() }
                ?: current.name.ifEmpty { args.name }
            CollectionShortcutSheet(
                collectionId = current.id,
                collectionName = pinName,
                onDismiss = { showPinSheet = false },
            )
        }
    }
}

private const val NONE = -1

@Composable
private fun CollectionsNotice(notice: AppNotice, onRetry: () -> Unit) {
    AppStateNotice(
        notice = notice,
        app = "collections",
        stillThere = "Your collections are still there.",
        onRetry = onRetry,
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun CollectionsList(
    home: CollectionsHome,
    showArchived: Boolean,
    onToggleArchived: () -> Unit,
    onOpen: (CollectionSummaryDto) -> Unit,
) {
    val colors = LocalJarvisColors.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = CONTENT_PADDING,
        verticalArrangement = Arrangement.spacedBy(ROW_GAP),
    ) {
        items(home.live, key = { "live:${it.collectionId}" }) { collection ->
            CollectionRow(collection, archived = false, onClick = { onOpen(collection) })
        }

        if (home.live.isEmpty()) {
            // Only reachable with archived collections behind the toggle: saying nothing would
            // leave an empty page, and saying "no collections" would be untrue.
            item(key = "live-empty") {
                Text(
                    text = "No active collections.",
                    fontSize = 13.sp,
                    color = colors.textTertiary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    textAlign = TextAlign.Center,
                )
            }
        }

        if (home.archived.isNotEmpty()) {
            item(key = "archived-toggle") {
                ArchivedToggle(
                    label = if (showArchived) "Hide archived" else "Show archived · ${home.archived.size}",
                    onClick = onToggleArchived,
                    modifier = Modifier.padding(top = 7.dp),
                )
            }
            if (showArchived) {
                item(key = "archived-head") {
                    Text(
                        text = "Archived · read-only".uppercase(),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp,
                        color = colors.textTertiary,
                        modifier = Modifier.padding(start = 4.dp, top = 11.dp),
                    )
                }
                items(home.archived, key = { "archived:${it.collectionId}" }) { collection ->
                    CollectionRow(collection, archived = true, onClick = { onOpen(collection) })
                }
            }
        }
    }
}

/**
 * One collection: its name, when it last changed, and how much is in it.
 *
 * An archived one is drawn muted with a dashed edge — read-only is a state of the
 * collection, and the dash is what says "not like the live ones" without a label per row. Both
 * open the collection; an archived one just opens read-only.
 *
 * The whole card is the touch target and it clears 48 dp on its own content, so there is no
 * smaller shape to put an invisible box around and the ripple sits on the clipped card.
 */
@Composable
private fun CollectionRow(collection: CollectionSummaryDto, archived: Boolean, onClick: () -> Unit) {
    val colors = LocalJarvisColors.current
    val updated = updatedText(collection)
    // The same signal [countText] words the count by, so the text and its styling cannot disagree.
    val hasOpen = collection.openCount != null
    val shaped = Modifier
        .fillMaxWidth()
        .clip(ROW_SHAPE)
    val styled = if (archived) {
        shaped
            .background(colors.chipBackground)
            .dashedBorder(colors.borderGhost, 1.dp, CARD_RADIUS)
    } else {
        shaped
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderCard, ROW_SHAPE)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = styled
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(start = 15.dp, top = 13.dp, end = 10.dp, bottom = 13.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = collection.name,
                // Hebrew and Latin names sit in the same list, so each lays out by its own
                // first strong character rather than by the device's locale.
                style = TextStyle(textDirection = TextDirection.Content),
                fontSize = 15.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.25).sp,
                color = if (archived) colors.textSecondary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            if (updated.isNotEmpty()) {
                Text(
                    text = updated,
                    fontSize = 12.5.sp,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Text(
            text = countText(collection),
            fontSize = if (hasOpen) 13.sp else 12.5.sp,
            fontWeight = if (hasOpen) FontWeight.ExtraBold else FontWeight.SemiBold,
            color = when {
                !hasOpen -> colors.textTertiary
                archived -> colors.textSecondary
                else -> MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            modifier = Modifier.padding(start = 12.dp),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            // Decorative: the whole card is the control and its name says where it goes.
            contentDescription = null,
            tint = colors.textQuaternary,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * The whole bar is the touch target and it clears 48 dp on its own, so nothing needs an
 * invisible box around a smaller shape — the ripple sits on the clipped bar itself.
 */
@Composable
private fun ArchivedToggle(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(TOGGLE_SHAPE)
            .border(1.dp, colors.borderField, TOGGLE_SHAPE)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.ExtraBold,
            color = colors.textSecondary,
        )
    }
}
