package com.jarvis.app.ui.apps.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.platform.LocalContext
import com.jarvis.app.JarvisApplication
import com.jarvis.app.ui.apps.AppHeader
import com.jarvis.app.ui.apps.AppScreenArgs
import com.jarvis.app.ui.theme.LocalJarvisColors

private val PINNED_CARD_WIDTH = 128.dp
private val SECTION_MARGIN = 16.dp

/**
 * The memory app: a folder listing, or one file being read.
 *
 * Both are the same destination as far as the app catalog is concerned — which of the two
 * is showing depends only on whether the path names a file, and that is decided by the row
 * that was tapped rather than guessed from the name here.
 */
@Composable
fun MemoryApp(args: AppScreenArgs) {
    if (args.isFile) MemoryReaderScreen(args) else MemoryListScreen(args)
}

@Composable
private fun MemoryListScreen(args: AppScreenArgs) {
    val container = (LocalContext.current.applicationContext as JarvisApplication).container
    val vm: MemoryViewModel = viewModel(
        key = "memory:${args.path}",
        factory = MemoryViewModel.factory(
            container.sessionRepository,
            container.appQueryClient,
            args.ns,
            args.path,
        ),
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val colors = LocalJarvisColors.current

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
            AppHeader(
                icon = args.icon,
                name = args.name,
                // The tagline at the root, and where you are once you are deeper in.
                subtitle = if (args.path.isEmpty()) args.tagline else args.path,
                onBack = args.onBack,
            )

            when (val current = state) {
                MemoryUiState.Loading -> CentredNotice { Spinner() }

                MemoryUiState.TimedOut -> CentredNotice {
                    Notice(
                        // Never "nothing here": the agent's silence is not an empty folder,
                        // and reading it as one would invent a fact about the memory store.
                        title = "Jarvis didn't answer",
                        body = "It may be busy or offline. The files are still there.",
                        onRetry = vm::retry,
                    )
                }

                is MemoryUiState.Failed -> CentredNotice {
                    Notice(
                        title = "Couldn't open memory",
                        body = current.message,
                        onRetry = vm::retry,
                    )
                }

                is MemoryUiState.Loaded -> if (current.isEmpty) {
                    CentredNotice {
                        Notice(
                            title = "Nothing in here",
                            body = "This folder is empty.",
                            onRetry = null,
                        )
                    }
                } else {
                    Listing(
                        state = current,
                        atRoot = args.path.isEmpty(),
                        footer = args.footer,
                        onOpenFolder = args.onOpenFolder,
                        onOpenFile = args.onOpenFile,
                        currentPath = args.path,
                        colors = colors,
                    )
                }
            }
        }
    }
}

@Composable
private fun Listing(
    state: MemoryUiState.Loaded,
    atRoot: Boolean,
    footer: String,
    currentPath: String,
    onOpenFolder: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    colors: com.jarvis.app.ui.theme.JarvisColors,
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        if (state.pinned.isNotEmpty()) {
            item {
                SectionLabel("Pinned", modifier = Modifier.padding(start = SECTION_MARGIN, top = 14.dp, bottom = 9.dp))
            }
            item {
                LazyRow(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = SECTION_MARGIN),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.pinned, key = { it.name }) { pin ->
                        PinnedCard(pin = pin, onOpen = { onOpenFile(pin.name) }, colors = colors)
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = SECTION_MARGIN, end = SECTION_MARGIN, top = 18.dp, bottom = 8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                SectionLabel(
                    text = if (atRoot) "All files" else "$currentPath/",
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${state.rows.size} ${if (state.rows.size == 1) "item" else "items"}",
                    fontSize = 11.5.sp,
                    color = colors.textTertiary,
                )
            }
        }

        item { HorizontalDivider(color = colors.borderDivider) }

        items(state.rows, key = { it.name }) { row ->
            FileRow(
                row = row,
                onClick = {
                    val childPath = if (currentPath.isEmpty()) row.name else "$currentPath/${row.name}"
                    if (row.isDirectory) onOpenFolder(childPath) else onOpenFile(childPath)
                },
                colors = colors,
            )
            HorizontalDivider(color = colors.borderDivider)
        }

        item {
            Text(
                text = footer,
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

@Composable
private fun PinnedCard(
    pin: PinnedFile,
    onOpen: () -> Unit,
    colors: com.jarvis.app.ui.theme.JarvisColors,
) {
    Column(
        modifier = Modifier
            .width(PINNED_CARD_WIDTH)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.emptyStateSurface)
            .clickable(onClick = onOpen)
            .padding(horizontal = 11.dp, vertical = 10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = pin.label.take(1),
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            text = pin.label,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 7.dp),
        )
        Text(
            text = pin.name,
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
            color = colors.textTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun FileRow(
    row: MemoryRow,
    onClick: () -> Unit,
    colors: com.jarvis.app.ui.theme.JarvisColors,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = SECTION_MARGIN, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                // A trailing slash already says "folder", so there is no badge beside it
                // repeating the fact in three more characters.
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
private fun CentredNotice(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize(),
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
