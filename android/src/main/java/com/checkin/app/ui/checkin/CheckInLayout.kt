package com.checkin.app.ui.checkin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.checkin.app.ui.components.SCREEN_GUTTER
import com.checkin.app.ui.components.Spacing
import kotlin.math.roundToInt

/**
 * The Check-In tab's column: [date], [gauge], [pill] and [sessions] over the [action], which stands
 * at the foot of the viewport whatever the font scale, the language or the open list ask for.
 * [pill] is null on a day with no sessions.
 *
 * What is above the action fills the height left to it, the free part split around the gauge. It is
 * measured at the size it really has: the gauge's mark gives way where the rest leaves it too little,
 * and the open list gets what remains ([sessionsLimit]), growing upward into the space around the
 * gauge, so opening it moves nothing under the user's thumb. Where that is still too little, the
 * list is whole and this part scrolls above the action.
 */
@Composable
internal fun CheckInLayout(
    date: @Composable () -> Unit,
    gauge: @Composable () -> Unit,
    pill: (@Composable () -> Unit)?,
    sessions: @Composable () -> Unit,
    action: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        ScrollingPart(
            date = date,
            gauge = gauge,
            pill = pill,
            sessions = sessions,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = SCREEN_GUTTER),
        )
        val gapAbove = if (pill != null) SESSIONS_TO_ACTION_GAP else 0.dp
        Box(modifier = Modifier.padding(start = SCREEN_GUTTER, end = SCREEN_GUTTER, top = gapAbove)) { action() }
    }
}

/** Everything above the action, fitted to the height the scroller it stands in passes down. */
@Composable
private fun ScrollingPart(
    date: @Composable () -> Unit,
    gauge: @Composable () -> Unit,
    pill: (@Composable () -> Unit)?,
    sessions: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(contents = listOf(date, gauge, pill ?: {}, sessions), modifier = modifier) { slots, constraints ->
        val loose = Constraints(maxWidth = constraints.maxWidth)
        fun measured(slot: List<Measurable>): Placeable? = slot.firstOrNull()?.measure(loose)
        val dateRow = measured(slots[DATE])
        val pillRow = measured(slots[PILL])

        val viewport = constraints.minHeight
        val leastAbove = GAUGE_GAP_ABOVE.roundToPx()
        val leastBelow = GAUGE_GAP_BELOW.roundToPx()
        val others = listOf(dateRow, pillRow).sumOf { it?.height ?: 0 }

        // The gauge gives way before the screen has to scroll, as far as it can.
        val gaugeBlock = slots[GAUGE].first().let { gauge ->
            val room = viewport - others - leastAbove - leastBelow
            gauge.measure(loose.copy(maxHeight = maxOf(room, gauge.minIntrinsicHeight(constraints.maxWidth))))
        }
        val fixed = others + gaugeBlock.height

        val ledger = slots[SESSIONS].firstOrNull()?.let { list ->
            val limit = sessionsLimit(
                room = viewport - fixed - leastAbove - leastBelow,
                whole = list.maxIntrinsicHeight(constraints.maxWidth),
                most = SESSION_LIST_MAX.roundToPx(),
                least = SESSION_LIST_MIN.roundToPx(),
            )
            list.measure(loose.copy(maxHeight = limit))
        }

        val gaps = gaugeGaps(viewport - fixed - (ledger?.height ?: 0), leastAbove, leastBelow)
        val columnWidth = constraints.maxWidth
        val columnHeight = fixed + (ledger?.height ?: 0) + gaps.above + gaps.below
        layout(columnWidth, columnHeight) {
            var y = 0
            fun stand(part: Placeable?, gapBelow: Int = 0) {
                if (part != null) {
                    part.place(Alignment.CenterHorizontally.align(part.width, columnWidth, layoutDirection), y)
                    y += part.height
                }
                y += gapBelow
            }
            stand(dateRow, gapBelow = gaps.above)
            stand(gaugeBlock, gapBelow = gaps.below)
            stand(pillRow)
            stand(ledger)
        }
    }
}

// The slots, in the order the column stands them.
private const val DATE = 0
private const val GAUGE = 1
private const val PILL = 2
private const val SESSIONS = 3

/**
 * The height an open session list may take, its gap below the pill included: the [room] left once
 * everything else is paid for, up to [most], past which it scrolls inside itself. When that would show
 * less than [least] of a list that needs more, it is [whole] and the screen scrolls instead.
 */
internal fun sessionsLimit(room: Int, whole: Int, most: Int, least: Int): Int {
    val offered = minOf(room, most)
    return if (offered < minOf(whole, least)) whole else offered
}

/** The space above the gauge and below it. */
internal data class GaugeGaps(val above: Int, val below: Int)

/**
 * [free] height split around the gauge 0.6 to 1, which drops it roughly 15% of the viewport from the
 * top and leaves the action sitting in the thumb arc; never less than the two least gaps together,
 * which is what a screen that scrolls has.
 */
internal fun gaugeGaps(free: Int, leastAbove: Int, leastBelow: Int): GaugeGaps {
    if (free <= leastAbove + leastBelow) return GaugeGaps(leastAbove, leastBelow)
    val above = (free * ABOVE_WEIGHT / (ABOVE_WEIGHT + BELOW_WEIGHT)).roundToInt()
    return GaugeGaps(above, free - above)
}

private const val ABOVE_WEIGHT = 0.6f
private const val BELOW_WEIGHT = 1f

/** The least space above and below the gauge, a scrolling screen's. */
private val GAUGE_GAP_ABOVE = Spacing.S
private val GAUGE_GAP_BELOW = Spacing.M

private val SESSIONS_TO_ACTION_GAP = Spacing.M

/**
 * The most an expanded list may claim, its [Spacing.S] gap below the pill included. Each session is a
 * tile of one caption line (16dp) with 8dp and the row's own [Spacing.Xs] above and
 * below, 40dp, the tiles [Spacing.Xxs] apart: four rows show whole (176dp with the fifth's gap) and about
 * half of a fifth, so a longer day's cut reads as more to scroll rather than as a stray rule.
 */
private val SESSION_LIST_MAX = 200.dp

/** Below this an expanded list shows two rows at most, so the whole screen scrolls instead. */
private val SESSION_LIST_MIN = 96.dp
