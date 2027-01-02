package com.checkin.app.ui.history

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeMeasureScope
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import com.checkin.app.ui.components.CONTENT_MAX_WIDTH
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.theme.LocalTimePatterns
import java.time.YearMonth

/**
 * [content] given the height of a day cell that lets [month]'s grid fit the viewport with the
 * [monthHeading], the weekday row and the day slot below it, all at whatever size the font scale and the
 * language make them.
 *
 * The cells have to be sized before the slot is laid out, so what the grid shares the viewport with is
 * measured first from copies that are never placed: nothing draws them, taps them or reads them out.
 * The slot's room is its tallest state's in [daySlotStates], never the selected day's, so the calendar
 * does not resize when a day is tapped. With [twoPane] the slot has a pane of its own and costs the
 * grid nothing.
 */
@Composable
internal fun HistoryLayout(
    month: YearMonth,
    twoPane: Boolean,
    contentPadding: PaddingValues,
    monthHeading: @Composable () -> Unit,
    daySlotStates: List<@Composable () -> Unit>,
    content: @Composable (cellHeight: Dp) -> Unit,
) {
    val weekRows = weekRowsIn(month, LocalTimePatterns.current.locale)
    SubcomposeLayout { constraints ->
        val gutters = contentPadding.calculateStartPadding(layoutDirection) +
            contentPadding.calculateEndPadding(layoutDirection)
        val width = constraints.maxWidth.toDp()
        val column = if (twoPane) (width - gutters - PANE_GAP) / 2 else minOf(width, CONTENT_MAX_WIDTH) - gutters
        val probe = Constraints(maxWidth = column.roundToPx().coerceAtLeast(0))

        val cellHeight = calendarCellHeight(
            available = constraints.maxHeight.toDp() -
                contentPadding.calculateTopPadding() - contentPadding.calculateBottomPadding(),
            heading = tallest(HistorySlot.HEADING, listOf(monthHeading), probe),
            weekdays = tallest(HistorySlot.WEEKDAYS, listOf({ WeekdayRow() }), probe),
            daySlot = if (twoPane) null else tallest(HistorySlot.DAY_SLOT, daySlotStates, probe),
            weekRows = weekRows,
        )

        val placeables = subcompose(HistorySlot.CONTENT) { content(cellHeight) }.map { it.measure(constraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEach { it.place(0, 0) }
        }
    }
}

/** What [HistoryLayout] composes: each thing it measures, and the content itself. */
private enum class HistorySlot { HEADING, WEEKDAYS, DAY_SLOT, CONTENT }

/** The height of the tallest of [states], each measured alone and left unplaced. */
private fun SubcomposeMeasureScope.tallest(
    slot: HistorySlot,
    states: List<@Composable () -> Unit>,
    constraints: Constraints,
): Dp = subcompose(slot) { states.forEach { it() } }.maxOf { it.measure(constraints).height }.toDp()

/**
 * A day cell's height: an even share, for each of [weekRows], of the [available] height less the month
 * [heading], the [weekdays] row, and the [daySlot] below the grid (null where it is not below it).
 *
 * The floor wins over fitting: 48dp is the minimum tap target, so a 6-row month on a small screen
 * scrolls a little rather than shrinking its days below it.
 */
internal fun calendarCellHeight(available: Dp, heading: Dp, weekdays: Dp, daySlot: Dp?, weekRows: Int): Dp {
    val slot = if (daySlot != null) SECTION_SPACING + daySlot else 0.dp
    val grid = available - heading - SECTION_SPACING - weekdays - slot
    return (grid / weekRows).coerceIn(MIN_CELL_HEIGHT, MAX_CELL_HEIGHT)
}

private val MIN_CELL_HEIGHT = MIN_TOUCH_TARGET

// A cell is only ~53dp wide on a phone, so an unbounded height stretches it into a ribbon. This cap
// keeps the proportions sane and leaves the day slot on screen alongside the grid.
private val MAX_CELL_HEIGHT = 80.dp

/** The gap between the month heading, the grid and the day slot. */
internal val SECTION_SPACING = Spacing.L

/** The gap between the calendar's pane and the day's. */
internal val PANE_GAP = Spacing.L
