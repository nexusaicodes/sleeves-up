package com.checkin.app.ui.history

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The calendar's share of the History tab: the height of a day cell, from what else the viewport holds. */
class HistoryLayoutTest {

    private fun cell(
        available: Dp,
        daySlot: Dp? = 184.dp,
        weekRows: Int = 5,
        heading: Dp = 48.dp,
        weekdays: Dp = 16.dp,
    ) = calendarCellHeight(available, heading, weekdays, daySlot, weekRows)

    @Test
    fun `the grid takes exactly what the rest leaves`() {
        val cell = cell(available = 630.dp)
        val spent = 48.dp + SECTION_SPACING + 16.dp + cell * 5 + SECTION_SPACING + 184.dp
        assertEquals(630f, spent.value, 0.01f)
    }

    @Test
    fun `a longer month shares the same height among more rows`() {
        assertEquals(350f / 6, cell(available = 630.dp, weekRows = 6).value, 0.01f)
    }

    @Test
    fun `a short viewport keeps the tap target and scrolls`() {
        assertEquals(48.dp, cell(available = 300.dp))
        assertEquals(48.dp, cell(available = 0.dp))
    }

    @Test
    fun `a tall viewport stops at the cap`() {
        assertEquals(80.dp, cell(available = 1200.dp))
    }

    @Test
    fun `a day slot in its own pane costs the grid nothing`() {
        assertTrue(cell(available = 460.dp, daySlot = null) > cell(available = 460.dp))
        assertEquals(76f, cell(available = 460.dp, daySlot = null).value, 0.01f)
    }

    @Test
    fun `larger type takes its height from the cells`() {
        assertTrue(cell(available = 640.dp, heading = 72.dp, daySlot = 220.dp) < cell(available = 640.dp))
    }
}
