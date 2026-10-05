package com.jarvis.app.ui.apps.collections

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.data.apps.CollectionDetailDto
import com.jarvis.app.data.apps.CollectionItemDto
import com.jarvis.app.ui.apps.AppChipStrip
import com.jarvis.app.ui.apps.AppFilterChip
import com.jarvis.app.ui.apps.AppNotice
import com.jarvis.app.ui.apps.AppStateNotice
import com.jarvis.app.ui.apps.CompactPill
import com.jarvis.app.ui.components.ActionToastState
import com.jarvis.app.ui.components.ScreenNotice
import com.jarvis.app.ui.components.SegmentedSwitch
import com.jarvis.app.ui.theme.LocalJarvisColors
import java.time.LocalDate

private val CONTENT_PADDING = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 26.dp)
private const val TAB_OPEN = 0
private const val TAB_CLOSED = 1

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
) {
    when (val state = open.state) {
        CollectionUiState.Loading -> CollectionNotice(AppNotice.Loading, onRetry)
        CollectionUiState.TimedOut -> CollectionNotice(AppNotice.TimedOut, onRetry)
        is CollectionUiState.Failed -> CollectionNotice(AppNotice.Failed(state.message), onRetry)
        CollectionUiState.Gone -> CollectionGone(onBackToHome)
        is CollectionUiState.Loaded -> CollectionRows(
            id = open.id,
            detail = state.detail,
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
    detail: CollectionDetailDto,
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
) {
    val colors = LocalJarvisColors.current
    // Where you are reading, not what was loaded, so they survive rotation. Keyed to the
    // collection, like the filters the model holds.
    var tabIndex by rememberSaveable(id) { mutableIntStateOf(TAB_OPEN) }
    var showTags by rememberSaveable(id) { mutableStateOf(false) }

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

    Column(modifier = Modifier.fillMaxSize()) {
        if (detail.collection.archived) ArchivedBanner()

        if (content.openLabel != null || content.tagsLabel != null) {
            val hasSwitch = content.openLabel != null && content.closedLabel != null
            // A flowing row rather than a plain one: when the switch is wide (long tab names,
            // a large font) the pill drops to a line of its own at full width, instead of being
            // squeezed into what the switch left and wrapping its label.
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

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = CONTENT_PADDING,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(content.groups, key = { group -> "${group.heading}:${group.items.first().itemId}" }) { group ->
                Column {
                    group.heading?.let { GroupHeading(it, group.items.size) }
                    GroupCard(
                        items = group.items,
                        extrasOf = { rowExtras(schema, it, today, chosenTags) },
                        // The closed rows of a two-state list are struck through, which a
                        // custom state's would not be: there "closed" is a place, not a chore
                        // done. In the Closed tab everything is closed, so only ink dims.
                        mutedOf = { closedShown(it) && (twoState || content.tab == CollectionTab.Closed) },
                        struckOf = { closedShown(it) && twoState },
                        // Only a two-state list is ticked from the row: any other status is
                        // set from the sheet, where every state is named. On an archived one the
                        // box is drawn and does nothing.
                        checkOf = { item ->
                            if (checkMode == CheckboxMode.None) {
                                null
                            } else {
                                RowCheck(
                                    checked = closedShown(item),
                                    enabled = checkMode == CheckboxMode.Enabled,
                                    onToggle = { onToggleItem(item.itemId) },
                                )
                            }
                        },
                        dimmedOf = { it.itemId in lingering },
                        onOpen = { onOpenItem(it.itemId) },
                    )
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
    }

    if (showTags && content.tagsLabel != null) {
        CollectionTagSheet(
            options = content.tagOptions,
            onToggle = onToggleTag,
            onClear = onClearTags,
            onDismiss = { showTags = false },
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
            onSetStatus = { onSetStatus(item.itemId, it) },
            onDismiss = onCloseItem,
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
