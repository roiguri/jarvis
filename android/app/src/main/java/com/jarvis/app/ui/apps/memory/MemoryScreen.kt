package com.jarvis.app.ui.apps.memory

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jarvis.app.JarvisApplication
import com.jarvis.app.ui.apps.AppGlyphIcon
import com.jarvis.app.ui.apps.AppHeader
import com.jarvis.app.ui.apps.AppScreenArgs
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
    val path by vm.path.collectAsStateWithLifecycle()
    val colors = LocalJarvisColors.current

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
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                    ),
                ),
        ) {
            // Fixed for the whole app, at every depth: the identity of where you are does
            // not change just because you opened a folder inside it.
            AppHeader(
                icon = args.icon,
                name = args.name,
                subtitle = args.tagline,
                onBack = args.onBack,
            )

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                if (pinned.isNotEmpty()) {
                    item {
                        SectionLabel(
                            "Pinned",
                            Modifier.padding(start = SECTION_MARGIN, top = 14.dp, bottom = 9.dp),
                        )
                    }
                    item {
                        LazyHorizontalGrid(
                            rows = GridCells.Fixed(PINNED_ROWS),
                            // Fixed, because a horizontal grid has no height of its own and
                            // this one lives inside a vertical list that must measure it.
                            modifier = Modifier.height(
                                PINNED_CARD_HEIGHT * PINNED_ROWS +
                                    PINNED_ROW_GAP * (PINNED_ROWS - 1),
                            ),
                            contentPadding = PaddingValues(horizontal = SECTION_MARGIN),
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                            verticalArrangement = Arrangement.spacedBy(PINNED_ROW_GAP),
                        ) {
                            gridItems(pinned, key = { it.name }) { pin ->
                                PinnedCard(
                                    pin = pin,
                                    onOpen = { args.onOpenFile(pin.name) },
                                    colors = colors,
                                )
                            }
                        }
                    }
                }

                item {
                    PickerHeader(
                        path = path,
                        count = (state as? MemoryUiState.Loaded)?.rows?.size,
                        onUp = vm::goToRoot,
                        colors = colors,
                    )
                }
                item { HorizontalDivider(color = colors.borderDivider) }

                when (val current = state) {
                    MemoryUiState.Loading -> item { Centred { Spinner() } }

                    MemoryUiState.TimedOut -> item {
                        Centred {
                            Notice(
                                // Never "nothing here": the agent's silence is not an empty
                                // folder, and reading it as one invents a fact about the
                                // memory store.
                                title = "Jarvis didn't answer",
                                body = "It may be busy or offline. The files are still there.",
                                onRetry = vm::retry,
                            )
                        }
                    }

                    is MemoryUiState.Failed -> item {
                        Centred {
                            Notice(
                                title = "Couldn't open memory",
                                body = current.message,
                                onRetry = vm::retry,
                            )
                        }
                    }

                    is MemoryUiState.Loaded -> if (current.isEmpty) {
                        item {
                            Centred {
                                Notice(
                                    title = "Nothing in here",
                                    body = "This folder is empty.",
                                    onRetry = null,
                                )
                            }
                        }
                    } else {
                        items(current.rows, key = { it.name }) { row ->
                            FileRow(
                                row = row,
                                onClick = {
                                    if (row.isDirectory) vm.open(row.name) else {
                                        val child =
                                            if (path.isEmpty()) row.name else "$path/${row.name}"
                                        args.onOpenFile(child)
                                    }
                                },
                                colors = colors,
                            )
                            HorizontalDivider(color = colors.borderDivider)
                        }
                    }
                }

                item {
                    Text(
                        text = args.footer,
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        color = colors.textTertiary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 26.dp, vertical = 20.dp),
                    )
                }
            }
        }
    }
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

/**
 * A small pill with a full-size touch target around it.
 *
 * **The minimum height goes on the box, never on the pill.** Put it on the pill and the
 * drawn shape inflates to 48dp tall around a couple of words, which at a fully rounded
 * corner reads as a blob rather than a control.
 *
 * **The press feedback has to be moved back onto the pill by hand, or it inherits the
 * target's bounds instead.** A touch target larger than its control is only half the
 * pattern: `clickable` draws its indication over whatever it is attached to, so leaving
 * the default here paints a 48dp rectangle around a 30dp pill — the same blob the height
 * rule exists to prevent, appearing only on press. The interaction source is shared so
 * the box still owns the gesture, while `indication` renders on the clipped shape.
 */
@Composable
fun CompactPill(
    text: String,
    onClick: () -> Unit,
    colors: JarvisColors,
    modifier: Modifier = Modifier,
) {
    val interactions = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .clickable(
                interactionSource = interactions,
                indication = null,
                onClick = onClick,
            )
            .heightIn(min = 48.dp)
            .wrapContentHeight(Alignment.CenterVertically),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.ExtraBold,
            color = colors.textSecondary,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(colors.chipBackground)
                .indication(interactions, ripple())
                .padding(horizontal = 13.dp, vertical = 7.dp),
        )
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

@Composable
private fun Centred(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 56.dp),
        contentAlignment = Alignment.Center,
        content = { content() },
    )
}

@Composable
private fun Spinner() {
    CircularProgressIndicator(
        color = MaterialTheme.colorScheme.primary,
        strokeWidth = 2.5.dp,
        modifier = Modifier.size(28.dp),
    )
}

@Composable
private fun Notice(title: String, body: String, onRetry: (() -> Unit)?) {
    val colors = LocalJarvisColors.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(horizontal = 34.dp),
    ) {
        Text(
            text = title,
            fontSize = 16.5.sp,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = body,
            fontSize = 14.sp,
            lineHeight = 21.sp,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (onRetry != null) {
            TextButton(onClick = onRetry, modifier = Modifier.padding(top = 6.dp)) {
                Text("Try again", fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}
