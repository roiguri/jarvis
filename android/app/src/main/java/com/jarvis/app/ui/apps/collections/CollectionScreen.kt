package com.jarvis.app.ui.apps.collections

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import com.jarvis.app.data.apps.CollectionDetailDto
import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.data.apps.CollectionLayout
import com.jarvis.app.data.audio.AudioPlaybackController
import com.jarvis.app.data.network.AttachmentFileDownloader
import com.jarvis.app.ui.apps.AppChipStrip
import com.jarvis.app.ui.apps.AppFilterChip
import com.jarvis.app.ui.apps.AppNotice
import com.jarvis.app.ui.apps.AppStateNotice
import com.jarvis.app.ui.apps.CompactPill
import com.jarvis.app.ui.components.ActionToastHost
import com.jarvis.app.ui.components.ActionToastState
import com.jarvis.app.ui.components.ScreenNotice
import com.jarvis.app.ui.components.SegmentedSwitch
import com.jarvis.app.ui.theme.LocalJarvisColors
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

private val CONTENT_PADDING = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 26.dp)
private const val TAB_OPEN = 0
private const val TAB_CLOSED = 1
private val CHIP_ELEVATION = 4.dp

/** How long a just-added row stays highlighted. */
private const val FLASH_MILLIS = 1_600L

/**
 * What one opened collection draws under its header — the wait, the failures, or the rows.
 *
 * Waiting, silence and failure take the whole area, as they do on home: there is no list yet
 * for a banner or a tab strip to sit above.
 */
@Composable
fun CollectionBody(
    open: OpenCollection,
    onRetry: () -> Unit,
    onBackToHome: () -> Unit,
    onOpenItem: (Int) -> Unit,
    onCloseItem: () -> Unit,
    onPickSection: (String?) -> Unit,
    onToggleTag: (String) -> Unit,
    onClearTags: () -> Unit,
    onClearFilters: () -> Unit,
    pending: Map<Int, String>,
    lingering: Map<Int, Boolean>,
    toast: ActionToastState,
    onToggleItem: (Int) -> Unit,
    onSetStatus: (Int, String) -> Unit,
    adding: Boolean,
    added: Flow<AddedItem>,
    onAddItem: (title: String, section: String?) -> Unit,
    writing: Set<Int>,
    deleting: Set<Int>,
    gone: Set<Int>,
    onAskDelete: () -> Unit,
    onKeepItem: () -> Unit,
    onConfirmDelete: () -> Unit,
    layout: CollectionLayout = CollectionLayout.LIST,
    onSelectLayout: (CollectionLayout) -> Unit = {},
    resolvedFiles: Map<String, FileResolution> = emptyMap(),
    baseUrl: String? = null,
    imageLoader: ImageLoader? = null,
    downloader: AttachmentFileDownloader? = null,
    audioPlayback: AudioPlaybackController? = null,
    onRequestFile: (String, Boolean) -> Unit = { _, _ -> },
    onOpenMedia: (CollectionItemDto, String) -> Unit = { _, _ -> },
) {
    when (val state = open.state) {
        CollectionUiState.Loading -> CollectionNotice(AppNotice.Loading, onRetry)
        CollectionUiState.TimedOut -> CollectionNotice(AppNotice.TimedOut, onRetry)
        is CollectionUiState.Failed -> CollectionNotice(AppNotice.Failed(state.message), onRetry)
        CollectionUiState.Gone -> CollectionGone(onBackToHome)
        is CollectionUiState.Loaded -> CollectionRows(
            id = open.id,
            answer = state.detail,
            itemId = open.itemId,
            filters = open.filters,
            onOpenItem = onOpenItem,
            onCloseItem = onCloseItem,
            onPickSection = onPickSection,
            onToggleTag = onToggleTag,
            onClearTags = onClearTags,
            onClearFilters = onClearFilters,
            pending = pending,
            lingering = lingering,
            toast = toast,
            onToggleItem = onToggleItem,
            onSetStatus = onSetStatus,
            collectionName = open.name,
            adding = adding,
            added = added,
            onAddItem = onAddItem,
            confirmingDelete = open.confirmingDelete,
            writing = writing,
            deleting = deleting,
            gone = gone,
            onAskDelete = onAskDelete,
            onKeepItem = onKeepItem,
            onConfirmDelete = onConfirmDelete,
            layout = layout,
            onSelectLayout = onSelectLayout,
            resolvedFiles = resolvedFiles,
            baseUrl = baseUrl,
            imageLoader = imageLoader,
            downloader = downloader,
            audioPlayback = audioPlayback,
            onRequestFile = onRequestFile,
            onOpenMedia = onOpenMedia,
        )
    }
}

@Composable
private fun CollectionNotice(notice: AppNotice, onRetry: () -> Unit) {
    AppStateNotice(
        notice = notice,
        app = "collections",
        stillThere = "Your collection is still there.",
        onRetry = onRetry,
        modifier = Modifier.fillMaxSize(),
    )
}

/**
 * Deleted from chat while the list that opened it was on screen. Said plainly rather than as a
 * failure, since asking again can never help, and the way out is the one thing worth offering.
 */
@Composable
private fun CollectionGone(onBackToHome: () -> Unit) {
    val colors = LocalJarvisColors.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize(),
    ) {
        ScreenNotice(
            title = "This collection is gone",
            body = "It may have been deleted in chat.",
            onRetry = null,
        )
        CompactPill(
            text = "‹ All collections",
            onClick = onBackToHome,
            colors = colors,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CollectionRows(
    id: Int,
    answer: CollectionDetailDto,
    itemId: Int?,
    filters: CollectionFilters,
    onOpenItem: (Int) -> Unit,
    onCloseItem: () -> Unit,
    onPickSection: (String?) -> Unit,
    onToggleTag: (String) -> Unit,
    onClearTags: () -> Unit,
    onClearFilters: () -> Unit,
    pending: Map<Int, String>,
    lingering: Map<Int, Boolean>,
    toast: ActionToastState,
    onToggleItem: (Int) -> Unit,
    onSetStatus: (Int, String) -> Unit,
    collectionName: String,
    adding: Boolean,
    added: Flow<AddedItem>,
    onAddItem: (title: String, section: String?) -> Unit,
    confirmingDelete: Boolean,
    writing: Set<Int>,
    deleting: Set<Int>,
    gone: Set<Int>,
    onAskDelete: () -> Unit,
    onKeepItem: () -> Unit,
    onConfirmDelete: () -> Unit,
    layout: CollectionLayout,
    onSelectLayout: (CollectionLayout) -> Unit,
    resolvedFiles: Map<String, FileResolution>,
    baseUrl: String?,
    imageLoader: ImageLoader?,
    downloader: AttachmentFileDownloader?,
    audioPlayback: AudioPlaybackController?,
    onRequestFile: (String, Boolean) -> Unit,
    onOpenMedia: (CollectionItemDto, String) -> Unit,
) {
    val colors = LocalJarvisColors.current
    // What the agent has deleted is left out until a fresh answer says so itself: a landed delete
    // whose re-read failed must not leave the item standing.
    val detail = remember(answer, gone) {
        if (gone.isEmpty()) answer else answer.copy(items = answer.items.filter { it.itemId !in gone })
    }
    // Where you are reading, not what was loaded, so they survive rotation. Keyed to the
    // collection, like the filters the model holds.
    var tabIndex by rememberSaveable(id) { mutableIntStateOf(TAB_OPEN) }
    var showTags by rememberSaveable(id) { mutableStateOf(false) }
    var showDisplayOptions by rememberSaveable(id) { mutableStateOf(false) }

    val content = remember(detail, tabIndex, filters, lingering) {
        buildContent(
            detail,
            if (tabIndex == TAB_CLOSED) CollectionTab.Closed else CollectionTab.Open,
            filters,
            lingering,
        )
    }
    val chosenTags = remember(filters) { filters.tags.toSet() }
    val today = remember { LocalDate.now() }
    val schema = detail.collection.schema
    val twoState = isTwoState(schema.status)
    val checkMode = checkboxMode(schema.status, detail.collection.archived)
    // Closed as the screen should draw it: a write still on its way shows as already done, over
    // an answer that has not changed, so it needs no undoing if the write fails.
    val closedShown = { item: CollectionItemDto ->
        pending[item.itemId]?.let { it in schema.status?.closed.orEmpty() } ?: (item.closed == true)
    }

    val archived = detail.collection.archived
    val draft = rememberTextFieldState()
    // The reader's own section choice for the next add. Null until they make one, so that the
    // section the list is filtered to can stand in as the default.
    var addSection by rememberSaveable(id) { mutableStateOf<String?>(null) }
    val sections = remember(detail) { addableSections(detail) }
    val draftBlank = draft.text.isBlank()
    // A manual choice belongs to the draft it was made for: once the text is blank — cleared, or
    // sent — it is forgotten, and the default applies to whatever is typed next.
    LaunchedEffect(draftBlank) { if (draftBlank) addSection = null }
    val resolvedSection = resolveAddSection(sections, if (draftBlank) null else addSection, filters.section)
    val listState = rememberLazyListState()

    // How tall the add bar and its picker are, in px, for the scroll that brings a new row clear of them.
    var bottomChromePx by remember { mutableIntStateOf(0) }

    // The item just added: flashed for a moment and scrolled into view. The scroll waits until
    // the item is in the list the screen is drawing, which is after the re-read and the tab and
    // filter changes below have landed.
    var flashId by remember { mutableStateOf<Int?>(null) }
    val flash = remember { FlashTarget() }
    LaunchedEffect(added) {
        added.collect { event ->
            // An add that landed while another collection was being read is that one's, not this.
            if (!addedAppliesTo(event, id)) return@collect
            draft.clearText()
            // Nothing to switch to or find when the list could not be re-read after the add.
            if (event.listRefreshed) {
                tabIndex = TAB_OPEN
                flashId = event.itemId
            }
        }
    }
    LaunchedEffect(flashId) {
        if (flashId != null) {
            delay(FLASH_MILLIS)
            flashId = null
        }
    }
    var scrolledTo by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(flashId, content.groups) {
        val target = flashId ?: return@LaunchedEffect
        if (scrolledTo == target) return@LaunchedEffect
        val group = content.groups.indexOfFirst { g -> g.items.any { it.itemId == target } }
        if (group < 0) return@LaunchedEffect
        scrolledTo = target
        listState.animateScrollToItem(group)
        // The rect reaches past the row by the height of the floating controls, so the row ends up
        // above them and not just inside the list's own bounds, which run under them.
        flash.requester.bringIntoView(Rect(0f, 0f, 1f, flash.rowHeightPx + bottomChromePx.toFloat()))
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (archived) ArchivedBanner()

            val hasFiles = remember(schema) { schemaHasFileFields(schema) }
            if (content.openLabel != null || content.tagsLabel != null || hasFiles) {
                val hasSwitch = content.openLabel != null && content.closedLabel != null
                // A flowing row rather than a plain one: when the switch is wide (long tab names,
                // a large font) the pills drop to a line of their own at full width, instead of being
                // squeezed into what the switch left and wrapping their labels.
                FlowRow(
                    horizontalArrangement = if (hasSwitch) Arrangement.SpaceBetween else Arrangement.End,
                    itemVerticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp),
                ) {
                    if (content.openLabel != null && content.closedLabel != null) {
                        // SegmentedSwitch's touch target overhangs its drawn track, so it needs room
                        // above and below and no clipping parent — see the component's own note.
                        SegmentedSwitch(
                            options = listOf(content.openLabel, content.closedLabel),
                            selectedIndex = if (content.tab == CollectionTab.Closed) TAB_CLOSED else TAB_OPEN,
                            // The filters stay put: they were chosen on purpose, and a tab with
                            // nothing matching says so rather than quietly dropping them.
                            onSelect = { tabIndex = it },
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        content.tagsLabel?.let { label ->
                            CompactPill(
                                text = label,
                                onClick = { showTags = true },
                                colors = colors,
                                contentColor = if (chosenTags.isEmpty()) {
                                    colors.textSecondary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                            )
                        }
                        if (hasFiles) {
                            CompactPill(
                                text = if (layout == CollectionLayout.CARDS) "Cards" else "List",
                                trailingText = " ▾",
                                onClick = { showDisplayOptions = true },
                                colors = colors,
                                contentColor = colors.textSecondary,
                            )
                        }
                    }
                }
            }
            if (content.sectionFilters.isNotEmpty()) {
                AppChipStrip(
                    items = content.sectionFilters,
                    selectedIndex = content.sectionFilters.indexOfFirst { it.selected },
                    gap = 6.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp),
                ) { filter, _, _ ->
                    AppFilterChip(
                        label = filter.label,
                        selected = filter.selected,
                        onClick = { onPickSection(filter.key) },
                    )
                }
            }

            // The list fills the area and scrolls behind the add bar and its picker, which float over
            // it with nothing reserved around them. They are measured first and the list is composed
            // with their exact height as its bottom padding, in the same pass — so a picker that
            // appears never leaves the last row a frame short — and a soft fade lets the list dissolve
            // under them instead of being cut.
            FloatingBottom(
                modifier = Modifier.weight(1f),
                floating = {
                    if (showAddBar(detail)) {
                        Column(
                            modifier = Modifier
                                .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 10.dp),
                        ) {
                            if (showAddSectionPicker(sections, draftBlank)) {
                                AddSectionPicker(
                                    choices = addSectionChoices(sections, resolvedSection),
                                    onPick = { addSection = it ?: NO_SECTION_KEY },
                                )
                            }
                            AddItemBar(
                                state = draft,
                                collectionName = detail.collection.name.ifEmpty { collectionName },
                                adding = adding,
                                onAdd = { onAddItem(draft.text.toString(), resolvedSection) },
                            )
                        }
                    }
                },
            ) { floatingHeight ->
                Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = CONTENT_PADDING.calculateLeftPadding(LayoutDirection.Ltr),
                            end = CONTENT_PADDING.calculateRightPadding(LayoutDirection.Ltr),
                            top = CONTENT_PADDING.calculateTopPadding(),
                            bottom = CONTENT_PADDING.calculateBottomPadding() + floatingHeight,
                        ),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        items(content.groups, key = { group -> "${group.heading}:${group.items.first().itemId}" }) { group ->
                            Column {
                                group.heading?.let { GroupHeading(it, group.items.size) }
                                val mutedOf = { item: CollectionItemDto ->
                                    closedShown(item) && (twoState || content.tab == CollectionTab.Closed)
                                }
                                val struckOf = { item: CollectionItemDto -> closedShown(item) && twoState }
                                val checkOf = { item: CollectionItemDto ->
                                    if (checkMode == CheckboxMode.None) {
                                        null
                                    } else {
                                        RowCheck(
                                            checked = closedShown(item),
                                            enabled = checkMode == CheckboxMode.Enabled,
                                            onToggle = { onToggleItem(item.itemId) },
                                        )
                                    }
                                }
                                if (hasFiles && layout == CollectionLayout.CARDS && imageLoader != null) {
                                    GroupVisualCards(
                                        items = group.items,
                                        extrasOf = { rowExtras(schema, it, today, chosenTags) },
                                        mutedOf = mutedOf,
                                        struckOf = struckOf,
                                        checkOf = checkOf,
                                        dimmedOf = { it.itemId in lingering },
                                        flashedId = flashId,
                                        flash = flash,
                                        onOpen = { onOpenItem(it.itemId) },
                                        resolvedFiles = resolvedFiles,
                                        baseUrl = baseUrl,
                                        imageLoader = imageLoader,
                                        onRequestFile = onRequestFile,
                                        onOpenMedia = onOpenMedia,
                                    )
                                } else {
                                    GroupCard(
                                        items = group.items,
                                        extrasOf = { rowExtras(schema, it, today, chosenTags) },
                                        mutedOf = mutedOf,
                                        struckOf = struckOf,
                                        checkOf = checkOf,
                                        dimmedOf = { it.itemId in lingering },
                                        flashedId = flashId,
                                        flash = flash,
                                        onOpen = { onOpenItem(it.itemId) },
                                        hasFileColumn = hasFiles,
                                        resolvedFiles = resolvedFiles,
                                        baseUrl = baseUrl,
                                        imageLoader = imageLoader,
                                        onRequestFile = onRequestFile,
                                        onOpenMedia = onOpenMedia,
                                    )
                                }
                            }
                        }
                        content.emptyText?.let { text ->
                            item(key = "empty") {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 26.dp),
                                ) {
                                    Text(
                                        text = text,
                                        fontSize = 13.5.sp,
                                        lineHeight = 20.sp,
                                        color = colors.textTertiary,
                                        textAlign = TextAlign.Center,
                                    )
                                    // The way out of a filter that emptied the list: all of them at once.
                                    if (content.hasActiveFilters) {
                                        CompactPill(text = "Clear filters", onClick = onClearFilters, colors = colors)
                                    }
                                }
                            }
                        }
                    }

                    FloatFade(floatingHeight)
                    val chromePx = with(LocalDensity.current) { floatingHeight.roundToPx() }
                    SideEffect { bottomChromePx = chromePx }
                    if (itemId == null) {
                        ActionToastHost(
                            toast,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = floatingHeight + 8.dp),
                        )
                    }
                    KeepEndClear(listState, floatingHeight)
                }
            }
        }
    }

    if (showTags && content.tagsLabel != null) {
        CollectionTagSheet(
            options = content.tagOptions,
            onToggle = onToggleTag,
            onClear = onClearTags,
            onDismiss = { showTags = false },
        )
    }

    if (showDisplayOptions && schemaHasFileFields(schema)) {
        CollectionDisplayOptionsSheet(
            collectionName = detail.collection.name.ifEmpty { collectionName },
            layout = layout,
            onSelectLayout = onSelectLayout,
            onDismiss = { showDisplayOptions = false },
        )
    }

    // Hosted beside the list, not inside it: a drawer is a layer over the page. Found by id in
    // the latest answer, so an item that is gone from it draws nothing rather than stale data.
    detail.items.firstOrNull { it.itemId == itemId }?.let { item ->
        CollectionItemSheet(
            sheet = remember(detail, item, pending[item.itemId]) {
                itemSheet(detail.collection, item, today = today, pendingStatus = pending[item.itemId])
            },
            toast = toast,
            confirmingDelete = confirmingDelete,
            busy = item.itemId in writing || item.itemId in deleting,
            deleting = item.itemId in deleting,
            onSetStatus = { onSetStatus(item.itemId, it) },
            onAskDelete = onAskDelete,
            onKeep = onKeepItem,
            onConfirmDelete = onConfirmDelete,
            onDismiss = onCloseItem,
            resolvedFiles = resolvedFiles,
            baseUrl = baseUrl,
            imageLoader = imageLoader,
            downloader = downloader,
            audioPlayback = audioPlayback,
            onRequestFile = onRequestFile,
            onOpenMedia = { fileId -> onOpenMedia(item, fileId) },
        )
    }
}

@Composable
private fun ArchivedBanner() {
    val colors = LocalJarvisColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        modifier = Modifier
            .padding(start = 14.dp, end = 14.dp, top = 12.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.chipBackground)
            .padding(horizontal = 13.dp, vertical = 10.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Lock,
            // Decorative: the sentence beside it says what the lock means.
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = "Archived — read-only. Ask Jarvis in chat to restore it.",
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * "SECTION", then one chip per section and "None". The label is the strip's pinned head, so the
 * chips scroll under it rather than the label scrolling away with them.
 */
@Composable
private fun AddSectionPicker(choices: List<AddSectionChoice>, onPick: (String?) -> Unit) {
    val colors = LocalJarvisColors.current
    AppChipStrip(
        items = choices,
        selectedIndex = choices.indexOfFirst { it.selected },
        gap = 6.dp,
        contentPadding = PaddingValues(end = 4.dp),
        leading = {
            // A pill like the chips beside it: this floats over the list, and a bare label would be
            // text on whatever card is scrolling under it.
            Text(
                text = "SECTION",
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
                color = colors.textTertiary,
                modifier = Modifier
                    .floatingShadow(CHIP_ELEVATION, RoundedCornerShape(percent = 50))
                    .clip(RoundedCornerShape(percent = 50))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, colors.travelChipBorder, RoundedCornerShape(percent = 50))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        },
    ) { choice, _, _ ->
        AppFilterChip(
            label = choice.label,
            selected = choice.selected,
            onClick = { onPick(choice.key) },
            elevation = CHIP_ELEVATION,
        )
    }
}
