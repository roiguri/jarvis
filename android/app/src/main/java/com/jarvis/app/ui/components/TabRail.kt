package com.jarvis.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarvis.app.ui.theme.LocalJarvisColors

private val RAIL_HEIGHT = 2.5.dp
private val RAIL_SHAPE = RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)
private val TAB_GAP = 20.dp
private val STRIP_PADDING = 14.dp

/**
 * The label's own height plus its rail comes to well under the 48 dp floor, so the tab is drawn
 * at its natural size inside a taller box and the slack is spent **above** it — which is empty
 * strip either way, and keeps the rail on the divider where it belongs.
 */
private val TAB_HEIGHT = 48.dp
private val LABEL_TOP_PADDING = 11.dp
private val LABEL_RAIL_GAP = 9.dp

/**
 * A row of text tabs over a shared underline — one selected, the rest waiting.
 *
 * **The rail is the selection and the only mark of it**, beside the label's own weight and ink.
 * Nothing fills, nothing outlines: a tab is a place you are, and a filled tab competes with
 * whatever the tabs are filtering.
 *
 * **The 48 dp target is the box, never the tab** — put the height on the tab and the rail leaves
 * the divider it belongs on. The slack is spent above the label, where the strip is empty anyway.
 *
 * **There is no indication at all, and that is the design's call rather than the touch-target
 * rule being half-missed.** A tab has no fill and no outline to ripple onto, so any indication is
 * a bare rectangle over text — which is exactly the block of ink the rule's second half exists to
 * prevent, and moving it "back onto the control" has nowhere to land. The feedback is the
 * selection itself: weight, ink and rail all change on the same frame, which is immediate and
 * unmistakable. So `indication = null` here is the whole answer, not half of one.
 *
 * Horizontally scrollable, and deliberately **without** scroll-into-view: a tab row is short and
 * read left to right, so moving it under the reader costs more than the reach it saves. That is
 * the opposite call from a date strip, where the selection can be weeks along.
 */
@Composable
fun TabRail(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalJarvisColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(TAB_GAP),
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = STRIP_PADDING),
        ) {
            labels.forEachIndexed { index, label ->
                Tab(
                    label = label,
                    selected = index == selectedIndex,
                    onClick = { onSelect(index) },
                )
            }
        }
        // Under the rails rather than behind them: the selected tab's rail sits *on* this line,
        // which is what makes the row read as one surface with one tab lifted out of it.
        HorizontalDivider(color = colors.borderDivider)
    }
}

@Composable
private fun Tab(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalJarvisColors.current
    val interactions = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .clickable(
                interactionSource = interactions,
                indication = null,
                onClick = onClick,
            )
            .heightIn(min = TAB_HEIGHT),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            // **The rail's width comes from here, and without it there is no rail.** A scrolling
            // row hands its children an unbounded width, and `fillMaxWidth` against an unbounded
            // constraint fills nothing — the underline measured to zero and simply never drew.
            // The intrinsic pins the column to the label it belongs to, which is what the rail
            // then spans.
            modifier = Modifier.width(IntrinsicSize.Max),
        ) {
            Text(
                text = label,
                fontSize = 15.sp,
                // The weight step is half the selection mark and does the work at a glance; the
                // rail confirms it. Both change together so neither has to carry it alone.
                fontWeight = if (selected) FontWeight.Black else FontWeight.Bold,
                letterSpacing = (-0.3).sp,
                lineHeight = 15.sp,
                color = if (selected) MaterialTheme.colorScheme.onBackground else colors.textTertiary,
                modifier = Modifier.padding(top = LABEL_TOP_PADDING, bottom = LABEL_RAIL_GAP),
            )
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(RAIL_HEIGHT)
                    .clip(RAIL_SHAPE)
                    .background(
                        if (selected) MaterialTheme.colorScheme.onBackground else Color.Transparent,
                    ),
            )
        }
    }
}
