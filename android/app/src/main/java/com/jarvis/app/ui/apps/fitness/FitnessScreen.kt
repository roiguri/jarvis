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
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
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
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jarvis.app.JarvisApplication
import com.jarvis.app.data.apps.FitnessDashboardDto
import com.jarvis.app.ui.apps.AppHeader
import com.jarvis.app.ui.shortcuts.MiniAppPinShortcutButton
import com.jarvis.app.ui.apps.AppNotice
import com.jarvis.app.ui.apps.AppScreenArgs
import com.jarvis.app.ui.apps.AppStateNotice
import com.jarvis.app.ui.components.ActionToastHost
import com.jarvis.app.ui.components.ActionToastState
import com.jarvis.app.ui.components.SearchField
import com.jarvis.app.ui.components.SegmentedSwitch
import com.jarvis.app.ui.components.ToastAction
import com.jarvis.app.ui.components.WaitingGlyph
import com.jarvis.app.ui.components.rememberActionToastState
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CONTENT_PADDING = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 26.dp)
private val CARD_GAP = 9.dp
private val MORE_SHAPE = RoundedCornerShape(16.dp)

private val TAB_LABELS = listOf("Workouts", "Exercises")
private const val TAB_WORKOUTS = 0

/**
 * The fitness app: how each plan is going, what is booked, and everything logged.
 *
 * **Three reads rather than travel's one**, because the agent splits them: `dashboard` opens the
 * screen, `history` pages on a cursor, and `exercises` is a browse step. The two tabs load on
 * first sight — every entry is an agent round trip, and opening the screen should not spend
 * three of them to draw one.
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
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val detail by vm.detail.collectAsStateWithLifecycle()

    val toast = rememberActionToastState()
    LaunchedEffect(vm) {
        vm.refreshErrors.collect { err ->
            toast.show(
                message = err.message,
                action = ToastAction("Retry") { vm.retryRefresh(err.target) },
            )
        }
    }

    // Survives rotation because it is where you were reading, not what was loaded.
    var tab by rememberSaveable { mutableIntStateOf(TAB_WORKOUTS) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        // The bar consumes the top inset itself, so it runs under the status bar rather than
        // starting below it — see [AppHeader]. That is why this column no longer asks for top.
        topBar = {
            AppHeader(
                icon = args.icon,
                name = args.name,
                // **The tagline, always — never swapped for data.** It used to carry each plan
                // against its target, which fitted at one plan and was silently truncated
                // mid-word at six, hiding whichever the agent happened to order last. It also
                // changed the moment the payload landed, in a slot given a reserved height
                // precisely so nothing jumps. A line that says what the app is cannot go stale
                // as the data grows.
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
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                        ),
                    ),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    when (val current = state) {
                        // A reload after a successful one keeps the screen it is refreshing; only a
                        // first load has nothing to show behind the spinner.
                        FitnessUiState.Loading -> if (!everLoaded) {
                            FitnessNotice(AppNotice.Loading, vm::retry)
                        }

                        FitnessUiState.TimedOut -> FitnessNotice(AppNotice.TimedOut, vm::retry)

                        is FitnessUiState.Failed -> FitnessNotice(AppNotice.Failed(current.message), vm::retry)

                        is FitnessUiState.Loaded -> FitnessContent(
                            dashboard = current.dashboard,
                            vm = vm,
                            detail = detail,
                            toast = toast,
                            tab = tab,
                            onTab = { tab = it },
                        )
                    }
                }
            }

            if (state !is FitnessUiState.Loaded || detail == null) {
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
}

@Composable
private fun FitnessNotice(notice: AppNotice, onRetry: () -> Unit) {
    AppStateNotice(
        notice = notice,
        app = "fitness",
        stillThere = "Your training log is still there.",
        onRetry = onRetry,
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
private fun FitnessContent(
    dashboard: FitnessDashboardDto,
    vm: FitnessViewModel,
    detail: FitnessDetailState?,
    toast: ActionToastState,
    tab: Int,
    onTab: (Int) -> Unit,
) {
    val history by vm.history.collectAsStateWithLifecycle()
    val exercises by vm.exercises.collectAsStateWithLifecycle()
    val openExercise by vm.openExercise.collectAsStateWithLifecycle()
    val log by vm.log.collectAsStateWithLifecycle()

    var query by rememberSaveable { mutableStateOf("") }

    // First sight of a tab is what asks for its data. Re-entering it does not re-ask, which is
    // what `loaded` on each state is for.
    LaunchedEffect(tab) {
        if (tab == TAB_WORKOUTS) vm.ensureHistory() else vm.ensureExercises()
    }

    val visible = filterExercises(exercises.exercises, query)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = CONTENT_PADDING,
    ) {
        // One card: the year's grid, and a row per plan beside it. With neither a plan nor a
        // year there is nothing for it to say, so it is omitted rather than drawn as an empty
        // frame.
        if (dashboard.plans.isNotEmpty() || dashboard.marks.isNotEmpty()) {
            item(key = "stats") { FitnessStatsCard(dashboard) }
        }

        item(key = "upcoming-head") {
            SectionHeader(
                title = "Upcoming",
                trailing = sessionCountLabel(dashboard.upcoming.size),
                modifier = Modifier.padding(top = 20.dp, bottom = 9.dp),
            )
        }
        if (dashboard.upcoming.isEmpty()) {
            item(key = "upcoming-empty") {
                EmptySection("Nothing booked right now.")
            }
        } else {
            itemsIndexed(dashboard.upcoming, key = { _, s -> "up:${s.workoutId}" }) { i, session ->
                if (i > 0) Spacer(Modifier.height(CARD_GAP))
                FitnessUpcomingCard(
                    session = session,
                    onOpen = {
                        vm.openSession(
                            workoutId = session.workoutId,
                            heading = sessionHeading(session.scheduledTime),
                            subheading = sessionSubheading(session.sessionType, "Scheduled"),
                        )
                    },
                )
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
            historySection(
                history = history,
                onMore = vm::loadMoreHistory,
                onRetry = vm::retryHistory,
                onOpen = { session ->
                    vm.openSession(
                        workoutId = session.workoutId,
                        heading = sessionHeading(session.scheduledTime),
                        subheading = sessionSubheading(session.sessionType, session.status),
                    )
                },
            )
        } else {
            exercisesSection(
                state = exercises,
                visible = visible,
                query = query,
                onQuery = { query = it },
                openExercise = openExercise,
                log = log,
                onToggle = vm::toggleExercise,
                onRetryList = vm::retryExercises,
                onRetryLog = vm::retryLog,
            )
        }
    }

    // Hosted beside the list, not inside it: a drawer is a layer over the page, and as a
    // LazyColumn item it would scroll away with the row that opened it.
    detail?.let { open ->
        // Resolved here rather than in the ViewModel because both halves are already on this
        // screen: the dashboard holds the plans, the answer holds the id. A session under a
        // plan that is no longer active resolves to null, and the sheet draws nothing for it.
        val planName = open.detail?.planId?.let { id ->
            dashboard.plans.firstOrNull { it.planId == id }?.name
        }
        FitnessSessionSheet(
            state = open,
            planName = planName,
            // **`source` is carried on `dashboard.upcoming` alone** — neither `history` nor
            // `session` selects it — so a logged session resolves to null and simply does not
            // say where it came from. That is the payload's limit, not an omission here.
            source = dashboard.upcoming
                .firstOrNull { it.workoutId == open.workoutId }
                ?.source,
            onDismiss = vm::closeSession,
            onRetry = vm::retryDetail,
            toast = toast,
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.historySection(
    history: FitnessHistoryState,
    onMore: () -> Unit,
    onRetry: () -> Unit,
    onOpen: (com.jarvis.app.data.apps.FitnessSessionDto) -> Unit,
) {
    itemsIndexed(history.sessions, key = { _, s -> "hist:${s.workoutId}" }) { index, session ->
        Spacer(Modifier.height(if (index == 0) 12.dp else CARD_GAP))
        FitnessHistoryCard(session = session, onOpen = { onOpen(session) })
    }

    when {
        history.loading -> item(key = "hist-loading") {
            Spacer(Modifier.height(14.dp))
            WaitingGlyph()
        }

        history.error != null -> item(key = "hist-error") {
            Spacer(Modifier.height(12.dp))
            InlineRetry(message = history.error, onRetry = onRetry)
        }

        // A cursor is the only thing that says another page exists; there is no total to count
        // down from, so the button appears exactly while `next_before` is non-null.
        history.nextBefore != null -> item(key = "hist-more") {
            Spacer(Modifier.height(CARD_GAP))
            LoadMoreButton(onClick = onMore)
        }

        history.loaded && history.sessions.isEmpty() -> item(key = "hist-empty") {
            EmptySection("No sessions logged yet.")
        }

        history.loaded && history.sessions.isNotEmpty() -> item(key = "hist-end") {
            Spacer(Modifier.height(10.dp))
            EndOfList("That's everything — ${history.sessions.size} sessions")
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.exercisesSection(
    state: FitnessExercisesState,
    visible: List<com.jarvis.app.data.apps.FitnessExerciseDto>,
    query: String,
    onQuery: (String) -> Unit,
    openExercise: String?,
    log: FitnessLogState,
    onToggle: (String) -> Unit,
    onRetryList: () -> Unit,
    onRetryLog: () -> Unit,
) {
    // The field is drawn even while the list is loading, so the section does not reflow the
    // moment the answer lands.
    item(key = "ex-search") {
        Spacer(Modifier.height(12.dp))
        SearchField(value = query, onValueChange = onQuery, placeholder = "Find an exercise")
    }

    when {
        state.loading -> item(key = "ex-loading") {
            Spacer(Modifier.height(20.dp))
            WaitingGlyph()
        }

        state.error != null -> item(key = "ex-error") {
            Spacer(Modifier.height(14.dp))
            InlineRetry(message = state.error, onRetry = onRetryList)
        }

        // Two different absences: nothing has ever been logged, versus nothing matched what was
        // typed. Collapsing them would tell a first-time reader their search failed.
        state.exercises.isEmpty() -> item(key = "ex-none") {
            EmptySection("No exercises logged yet.\nSay “log a deadlift set” in chat.")
        }

        visible.isEmpty() -> item(key = "ex-nomatch") {
            EmptySection("No exercise matches “${query.trim()}”.")
        }

        else -> items(visible, key = { "ex:${it.exerciseName}" }) { exercise ->
            Spacer(Modifier.height(CARD_GAP))
            FitnessExerciseCard(
                exercise = exercise,
                open = openExercise == exercise.exerciseName,
                log = log,
                onToggle = { onToggle(exercise.exerciseName) },
                onRetry = onRetryLog,
            )
        }
    }
}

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
 * A section with nothing in it. Says the absence in a sentence rather than leaving a gap — a
 * missing section reads as a load that half-finished.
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
private fun EndOfList(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        color = LocalJarvisColors.current.textQuaternary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** A failure inside a section that already has a header above it — so it does not take the
 * whole screen the way [com.jarvis.app.ui.components.ScreenNotice] does. */
@Composable
private fun InlineRetry(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            fontSize = 13.5.sp,
            color = LocalJarvisColors.current.textSecondary,
            textAlign = TextAlign.Center,
        )
        TextButton(onClick = onRetry) {
            Text("Try again", fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
private fun LoadMoreButton(onClick: () -> Unit) {
    val colors = LocalJarvisColors.current

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(MORE_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, colors.borderInput, MORE_SHAPE)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        // No count: the payload carries a cursor, not a total, so "load 20 more" would be
        // asserting a page size the agent is free to change.
        Text(
            text = "Load earlier sessions",
            fontSize = 13.5.sp,
            fontWeight = FontWeight.ExtraBold,
            color = colors.textSecondary,
        )
    }
}
