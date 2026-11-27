package com.jarvis.app.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarvis.app.R
import com.jarvis.app.data.model.Message
import com.jarvis.app.data.model.Role
import com.jarvis.app.ui.chat.dayLabel
import com.jarvis.app.ui.chat.messageDay
import com.jarvis.app.ui.components.ScreenNotice
import com.jarvis.app.ui.richtext.markdownToPlainText
import com.jarvis.app.ui.components.SearchField
import com.jarvis.app.ui.components.TopBar
import com.jarvis.app.ui.components.WaitingGlyph
import com.jarvis.app.ui.theme.LocalJarvisColors
import java.time.LocalDate
import java.time.ZoneId

/**
 * Search over the whole thread — architecturally a destination, visually an overlay.
 *
 * **A destination in the graph, and the reason is the thread's own machinery.** The
 * chat derives its scroll anchoring, its day dividers, the read cursor and the jump-FAB from
 * its list indices (`docs/design/chat.md`); a result list shares none of those and has no
 * opinion about any of them. Drawn over the thread, every one of those derivations would be
 * running against a list nobody is looking at. What makes it *read* as an overlay is only the
 * transition: this surface slides over a thread that declares None and holds still, so the two
 * words describe two layers of the same choice, not a disagreement.
 *
 * **A tapped result hands its id back and leaves.** The landing itself belongs to the thread,
 * which is the only thing that knows how far back it is cached and how to get there.
 */
@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    onBack: () -> Unit,
    onOpenMessage: (Int) -> Unit,
) {
    val term by viewModel.term.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()

    // The screen exists to be typed into, so it opens with the field focused and the keyboard
    // up — the tap that opened it was already the intent to type. On every entry, rotation
    // included: unlike the thread's highlight, the keyboard is the screen's working state, not
    // an answer to a question the reader stopped asking.
    val fieldFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { fieldFocus.requestFocus() }

    // Painted, not inherited: this surface arrives as an overlay, so the thread is still
    // composed beneath it while it fades in — a transparent root would show the messages
    // through the results for the length of the entrance.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        TopBar(backgroundColor = MaterialTheme.colorScheme.background) {
            IconButton(onClick = onBack, modifier = Modifier.size(TOUCH_TARGET)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = LocalJarvisColors.current.iconPrimary,
                )
            }
            SearchField(
                value = term,
                onValueChange = viewModel::onTermChanged,
                placeholder = "Search your messages",
                modifier = Modifier.padding(start = 4.dp, end = 4.dp),
                focusRequester = fieldFocus,
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                // The bar above consumes its own insets; the body has to do the same or it
                // runs under the landscape cutout — the same reasoning, nearly verbatim, as
                // the thread's own body. Bottom rides along because safeDrawing folds the IME
                // in, and this screen opens with the keyboard up: without it the loading
                // footer and the last row sit behind the keyboard.
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                ),
        ) {
            when (val current = state) {
                // Nothing drawn, and nothing claimed. An empty-state illustration here would
                // be furniture for a search that has not been asked for.
                SearchUiState.Idle -> Unit

                SearchUiState.InFlight -> WaitingGlyph(
                    modifier = Modifier.align(Alignment.Center).padding(bottom = NOTICE_LIFT),
                )

                is SearchUiState.Results -> ResultList(current, term, viewModel::loadMore, onOpenMessage)

                is SearchUiState.NoMatch -> ScreenNotice(
                    title = "No matches",
                    body = "Nothing in your thread contains “${current.term}”.",
                    onRetry = null,
                    modifier = Modifier.align(Alignment.Center).padding(bottom = NOTICE_LIFT),
                )

                // Never "no matches". The hub was not reached, so nothing is known about what
                // the thread does or does not contain, and saying otherwise would be the app
                // inventing a fact about history (architecture §7b).
                is SearchUiState.Unreachable -> ScreenNotice(
                    title = "Couldn't search",
                    body = current.message,
                    onRetry = viewModel::retry,
                    modifier = Modifier.align(Alignment.Center).padding(bottom = NOTICE_LIFT),
                )
            }
        }
    }
}

@Composable
private fun ResultList(
    results: SearchUiState.Results,
    term: String,
    onLoadMore: () -> Unit,
    onOpenMessage: (Int) -> Unit,
) {
    val colors = LocalJarvisColors.current
    val today = LocalDate.now()
    val zone = ZoneId.systemDefault()
    val listState = rememberLazyListState()

    // Arms on the last row coming into view rather than on the list's pixel extent, so it
    // fires the same way whatever a result's height turns out to be. `loadMore` is a no-op
    // while a page is already arriving, which is what keeps a slow scroll from asking twice.
    val atFoot by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            last >= listState.layoutInfo.totalItemsCount - 1 - PREFETCH_ROWS
        }
    }
    LaunchedEffect(atFoot, results.hasMore, results.pageError) {
        // Not after a failed page: retrying is the reader's to ask for, or scrolling into the
        // foot of a dead connection would retry on every frame.
        if (atFoot && results.hasMore && results.pageError == null) onLoadMore()
    }

    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        item {
            Text(
                // No number while more pages remain. `has_more` means *at least* one more, so
                // a count drawn now would be a total the hub never gave.
                text = if (results.hasMore) "Results" else countLabel(results.messages.size),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.7.sp,
                color = colors.textTertiary,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp),
            )
        }
        items(results.messages, key = { it.id }) { message ->
            ResultRow(
                message = message,
                term = term,
                today = today,
                zone = zone,
                onOpen = { onOpenMessage(message.id) },
            )
        }
        if (results.loadingMore || results.pageError != null) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (results.pageError != null) {
                        // The results above stay put. Only the page that failed is reported,
                        // and only the reader restarts it.
                        TextButton(onClick = onLoadMore) {
                            Text(
                                text = "Couldn't load more — try again",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                    } else {
                        WaitingGlyph()
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultRow(
    message: Message,
    term: String,
    today: LocalDate,
    zone: ZoneId,
    onOpen: () -> Unit,
) {
    val colors = LocalJarvisColors.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            // The whole row, not the text: a result is one thing to tap, and its own padding
            // already carries it past the 48dp floor.
            .clickable(role = SemanticsRole.Button, onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .size(AVATAR)
                .clip(CircleShape)
                .background(
                    if (message.role == Role.USER) colors.userBubble else colors.chipBackground,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (message.role == Role.USER) {
                Text(
                    text = "You",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textSecondary,
                )
            } else {
                // The notification mark, not the launcher art: it is the one Jarvis glyph
                // already drawn as an alpha mask, so it tints with the row like any icon. The
                // painter is cached per composition — this costs what the letter did.
                Icon(
                    painter = painterResource(R.drawable.ic_notification),
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(AVATAR_GLYPH),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            // A block-only message has no text, but it was still FOUND — through its block's
            // summary, the one field the contract requires on every kind and the index reads.
            // The row draws that same string, so a hit always shows the words that made it
            // one; a blank row here would be a result with no visible reason for existing.
            // Reduced the same way a notification body is: a one-line row is a reader of
            // plain words, and raw markdown here would show the asterisks the thread renders
            // away. The highlight is computed over the SAME reduced string, so the tint always
            // lands on text that is actually drawn — a term matched only inside a link's URL
            // therefore tints nothing, which is honest: the words that made the hit are not on
            // this row to point at.
            val shown = markdownToPlainText(
                message.text.ifBlank {
                    message.blocks.firstNotNullOfOrNull { it.summary }.orEmpty()
                },
            )
            Text(
                text = highlighted(shown, term, colors.selectionTint),
                fontSize = 15.sp,
                lineHeight = 21.sp,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = messageDay(message.createdAt, zone)?.let { dayLabel(it, today) }.orEmpty(),
                fontSize = 12.sp,
                color = colors.textTertiary,
            )
        }
    }
}

/**
 * The matched runs, tinted. Drawn as a background rather than a weight change so the row's
 * text does not reflow as the term grows — a bolded match would shift every word after it on
 * each keystroke.
 */
private fun highlighted(text: String, term: String, tint: Color) =
    buildAnnotatedString {
        val spans = matchedSpans(text, term)
        if (spans.isEmpty()) {
            append(text)
            return@buildAnnotatedString
        }
        var cursor = 0
        for (span in spans) {
            if (span.first > cursor) append(text.substring(cursor, span.first))
            withStyle(SpanStyle(background = tint)) {
                append(text.substring(span.first, span.last + 1))
            }
            cursor = span.last + 1
        }
        if (cursor < text.length) append(text.substring(cursor))
    }

private fun countLabel(count: Int) = if (count == 1) "1 result" else "$count results"

/** How near the foot arms the next page — enough that it lands before the reader does. */
private const val PREFETCH_ROWS = 3

private val AVATAR = 30.dp
private val AVATAR_GLYPH = 17.dp
private val TOUCH_TARGET = 48.dp

/**
 * Lifts a centred notice off true centre, so it sits where the eye lands rather than
 * where the box halves — the same offset the wait uses, so neither jumps as one replaces
 * the other.
 */
private val NOTICE_LIFT = 48.dp
