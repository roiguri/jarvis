package com.jarvis.app.ui.apps.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jarvis.app.JarvisApplication
import com.jarvis.app.ui.apps.AppHeader
import com.jarvis.app.ui.apps.AppScreenArgs
import com.jarvis.app.ui.richtext.RichText
import com.jarvis.app.ui.theme.LocalJarvisColors

/**
 * One memory file.
 *
 * The rendered view is the app's own markdown renderer, not a second one — the same
 * component chat messages use, so a heading looks like a heading everywhere in the app.
 * The raw view exists because *"what exactly does this file say"* is a fair question about
 * a store an agent writes to on its own, and a rendered view cannot answer it.
 *
 * **Both views are selectable, and selection is bounded by two platform behaviours worth
 * knowing before either is mistaken for a defect here.** A selection handle dragged past a
 * container's edge does not scroll it, so a selection reaches about as far as the screen
 * does — scrolling by hand and dragging again extends it. And where text scrolls sideways
 * (the raw view, and code blocks), extending a selection past the visible width competes
 * with that container's own scroll. Neither follows from anything in this file; both come
 * from how Compose arbitrates selection against scrolling.
 */
@Composable
fun MemoryReaderScreen(args: AppScreenArgs) {
    val container = (LocalContext.current.applicationContext as JarvisApplication).container
    val vm: MemoryReaderViewModel = viewModel(
        key = "memory-file:${args.path}",
        factory = MemoryReaderViewModel.factory(
            container.sessionRepository,
            container.appQueryClient,
            args.ns,
            args.path,
        ),
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val raw by vm.raw.collectAsStateWithLifecycle()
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
                name = vm.fileName,
                subtitle = (state as? MemoryFileUiState.Loaded)?.meta.orEmpty(),
                onBack = args.onBack,
                trailing = {
                    if (state is MemoryFileUiState.Loaded) {
                        CompactPill(
                            text = if (raw) "Formatted" else "Raw",
                            onClick = vm::toggleRaw,
                            colors = colors,
                        )
                    }
                },
            )

            when (val current = state) {
                MemoryFileUiState.Loading -> Centred {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(28.dp),
                    )
                }

                MemoryFileUiState.TimedOut -> Centred {
                    ReaderNotice(
                        title = "Jarvis didn't answer",
                        body = "It may be busy or offline. The file is still there.",
                        onRetry = vm::retry,
                    )
                }

                is MemoryFileUiState.Failed -> Centred {
                    ReaderNotice(
                        title = "Couldn't open this file",
                        body = current.message,
                        onRetry = vm::retry,
                    )
                }

                // Only the file's own text is selectable. The loading, timeout and error
                // states above are the app talking about itself, and there is nothing in
                // them worth lifting out.
                is MemoryFileUiState.Loaded -> SelectionContainer {
                    if (raw) {
                        RawText(current.content)
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 18.dp, vertical = 16.dp),
                        ) {
                            RichText(
                                text = current.content,
                                // A file is not a message, and the parse cache is keyed by
                                // message id. Negative ids can never be one: message ids are
                                // row ids, which count up from one.
                                localId = -(args.path.hashCode().toLong() and 0x7FFFFFFF) - 1,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The file exactly as it arrived. Horizontally scrollable rather than wrapped, because a
 * wrapped raw view is no longer raw — a long line that folds is being reformatted by the
 * very view whose job is to show that nothing was.
 */
@Composable
private fun RawText(content: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Text(
            text = content,
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 16.dp),
        )
    }
}

@Composable
private fun Centred(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
        content = { content() },
    )
}

@Composable
private fun ReaderNotice(title: String, body: String, onRetry: () -> Unit) {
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
        TextButton(onClick = onRetry, modifier = Modifier.padding(top = 6.dp)) {
            Text("Try again", fontWeight = FontWeight.ExtraBold)
        }
    }
}
