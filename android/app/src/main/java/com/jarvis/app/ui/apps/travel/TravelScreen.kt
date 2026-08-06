package com.jarvis.app.ui.apps.travel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jarvis.app.JarvisApplication
import com.jarvis.app.data.apps.TravelTripDto
import com.jarvis.app.ui.apps.AppHeader
import com.jarvis.app.ui.apps.AppNotice
import com.jarvis.app.ui.apps.AppScreenArgs
import com.jarvis.app.ui.apps.AppSpinner
import com.jarvis.app.ui.theme.LocalJarvisColors

private val CARD_SHAPE = RoundedCornerShape(20.dp)
private val CARD_BORDER_WIDTH = 1.dp
private val PILL_SHAPE = RoundedCornerShape(50)
private val PILL_BORDER_WIDTH = 1.dp
private val PILL_DASH_LENGTH = 3.dp
private val PILL_DASH_GAP = 2.dp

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
            // Fixed for the whole screen: the app's identity never moves, only the tagline
            // beneath it, and that tagline names the app rather than today's trip — a
            // subtitle stating trip facts would say twice what the card beneath it says
            // once, and would claim a trip exists on the one day there isn't one.
            AppHeader(
                icon = args.icon,
                name = args.name,
                subtitle = args.tagline,
                onBack = args.onBack,
            )

            // Until a tile has arrived once, waiting and failing both take everything below
            // the header — there is no card yet to keep on screen around the notice, the
            // same reasoning MemoryListScreen applies to its own pinned row and folder
            // header.
            if (!everLoaded) {
                TravelStateNotice(state, onRetry = vm::retry, modifier = Modifier.fillMaxSize())
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    val loaded = state as? TravelUiState.Loaded
                    if (loaded != null) {
                        // `trip == null` is a real, legitimate answer — no trip pinned —
                        // and drawing nothing for it here is deliberate: what an honest
                        // no-trip state should say is a real design question, not one to
                        // invent inline.
                        loaded.tile.trip?.let { trip ->
                            TripCard(trip, modifier = Modifier.padding(16.dp))
                        }
                    } else {
                        TravelStateNotice(state, onRetry = vm::retry, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}

/**
 * What the screen says when it has no trip data to show — waiting, silence, or failure.
 * `Loaded` draws nothing here; the caller supplies the card instead.
 */
@Composable
private fun TravelStateNotice(
    state: TravelUiState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        TravelUiState.Loading -> AppSpinner(modifier = modifier)

        TravelUiState.TimedOut -> AppNotice(
            // Never "you have no trip": the agent's silence is not an empty itinerary, and
            // reading it as one invents a fact about the trip.
            title = "Jarvis didn't answer",
            body = "It may be busy or offline. Your trip is still there.",
            onRetry = onRetry,
            modifier = modifier,
        )

        is TravelUiState.Failed -> AppNotice(
            title = "Couldn't open travel",
            body = state.message,
            onRetry = onRetry,
            modifier = modifier,
        )

        is TravelUiState.Loaded -> Unit
    }
}

/**
 * Two lines: the trip's name and its status, then when it runs and where. No device clock
 * anywhere in here — every figure on the card comes from the payload (see
 * [statusPillText]/[tripSubtitle]).
 */
@Composable
private fun TripCard(trip: TravelTripDto, modifier: Modifier = Modifier) {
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
 * A dashed hairline, since `Modifier.border` draws only solid strokes. The corner radius is
 * read from the pill's own measured size at draw time rather than a fixed value, so it
 * always matches [PILL_SHAPE]'s stadium regardless of how wide the pill's text makes it —
 * the same computation [RoundedCornerShape]'s own `percent` form does. Inset by half the
 * stroke width so the dash sits fully inside the pill's bounds instead of being clipped.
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
