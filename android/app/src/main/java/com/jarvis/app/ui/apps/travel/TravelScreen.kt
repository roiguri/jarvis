package com.jarvis.app.ui.apps.travel

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.em
import com.jarvis.app.R
import com.jarvis.app.data.apps.TravelDayDto
import com.jarvis.app.data.apps.TravelItemDto
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jarvis.app.JarvisApplication
import com.jarvis.app.data.apps.TravelTripDto
import com.jarvis.app.ui.apps.AppChipStrip
import com.jarvis.app.ui.apps.AppHeader
import com.jarvis.app.ui.shortcuts.MiniAppPinShortcutButton
import com.jarvis.app.ui.apps.AppNotice
import com.jarvis.app.ui.apps.AppScreenArgs
import com.jarvis.app.ui.apps.AppStateNotice
import com.jarvis.app.ui.apps.CompactPill
import com.jarvis.app.ui.components.ActionToastHost
import com.jarvis.app.ui.components.SegmentedSwitch
import com.jarvis.app.ui.components.ToastAction
import com.jarvis.app.ui.components.dashedBorder
import com.jarvis.app.ui.components.rememberActionToastState
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CARD_RADIUS = 20.dp
private val CARD_SHAPE = RoundedCornerShape(CARD_RADIUS)
private val CARD_BORDER_WIDTH = 1.dp
private val PILL_SHAPE = RoundedCornerShape(50)
private val PILL_BORDER_WIDTH = 1.dp
private val PILL_DASH_LENGTH = 3.dp
private val PILL_DASH_GAP = 2.dp
private val CHIP_RADIUS = 12.dp
private val EMPTY_DAY_RADIUS = 18.dp

/**
 * What a day chip is built from — the two line heights it stacks, and the padding around them.
 *
 * Named because [chipDrawnHeight] measures the chip from exactly these, so the pinned control can
 * be the same height as the days without either one being a number somebody guessed. A literal
 * here would go stale the moment a line height changed and nobody thought about the control.
 */
private val CHIP_LABEL_LINE_HEIGHT = 16.25.sp
private val CHIP_DATE_LINE_HEIGHT = 13.65.sp
private val CHIP_PADDING_TOP = 7.dp
private val CHIP_PADDING_BOTTOM = 8.dp

/**
 * The height the pinned control falls back to until a day chip has reported its own.
 *
 * **Only ever a seed for the first frame.** Two figures were tried here and both were wrong on a
 * real device — a flat 45 dp, then the two line heights plus the padding — because what a `Text`
 * lays out to is the text engine's answer, not arithmetic anyone can do from the style. So the
 * control is sized by [DayChip]'s measured height instead, and this is what it draws before the
 * first measurement arrives.
 */
@Composable
private fun chipHeightSeed(): Dp =
    with(LocalDensity.current) { CHIP_LABEL_LINE_HEIGHT.toDp() + CHIP_DATE_LINE_HEIGHT.toDp() } +
        CHIP_PADDING_TOP + CHIP_PADDING_BOTTOM

/**
 * Today's ring stands off the chip rather than hugging it. The gap is what makes it read:
 * tight to the edge it would vanish into the selected fill, and without the offset it would
 * be mistaken for the unselected chip's own hairline.
 */
private val TODAY_RING_WIDTH = 1.5.dp
private val TODAY_RING_GAP = 2.dp

/** CLAUDE.md's floor, named where it is spent rather than left as a bare number. */
internal val MIN_TOUCH_TARGET = 48.dp

private val ROW_GAP = 10.dp
private val TIMELINE_BOTTOM_SPACE = 24.dp
private val STRIP_PADDING = PaddingValues(horizontal = 14.dp)

private val TAB_LABELS = listOf("Itinerary", "Wishlist")

/**
 * The travel app: the current trip, as `tile` answers it.
 *
 * One query, no navigation — unlike memory there is no tree to descend into, so this is a
 * single screen rather than a picker over a reader.
 */
@Composable
fun TravelApp(args: AppScreenArgs) {
    val container = (LocalContext.current.applicationContext as JarvisApplication).container
    val vm: TravelViewModel = viewModel(
        key = "travel:${args.ns}",
        factory = TravelViewModel.factory(
            container.sessionRepository,
            container.appQueryClient,
            args.ns,
        ),
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val everLoaded by vm.everLoaded.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()

    val toast = rememberActionToastState()
    LaunchedEffect(vm) {
        vm.refreshErrors.collect { message ->
            toast.show(
                message = message,
                action = ToastAction("Retry") { vm.retry() },
            )
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        // Fixed for the whole screen: the app's identity never moves, only the tagline
        // beneath it, and that tagline names the app rather than today's trip — a
        // subtitle stating trip facts would say twice what the card beneath it says
        // once, and would claim a trip exists on the one day there isn't one. The bar consumes
        // the top inset itself, so it runs under the status bar rather than starting below it —
        // see [AppHeader]. That is why this column asks only for horizontal.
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
                val loaded = state as? TravelUiState.Loaded
                val trip = loaded?.tile?.trip
                val days = loaded?.let { inWindowDays(it.tile.days) }.orEmpty()

                // Keyed on the position, which is the only thing the default turns on: a trip that
                // gains dates re-opens on the itinerary it now has, while any refetch that leaves
                // the trip where it was keeps whichever tab was chosen by hand.
                var tab by rememberSaveable(trip?.position) {
                    mutableStateOf(defaultTravelTab(trip?.position))
                }

                // Keyed on the days themselves, not on first composition: a refetch that changes
                // the trip must not leave the strip pointing at a day index from the old one.
                var selectedDay by rememberSaveable(days.size) {
                    mutableIntStateOf(trip?.let { defaultDayIndex(days, it.position) } ?: 0)
                }

                // Not keyed on anything: which lens you last read the trip through is a preference for
                // the visit, and a refetch that leaves you where you were should not put the day view
                // back under you.
                var lens by rememberSaveable { mutableStateOf(TravelLens.ITINERARY) }

                // The pinned toggle chip's own drawn height, kept here rather than inside Itinerary so
                // it survives the lens swap: the overview draws the same control and must match the
                // size the day strip measured, not fall back to its own seed the moment that strip is
                // gone. Not saved across process death, same reasoning as before — a restored figure
                // from a different font scale or density would be worse than none; until it is
                // measured again both this and the overview's copy fall back to the same seed, so
                // neither ever disagrees with the other.
                var chipDrawnHeightPx by remember { mutableIntStateOf(0) }

                // Until a tile has arrived once, waiting and failing both take everything below
                // the header — there is no card yet to keep on screen around the notice, the
                // same reasoning MemoryListScreen applies to its own pinned row and folder
                // header.
                if (!everLoaded) {
                    TravelStateNotice(state, onRetry = vm::retry, modifier = Modifier.fillMaxSize())
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (loaded == null) {
                            TravelStateNotice(state, onRetry = vm::retry, modifier = Modifier.fillMaxSize())
                        } else if (trip == null) {
                            NoTrip(modifier = Modifier.padding(start = 14.dp, top = 12.dp, end = 14.dp))
                        } else {
                            val showingOverview =
                                tab == TravelTab.ITINERARY && lens == TravelLens.OVERVIEW && days.isNotEmpty()
                            val landscape = LocalConfiguration.current.orientation ==
                                Configuration.ORIENTATION_LANDSCAPE

                            // The card is fixed furniture in portrait, where there is height to spare.
                            // Laid on its side there is not: seven rows of a week need the card's own
                            // ~99 dp more than the trip needs naming twice, and the grid is one back
                            // press from the card either way.
                            if (!(showingOverview && landscape)) {
                                TripCard(
                                    trip = trip,
                                    tab = tab,
                                    onTabChange = { tab = it },
                                    modifier = Modifier.padding(start = 14.dp, top = 12.dp, end = 14.dp),
                                )
                            }
                            when (tab) {
                                TravelTab.ITINERARY ->
                                    if (days.isEmpty()) {
                                        NoDays(modifier = Modifier.padding(horizontal = 14.dp))
                                    } else if (lens == TravelLens.OVERVIEW) {
                                        TravelOverview(
                                            days = days,
                                            lodging = loaded.tile.lodging,
                                            // The lens is a way of reading one trip, so opening a day
                                            // moves the strip's selection rather than carrying a day
                                            // of its own back to it.
                                            onOpenDay = { index ->
                                                selectedDay = index
                                                lens = TravelLens.ITINERARY
                                            },
                                            onExit = { lens = TravelLens.ITINERARY },
                                            chipDrawnHeightPx = chipDrawnHeightPx,
                                        )
                                    } else {
                                        Itinerary(
                                            days = days,
                                            selectedDay = selectedDay,
                                            onSelectDay = { selectedDay = it },
                                            lodging = loaded.tile.lodging,
                                            onOpenOverview = { lens = TravelLens.OVERVIEW },
                                            chipDrawnHeightPx = chipDrawnHeightPx,
                                            onChipDrawnHeightChanged = { chipDrawnHeightPx = it },
                                        )
                                    }
                                TravelTab.WISHLIST -> TravelWishlist(
                                    groups = loaded.tile.wishlist,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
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
 * The day strip, the day's own line, and what that day holds.
 *
 * The strip is every day *inside* the trip window; a day an item merely touches from outside
 * is filtered out upstream, so nothing here has to reason about a `Day 0`.
 */
@Composable
private fun Itinerary(
    days: List<TravelDayDto>,
    selectedDay: Int,
    lodging: List<TravelItemDto>,
    onSelectDay: (Int) -> Unit,
    onOpenOverview: () -> Unit,
    chipDrawnHeightPx: Int,
    onChipDrawnHeightChanged: (Int) -> Unit,
) {
    val colors = LocalJarvisColors.current
    val day = days.getOrNull(selectedDay) ?: return

    // Keyed on the day, so moving along the strip closes a drawer belonging to the day you
    // just left rather than re-labelling it under the new one.
    var untimedOpen by rememberSaveable(day.date) { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        AppChipStrip(
            items = days,
            selectedIndex = selectedDay,
            modifier = Modifier.padding(top = 6.dp),
            contentPadding = STRIP_PADDING,
            leading = {
                OverviewToggleChip(inOverview = false, onClick = onOpenOverview, drawnHeightPx = chipDrawnHeightPx)
            },
        ) { chipDay, index, selected ->
            DayChip(
                day = chipDay,
                selected = selected,
                onClick = { onSelectDay(index) },
                onDrawnHeight = { height ->
                    // Every visible chip reports the same figure; taking it only when it changes
                    // keeps a scroll from recomposing the control on each one.
                    if (height > 0 && height != chipDrawnHeightPx) onChipDrawnHeightChanged(height)
                },
            )
        }

        // Between the strip and the scroll, and outside both: what has no moment is the day's
        // frame, and an address you may need at any scroll position should not scroll away.
        TravelDayFrame(
            day = day,
            days = days,
            lodging = lodging,
            modifier = Modifier.padding(start = 14.dp, top = 10.dp, end = 14.dp, bottom = 11.dp),
        )

        val untimed = remember(day) { untimedItems(day) }

        // The pill sits on the meta line rather than in the scroll, because what it opens is
        // the day's, not any one row's — and the line already states what the day holds.
        // Its own 48 dp box is what sets this row's height, so the text's vertical padding
        // is dropped when it is present rather than stacking with it.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp),
        ) {
            Text(
                text = dayMetaText(day),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.06.em,
                color = colors.textTertiary,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = if (untimed.isEmpty()) 10.dp else 0.dp),
            )
            if (untimed.isNotEmpty()) {
                CompactPill(
                    text = untimedPillText(untimed.size),
                    onClick = { untimedOpen = true },
                    colors = colors,
                    // A control's own tone, not a caption's: at the meta line's weight this pill
                    // would read as more of the line it sits on rather than as something to tap.
                    contentColor = colors.iconPrimary,
                    trailingIcon = R.drawable.ic_chevron_up,
                )
            }
        }

        if (isDayEmpty(day)) {
            EmptyDay(day, modifier = Modifier.padding(horizontal = 14.dp))
        } else {
            val items = remember(day) { scheduleOrder(day.items) }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                // The last card would otherwise stop flush at the window's edge, which reads as
                // the day being cut off rather than finished.
                contentPadding = PaddingValues(bottom = TIMELINE_BOTTOM_SPACE),
            ) {
                itemsIndexed(items, key = { _, it -> it.entryId }) { index, item ->
                    TravelTimelineRow(
                        item = item,
                        drawLineAbove = index > 0,
                        drawLineBelow = index < items.lastIndex,
                        bottomGap = ROW_GAP,
                        modifier = Modifier.padding(horizontal = 14.dp),
                    )
                }
            }
        }

        // Composed only while open: the sheet brings its own window, so leaving it in the tree
        // dismissed would run its state machine and its scrim on every day the strip visits.
        if (untimedOpen && untimed.isNotEmpty()) {
            TravelUntimedSheet(
                day = day,
                items = untimed,
                onDismiss = { untimedOpen = false },
            )
        }
    }
}

/**
 * A day in the strip: which day of the trip, and its date.
 *
 * **Two marks, one fact each.** Selection is the fill; *today* is a ring standing off the
 * chip's edge, and the ring is the same ink whether or not the chip is selected. The gap
 * between chip and ring is what makes it read — a border tight to the edge would vanish
 * into the selected fill, and without the gap it would look like the unselected chip's own
 * hairline.
 */
@Composable
private fun DayChip(
    day: TravelDayDto,
    selected: Boolean,
    onClick: () -> Unit,
    onDrawnHeight: (Int) -> Unit,
) {
    val colors = LocalJarvisColors.current
    val background = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surface
    val interactions = remember { MutableInteractionSource() }

    // The chip draws ~45 dp, so the target is an unpainted box around it and the press feedback is
    // put back on the drawn shape by hand. Growing the chip itself instead would work here and is
    // still wrong: the strip is a row, so the shortfall is vertical, and 3 dp of extra ink on every
    // chip would be paid to fix a gap that costs nothing to add invisibly.
    Box(
        modifier = Modifier
            .clickable(interactionSource = interactions, indication = null, onClick = onClick)
            .heightIn(min = MIN_TOUCH_TARGET)
            .wrapContentHeight(Alignment.CenterVertically),
    ) {
        Column(
            modifier = Modifier
                .then(
                    if (day.isToday) {
                        Modifier.border(
                            width = TODAY_RING_WIDTH,
                            color = colors.travelTodayRing,
                            shape = RoundedCornerShape(CHIP_RADIUS + TODAY_RING_GAP),
                        )
                    } else {
                        Modifier
                    },
                )
                // Outside the condition, so the ring's room is reserved on every chip and only
                // *painted* on today. Inside it, today's chip measured larger than the rest and a
                // lazy row takes its height from the tallest item it is showing — so the whole
                // strip, and everything under it, moved as today scrolled into view.
                .padding(TODAY_RING_GAP)
                // Reported from here, inside the ring's reserved gap and outside the clip, so what
                // travels is the size of the shape that is actually drawn.
                .onSizeChanged { onDrawnHeight(it.height) }
                .clip(RoundedCornerShape(CHIP_RADIUS))
                .background(background)
                .border(
                    CARD_BORDER_WIDTH,
                    if (selected) MaterialTheme.colorScheme.onBackground else colors.borderCard,
                    RoundedCornerShape(CHIP_RADIUS),
                )
                // On the clipped shape, not the box: the ring is outside the clip, and a ripple
                // that included it would paint over the one thing marking today.
                .indication(interactions, ripple())
                .widthIn(min = 64.dp)
                .padding(
                    start = 11.dp,
                    top = CHIP_PADDING_TOP,
                    end = 11.dp,
                    bottom = CHIP_PADDING_BOTTOM,
                ),
        ) {
            Text(
                text = dayChipLabel(day),
                fontSize = 13.sp,
                lineHeight = CHIP_LABEL_LINE_HEIGHT,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.2).sp,
                color = if (selected) {
                    MaterialTheme.colorScheme.surface
                } else {
                    MaterialTheme.colorScheme.onBackground
                },
            )
            Text(
                text = shortDate(day.date),
                fontSize = 10.5.sp,
                lineHeight = CHIP_DATE_LINE_HEIGHT,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) colors.travelChipSelectedDateText else colors.textTertiary,
                maxLines = 1,
            )
        }
    }
}

/**
 * The way into the overview and back out of it, pinned at the head of the day strip in either
 * direction — the same control, the same spot, so there is never a second place to look for the
 * exit that isn't the one that opened it.
 *
 * **It sits where the question comes up.** You reach for the whole trip while sliding along the
 * days looking for one, so the control cannot be something that scrolls off the left edge with
 * them — it costs its width for the life of the strip, and that is what it buys.
 *
 * **The mark carries it alone**, and names which way it goes: a calendar grid where tapping opens
 * the overview, a single day where tapping leaves it. A word under the mark stacked taller than
 * the day chip beside it and spent strip width the days want back; the description is what says
 * the same thing to anyone not reading the shape. It is square, so the width it costs is the
 * height the strip already has.
 *
 * The drawn chip is under the touch floor, so the target is an unpainted box around it and the
 * ripple is put back on the clipped shape by hand.
 */
@Composable
internal fun OverviewToggleChip(inOverview: Boolean, onClick: () -> Unit, drawnHeightPx: Int) {
    val colors = LocalJarvisColors.current
    val interactions = remember { MutableInteractionSource() }
    val seed = chipHeightSeed()
    val drawnHeight = if (drawnHeightPx > 0) {
        with(LocalDensity.current) { drawnHeightPx.toDp() }
    } else {
        seed
    }
    Box(
        modifier = Modifier
            .clickable(interactionSource = interactions, indication = null, onClick = onClick)
            .heightIn(min = MIN_TOUCH_TARGET)
            .wrapContentHeight(Alignment.CenterVertically),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                // The same room every day chip reserves for the today ring. Nothing is ever drawn
                // in it here, and it is spent anyway: without it this chip's drawn square sits
                // 4 dp larger than the ones beside it and the strip is uneven again.
                .padding(TODAY_RING_GAP)
                .size(drawnHeight)
                .clip(RoundedCornerShape(CHIP_RADIUS))
                .background(MaterialTheme.colorScheme.surface)
                .border(CARD_BORDER_WIDTH, colors.borderCard, RoundedCornerShape(CHIP_RADIUS))
                .indication(interactions, ripple()),
        ) {
            Icon(
                painter = painterResource(
                    if (inOverview) R.drawable.ic_travel_day_view else R.drawable.ic_travel_calendar,
                ),
                contentDescription = overviewToggleDescription(inOverview),
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

/**
 * The panel every deliberately-empty state on this screen draws.
 *
 * The dashed edge is the whole argument: blank space cannot tell *nothing here* from *failed
 * to load*, and one of those would be a lie about the trip. [radius] and the two sizes are the
 * caller's because the panel stands in for something different each time, and it should carry
 * the weight of whatever it replaces — a card in one place, a day's timeline in another.
 */
@Composable
private fun EmptyPanel(
    @DrawableRes icon: Int,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    radius: Dp = EMPTY_DAY_RADIUS,
    iconSize: Dp = 26.dp,
    titleSize: TextUnit = 16.5.sp,
) {
    val colors = LocalJarvisColors.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .fillMaxWidth()
            .dashedBorder(colors.travelEmptyDayBorder, CARD_BORDER_WIDTH, radius)
            .padding(start = 22.dp, top = 34.dp, end = 22.dp, bottom = 30.dp),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = colors.travelEmptyDayIcon,
            modifier = Modifier.size(iconSize),
        )
        Text(
            text = title,
            fontSize = titleSize,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.25).sp,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp),
        )
        Text(
            text = subtitle,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** A day with nothing on it. */
@Composable
private fun EmptyDay(day: TravelDayDto, modifier: Modifier = Modifier) {
    EmptyPanel(
        icon = R.drawable.ic_travel_calendar,
        title = emptyDayTitle(day),
        subtitle = emptyDaySubtitle(day),
        modifier = modifier.padding(top = 4.dp),
    )
}

/**
 * No trip pinned. An answer, not a failure — which is why it draws where the trip card would
 * have been, at the card's own radius, rather than borrowing the centred notice a silent agent
 * gets. Nothing here offers a retry: there is nothing to retry.
 *
 * One wording, though the payload could describe two situations. Nothing on this side knows
 * whether a trip ever existed, so "no trips yet" would be a claim about a history the screen
 * cannot see.
 */
@Composable
private fun NoTrip(modifier: Modifier = Modifier) {
    EmptyPanel(
        icon = R.drawable.ic_travel_no_trip,
        title = "Nothing on the calendar",
        subtitle = "When Jarvis opens a trip for you, it lands here.",
        modifier = modifier,
        radius = CARD_RADIUS,
        iconSize = 28.dp,
        titleSize = 19.sp,
    )
}

/**
 * A trip with no days at all, which only a trip with no dates can be: a day span is seeded
 * from the trip's start date, so one that has dates always yields at least its own window
 * whether it is ahead, under way or long over.
 *
 * The copy says what the *tab* lacks, never "no dates" — the card two lines above already says
 * that, and stating one absence twice is the pairing rule the status pill follows.
 */
@Composable
private fun NoDays(modifier: Modifier = Modifier) {
    EmptyPanel(
        icon = R.drawable.ic_travel_calendar,
        title = "Nothing to schedule yet",
        subtitle = "The days appear once this trip has dates.",
        modifier = modifier.padding(top = 12.dp),
    )
}

/** `Loaded` has no notice: the caller supplies the card instead. */
private fun TravelUiState.notice(): AppNotice? = when (this) {
    TravelUiState.Loading -> AppNotice.Loading
    TravelUiState.TimedOut -> AppNotice.TimedOut
    is TravelUiState.Failed -> AppNotice.Failed(message)
    is TravelUiState.Loaded -> null
}

@Composable
private fun TravelStateNotice(
    state: TravelUiState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    state.notice()?.let {
        AppStateNotice(
            notice = it,
            app = "travel",
            stillThere = "Your trip is still there.",
            onRetry = onRetry,
            modifier = modifier,
        )
    }
}

/**
 * Two lines: the trip's name and its status, then when it runs and where. No device clock
 * anywhere in here — every figure on the card comes from the payload (see
 * [statusPillText]/[tripSubtitle]).
 */
@Composable
private fun TripCard(
    trip: TravelTripDto,
    tab: TravelTab,
    onTabChange: (TravelTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .background(MaterialTheme.colorScheme.surface)
            .border(CARD_BORDER_WIDTH, colors.borderCard, CARD_SHAPE)
            .padding(start = 17.dp, top = 14.dp, end = 17.dp, bottom = 15.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = trip.destination,
                fontSize = 23.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.7).sp,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            StatusPill(trip, modifier = Modifier.padding(start = 9.dp))
        }
        // A Row, not a bare Text: the itinerary/wishlist toggle lands beside the dates
        // here, and building this as a row now is what keeps that from being a relayout.
        Row(
            modifier = Modifier.padding(top = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = tripSubtitle(trip),
                fontSize = 13.sp,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            SegmentedSwitch(
                options = TAB_LABELS,
                selectedIndex = TravelTab.entries.indexOf(tab),
                onSelect = { onTabChange(TravelTab.entries[it]) },
            )
        }
    }
}

/**
 * The trip's status, over its four states: text only, no dot or ring in any of them. The
 * four strings already say which state it is, and a mark that would appear on only two of
 * the four is a second, weaker way of saying the same thing.
 *
 * "Finished" dims its badge alone; the title and subtitle beside it read like any other
 * trip's, which is the whole of what "dims its badge only" means in code.
 *
 * The two neutral states are deliberately not the same treatment: `after` is a subtle
 * *filled* chip with a solid hairline, `undated` is unfilled with a *dashed* one — one trip
 * is over, the other was never scheduled at all, and the dash is what carries "provisional".
 */
@Composable
private fun StatusPill(trip: TravelTripDto, modifier: Modifier = Modifier) {
    val colors = LocalJarvisColors.current
    val text = statusPillText(trip)
    // `position` is a closed set enforced agent-side; an unrecognised value has no honest
    // pill to draw, so none is drawn rather than guessing at one.
    if (text.isEmpty()) return

    val shaped = modifier.clip(PILL_SHAPE)
    val (styled, foreground) = when (trip.position) {
        TravelTripDto.POSITION_DURING ->
            shaped.background(colors.travelDuringSurface) to colors.onSuccessSurface
        TravelTripDto.POSITION_BEFORE ->
            shaped.background(colors.travelBeforeSurface) to colors.onAccentSurface
        TravelTripDto.POSITION_AFTER ->
            shaped
                .background(colors.travelAfterSurface)
                .border(PILL_BORDER_WIDTH, colors.travelAfterBorder, PILL_SHAPE) to colors.textSecondary
        // `undated`, or — unreachable, since an unrecognised position already returned
        // above — a guard that falls back to the same unfilled, dashed treatment.
        else ->
            shaped.dashedPillBorder(colors.travelUndatedBorder, PILL_BORDER_WIDTH) to colors.textSecondary
    }

    Text(
        text = text,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.23.sp, // .02em of the pill's own 11.5sp
        color = foreground,
        maxLines = 1,
        modifier = styled.padding(horizontal = 11.dp, vertical = 5.dp),
    )
}

/**
 * The stadium counterpart of [dashedBorder]: the corner radius is read from the pill's own
 * measured size at draw time rather than a fixed value, so it always matches [PILL_SHAPE]'s
 * stadium regardless of how wide the pill's text makes it — the same computation
 * [RoundedCornerShape]'s own `percent` form does. Inset by half the stroke width so the dash
 * sits fully inside the pill's bounds instead of being clipped.
 */
private fun Modifier.dashedPillBorder(color: Color, width: Dp): Modifier = drawBehind {
    val strokeWidthPx = width.toPx()
    val inset = strokeWidthPx / 2f
    val radius = (size.minDimension - strokeWidthPx) / 2f
    drawRoundRect(
        color = color,
        topLeft = Offset(inset, inset),
        size = Size(size.width - strokeWidthPx, size.height - strokeWidthPx),
        cornerRadius = CornerRadius(radius, radius),
        style = Stroke(
            width = strokeWidthPx,
            pathEffect = PathEffect.dashPathEffect(
                floatArrayOf(PILL_DASH_LENGTH.toPx(), PILL_DASH_GAP.toPx()),
            ),
        ),
    )
}
