package com.jarvis.app.ui.apps.fitness

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jarvis.app.JarvisApplication
import com.jarvis.app.data.apps.FitnessTileDto
import com.jarvis.app.ui.apps.AppHeader
import com.jarvis.app.ui.apps.AppNotice
import com.jarvis.app.ui.apps.AppScreenArgs
import com.jarvis.app.ui.apps.AppSpinner
import com.jarvis.app.ui.components.SearchField
import com.jarvis.app.ui.components.SegmentedSwitch
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CONTENT_PADDING = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 26.dp)
private val CARD_GAP = 9.dp
private val MORE_SHAPE = RoundedCornerShape(16.dp)

private val TAB_LABELS = listOf("Workouts", "Lifts & PRs")
private const val TAB_WORKOUTS = 0

/**
 * The fitness app: plans, what is booked, and what has been logged.
 *
 * One query and one screen, like travel — there is no tree to descend into. The history tabs
 * are two views of the same answer rather than two loads.
 */
@Composable
fun FitnessApp(args: AppScreenArgs) {
    val container = (LocalContext.current.applicationContext as JarvisApplication).container
    val vm: FitnessViewModel = viewModel(
        key = "fitness:${args.ns}",
        factory = FitnessViewModel.factory(
            container.sessionRepository,
            container.appQueryClient,
            args.ns,
        ),
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val everLoaded by vm.everLoaded.collectAsStateWithLifecycle()
    val historyShown by vm.historyShown.collectAsStateWithLifecycle()

    // Survives rotation because it is where you were reading, not what was loaded.
    var tab by rememberSaveable { mutableIntStateOf(TAB_WORKOUTS) }
    var query by rememberSaveable { mutableStateOf("") }

    val tile = (state as? FitnessUiState.Loaded)?.tile

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            AppHeader(
                icon = args.icon,
                name = args.name,
                subtitle = tile?.let(::headerSubtitle) ?: args.tagline,
                onBack = args.onBack,
            )
            Box(modifier = Modifier.weight(1f)) {
                when (val current = state) {
                    // A reload after a successful one keeps the screen it is refreshing; only a
                    // first load has nothing to show behind the spinner.
                    FitnessUiState.Loading -> if (!everLoaded) {
                        AppSpinner(modifier = Modifier.fillMaxSize())
                    }

                    FitnessUiState.TimedOut -> AppNotice(
                        // Never "you have logged nothing": silence from the agent is not an
                        // empty training history, and reading it as one invents a fact.
                        title = "Jarvis didn't answer",
                        body = "It may be busy or offline. Your training log is still there.",
                        onRetry = vm::retry,
                        modifier = Modifier.fillMaxSize(),
                    )

                    is FitnessUiState.Failed -> AppNotice(
                        title = "Couldn't open fitness",
                        body = current.message,
                        onRetry = vm::retry,
                        modifier = Modifier.fillMaxSize(),
                    )

                    is FitnessUiState.Loaded -> FitnessContent(
                        tile = current.tile,
                        tab = tab,
                        onTab = { tab = it },
                        query = query,
                        onQuery = { query = it },
                        historyShown = historyShown,
                        onShowMore = vm::showMoreHistory,
                    )
                }
            }
        }
    }
}

@Composable
private fun FitnessContent(
    tile: FitnessTileDto,
    tab: Int,
    onTab: (Int) -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    historyShown: Int,
    onShowMore: () -> Unit,
) {
    // Every section empty is not four empty states stacked — it is one screen with nothing on
    // it, and saying so once is the honest reading of a training log that has not started.
    val nothingAtAll = tile.plans.isEmpty() && tile.upcoming.isEmpty() &&
        tile.history.isEmpty() && tile.lifts.isEmpty()
    if (nothingAtAll) {
        AppNotice(
            title = "Nothing logged yet",
            body = "Once Jarvis is tracking a training plan for you, it shows up here.",
            onRetry = null,
            modifier = Modifier.fillMaxSize(),
        )
        return
    }

    val visibleHistory = tile.history.take(historyShown)
    val remaining = tile.history.size - visibleHistory.size
    val lifts = filterLifts(tile.lifts, query)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = CONTENT_PADDING,
    ) {
        // No plans means no streaks, no quotas and no marks — the card would be an empty frame
        // rather than a card saying something. It is omitted rather than drawn hollow.
        if (tile.plans.isNotEmpty()) {
            item(key = "stats") {
                FitnessStatsCard(plans = tile.plans, weeksStart = tile.weeksStart)
            }
        }

        item(key = "upcoming-head") {
            SectionHeader(
                title = "Next 72 hours",
                trailing = sessionCountLabel(tile.upcoming.size),
                modifier = Modifier.padding(top = 20.dp, bottom = 9.dp),
            )
        }
        if (tile.upcoming.isEmpty()) {
            item(key = "upcoming-empty") {
                EmptySection("Nothing booked in the next 72 hours.")
            }
        } else {
            itemsIndexed(tile.upcoming, key = { _, s -> "up:${s.id}" }) { index, session ->
                if (index > 0) Spacer(Modifier.height(CARD_GAP))
                FitnessUpcomingCard(session = session, today = tile.today)
            }
        }

        item(key = "history-head") {
            SectionHeader(
                title = "History",
                trailing = "",
                modifier = Modifier.padding(top = 22.dp, bottom = 9.dp),
            )
        }
        item(key = "tabs") {
            // SegmentedSwitch's touch target overhangs its drawn track, so this row must leave
            // room above and below it and must not clip — see the component's own note.
            SegmentedSwitch(
                options = TAB_LABELS,
                selectedIndex = tab,
                onSelect = onTab,
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }

        if (tab == TAB_WORKOUTS) {
            if (tile.history.isEmpty()) {
                item(key = "history-empty") {
                    EmptySection("No sessions logged yet.")
                }
            } else {
                itemsIndexed(visibleHistory, key = { _, s -> "hist:${s.id}" }) { index, session ->
                    Spacer(Modifier.height(if (index == 0) 12.dp else CARD_GAP))
                    FitnessWorkoutCard(session)
                }
                if (remaining > 0) {
                    item(key = "more") {
                        Spacer(Modifier.height(CARD_GAP))
                        LoadMoreButton(
                            remaining = remaining,
                            page = FitnessViewModel.HISTORY_PAGE,
                            onClick = onShowMore,
                        )
                    }
                } else if (tile.history.size > FitnessViewModel.HISTORY_PAGE) {
                    // Only worth saying when something was paged through to get here.
                    item(key = "all-loaded") {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "All ${tile.history.size} sessions loaded",
                            fontSize = 12.sp,
                            color = LocalJarvisColors.current.textQuaternary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        } else {
            item(key = "lift-search") {
                Spacer(Modifier.height(12.dp))
                SearchField(
                    value = query,
                    onValueChange = onQuery,
                    placeholder = "Find an exercise",
                )
            }
            when {
                // Two different absences, and collapsing them would tell the second reader
                // their search failed when in fact nothing has ever been logged.
                tile.lifts.isEmpty() -> item(key = "lifts-none") {
                    EmptySection("No lifts logged yet.\nSay “log a deadlift set” in chat.")
                }
                lifts.isEmpty() -> item(key = "lifts-nomatch") {
                    EmptySection("No lift logged for “${query.trim()}” yet.")
                }
                else -> items(lifts, key = { "lift:${it.name}" }) { lift ->
                    Spacer(Modifier.height(CARD_GAP))
                    FitnessLiftCard(lift)
                }
            }
        }
    }
}

private fun sessionCountLabel(count: Int): String =
    if (count == 1) "1 session" else "$count sessions"

@Composable
private fun SectionHeader(title: String, trailing: String, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title.uppercase(),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.8.sp,
            color = colors.textTertiary,
        )
        if (trailing.isNotEmpty()) {
            Text(text = trailing, fontSize = 11.5.sp, color = colors.textTertiary)
        }
    }
}

/**
 * A section with nothing in it. Says the absence in a sentence rather than leaving a gap —
 * a missing section reads as a load that half-finished.
 */
@Composable
private fun EmptySection(text: String) {
    Text(
        text = text,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
        color = LocalJarvisColors.current.textTertiary,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 26.dp),
    )
}

@Composable
private fun LoadMoreButton(remaining: Int, page: Int, onClick: () -> Unit) {
    val colors = LocalJarvisColors.current
    val next = minOf(remaining, page)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(MORE_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderInput, MORE_SHAPE)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = androidx.compose.material3.ripple(),
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Load $next more · $remaining earlier",
            fontSize = 13.5.sp,
            fontWeight = FontWeight.ExtraBold,
            color = colors.textSecondary,
        )
    }
}
