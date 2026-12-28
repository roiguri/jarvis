package com.jarvis.app.ui.apps.memory

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jarvis.app.JarvisApplication
import com.jarvis.app.ui.apps.AppGlyphIcon
import com.jarvis.app.ui.apps.AppHeader
import com.jarvis.app.ui.shortcuts.MiniAppPinShortcutButton
import com.jarvis.app.ui.apps.AppNotice
import com.jarvis.app.ui.apps.AppScreenArgs
import com.jarvis.app.ui.apps.AppStateNotice
import com.jarvis.app.ui.apps.CompactPill
import com.jarvis.app.ui.components.ActionToastHost
import com.jarvis.app.ui.components.ScreenNotice
import com.jarvis.app.ui.components.ToastAction
import com.jarvis.app.ui.components.rememberActionToastState
import com.jarvis.app.ui.theme.JarvisColors
import com.jarvis.app.ui.theme.LocalJarvisColors

private val PINNED_CARD_WIDTH = 158.dp

/**
 * Two rows of pinned cards, scrolling as one.
 *
 * A single row wide enough for the longest filename wastes that width on every shorter
 * one; two rows fill the same strip with twice as many cards and let the long names sit
 * beside the short ones rather than setting the width for all of them.
 */
private const val PINNED_ROWS = 2
private val PINNED_CARD_HEIGHT = 46.dp
private val PINNED_ROW_GAP = 9.dp

private val SECTION_MARGIN = 16.dp

/**
 * The memory app: a folder listing, or one file being read.
 *
 * Which of the two is showing depends only on whether the path names a file, and that is
 * decided by the row that was tapped rather than guessed from the name here.
 */
@Composable
fun MemoryApp(args: AppScreenArgs) {
    if (args.isFile) MemoryReaderScreen(args) else MemoryListScreen(args)
}

@Composable
private fun MemoryListScreen(args: AppScreenArgs) {
    val container = (LocalContext.current.applicationContext as JarvisApplication).container
    val vm: MemoryViewModel = viewModel(
        key = "memory:${args.ns}",
        factory = MemoryViewModel.factory(
            container.sessionRepository,
            container.appQueryClient,
            args.ns,
        ),
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val pinned by vm.pinned.collectAsStateWithLifecycle()
    val everLoaded by vm.everLoaded.collectAsStateWithLifecycle()
    val path by vm.path.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val colors = LocalJarvisColors.current

    val toast = rememberActionToastState()
    LaunchedEffect(vm) {
        vm.refreshErrors.collect { message ->
            toast.show(
                message = message,
                action = ToastAction("Retry") { vm.retry() },
            )
        }
    }

    // The folder is the screen's own state now, so the platform no longer restores it for
    // us. Saved here and replayed into the model, which is the whole cost of browsing in
    // place rather than pushing a destination per folder.
    var savedPath by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.restore(savedPath) }
    LaunchedEffect(path) { savedPath = path }

    // Inside a folder, back walks out one level instead of leaving the app.
    BackHandler(enabled = path.isNotEmpty()) { vm.up() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        // Fixed for the whole app, at every depth: the identity of where you are does
        // not change just because you opened a folder inside it. The bar consumes the top
        // inset itself, so it runs under the status bar rather than starting below it — see
        // [AppHeader]. That is why this column asks only for horizontal.
        topBar = {
            AppHeader(
                icon = args.icon,
                name = args.name,
                subtitle = args.tagline,
                onBack = args.onBack,
                unreadCount = args.unreadCount,
                refreshing = refreshing,
                trailing = {
                    MiniAppPinShortcutButton(ns = args.ns, label = args.name, iconRes = args.icon)
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                    ),
            ) {
                // Until a listing has arrived once, waiting and failing both take everything
                // below the header: a pinned row and a folder header drawn above them are the
                // furniture of a listing that never came, and reading them as one that came back
                // empty is the lie this screen must not tell. The header itself stays, and with
                // it the way out — either state can end in a timeout, and a screen that cannot
                // be left is a trap.
                val current = state
                val chrome: @Composable () -> Unit = {
                    PickerChrome(
                        pinned = pinned,
                        path = path,
                        count = (current as? MemoryUiState.Loaded)?.rows?.size,
                        onUp = vm::goToRoot,
                        onOpenPinned = args.onOpenFile,
                        colors = colors,
                    )
                }

                if (!everLoaded) {
                    MemoryStateNotice(
                        state = current,
                        onRetry = vm::retry,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (current is MemoryUiState.Loaded && !current.isEmpty) {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        item { chrome() }
                        items(current.rows, key = { it.name }) { row ->
                            FileRow(
                                row = row,
                                onClick = {
                                    if (row.isDirectory) vm.open(row.name) else {
                                        val child = if (path.isEmpty()) {
                                            row.name
                                        } else {
                                            "$path/${row.name}"
                                        }
                                        args.onOpenFile(child)
                                    }
                                },
                                colors = colors,
                            )
                            HorizontalDivider(color = colors.borderDivider)
                        }
                    }
                } else {
                    // No rows to scroll, so the chrome is fixed and the notice takes everything
                    // under it. A list would leave the glyph pinned just below the divider with
                    // the space it should be centred in sitting empty beneath it.
                    Column(modifier = Modifier.fillMaxSize()) {
                        chrome()
                        MemoryStateNotice(
                            state = current,
                            onRetry = vm::retry,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            ActionToastHost(
                state = toast,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                        ),
                    )
                    .padding(bottom = 16.dp),
            )
        }
    }
}

/**
 * The pinned row, where you are, and the rule under it — everything above the listing.
 *
 * Composed once and placed two ways: inside the list when there are rows, so it scrolls off
 * with them, and fixed above the notice when there are none, so what is left can be centred
 * in. Drawing it separately for each would be two copies of the same header to drift.
 */
@Composable
private fun PickerChrome(
    pinned: List<PinnedFile>,
    path: String,
    count: Int?,
    onUp: () -> Unit,
    onOpenPinned: (String) -> Unit,
    colors: JarvisColors,
) {
    Column {
        if (pinned.isNotEmpty()) {
            SectionLabel(
                "Pinned",
                Modifier.padding(start = SECTION_MARGIN, top = 14.dp, bottom = 9.dp),
            )
            LazyHorizontalGrid(
                rows = GridCells.Fixed(PINNED_ROWS),
                // Fixed, because a horizontal grid has no height of its own and whatever
                // holds this one has to measure it.
                modifier = Modifier.height(
                    PINNED_CARD_HEIGHT * PINNED_ROWS + PINNED_ROW_GAP * (PINNED_ROWS - 1),
                ),
                contentPadding = PaddingValues(horizontal = SECTION_MARGIN),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalArrangement = Arrangement.spacedBy(PINNED_ROW_GAP),
            ) {
                gridItems(pinned, key = { it.name }) { pin ->
                    PinnedCard(
                        pin = pin,
                        onOpen = { onOpenPinned(pin.name) },
                        colors = colors,
                    )
                }
            }
        }

        PickerHeader(path = path, count = count, onUp = onUp, colors = colors)
        HorizontalDivider(color = colors.borderDivider)
    }
}

/**
 * What the picker says when it has no rows to show — waiting, silence, failure, or a folder
 * that really is empty.
 *
 * One mapping, two placements: the caller's [modifier] decides whether it fills the screen
 * (nothing has ever loaded, so there is no chrome to sit under) or a bounded box inside the
 * list (a later load, whose chrome is true and stays). Splitting it in two is how the same
 * four strings would come to differ by placement.
 */
@Composable
private fun MemoryStateNotice(
    state: MemoryUiState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        MemoryUiState.Loading -> MemoryNotice(AppNotice.Loading, onRetry, modifier)
        MemoryUiState.TimedOut -> MemoryNotice(AppNotice.TimedOut, onRetry, modifier)
        is MemoryUiState.Failed -> MemoryNotice(AppNotice.Failed(state.message), onRetry, modifier)

        // A loaded folder with rows in it draws nothing here — the caller lists them
        // instead. Guarded rather than assumed, so a new caller cannot land rows on a
        // notice that says the folder is empty.
        is MemoryUiState.Loaded -> if (state.isEmpty) {
            ScreenNotice(
                title = "Nothing in here",
                body = "This folder is empty.",
                onRetry = null,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun MemoryNotice(notice: AppNotice, onRetry: () -> Unit, modifier: Modifier) {
    AppStateNotice(
        notice = notice,
        app = "memory",
        stillThere = "The files are still there.",
        onRetry = onRetry,
        modifier = modifier,
    )
}

/**
 * Where you are in the tree, and the one jump out of it.
 *
 * A single "All files" pill rather than a trail of every ancestor: at the depths this tree
 * actually reaches, the only places worth going are here and the top.
 */
@Composable
private fun PickerHeader(
    path: String,
    count: Int?,
    onUp: () -> Unit,
    colors: JarvisColors,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = SECTION_MARGIN, end = SECTION_MARGIN, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (path.isNotEmpty()) {
            CompactPill(text = "‹ All files", onClick = onUp, colors = colors)
        }
        SectionLabel(
            text = if (path.isEmpty()) "All files" else "$path/",
            modifier = Modifier
                .weight(1f)
                .padding(start = if (path.isEmpty()) 0.dp else 8.dp),
        )
        if (count != null) {
            Text(
                text = "$count ${if (count == 1) "item" else "items"}",
                fontSize = 11.5.sp,
                color = colors.textTertiary,
            )
        }
    }
}

@Composable
private fun PinnedCard(pin: PinnedFile, onOpen: () -> Unit, colors: JarvisColors) {
    // Glyph and filename on one line: stacked, the card had to be as tall as two rows of
    // content and as wide as the longest name, which is what made a single row of these
    // take the whole strip.
    Row(
        modifier = Modifier
            .width(PINNED_CARD_WIDTH)
            .height(PINNED_CARD_HEIGHT)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.emptyStateSurface)
            .clickable(onClick = onOpen)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            AppGlyphIcon(glyph = pin.glyph, tint = MaterialTheme.colorScheme.primary, size = 16.dp)
        }
        // The filename alone. A human label beside it would be a second name for one file.
        Text(
            text = pin.name,
            fontSize = 11.sp,
            lineHeight = 13.sp,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 9.dp),
        )
    }
}

@Composable
private fun FileRow(row: MemoryRow, onClick: () -> Unit, colors: JarvisColors) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = SECTION_MARGIN, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Shape carries the kind, so the name does not have to be read to know whether
        // tapping it opens something or goes somewhere.
        AppGlyphIcon(
            glyph = row.glyph,
            tint = if (row.isDirectory) MaterialTheme.colorScheme.primary else colors.iconPrimary,
            size = 19.dp,
            modifier = Modifier.padding(end = 12.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (row.isDirectory) "${row.name}/" else row.name,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.meta.isNotEmpty()) {
                Text(
                    text = row.meta,
                    fontSize = 12.sp,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
        Text(
            text = "›",
            fontSize = 20.sp,
            color = colors.textQuaternary,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}

@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        fontSize = 11.5.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.8.sp,
        color = LocalJarvisColors.current.textTertiary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}
