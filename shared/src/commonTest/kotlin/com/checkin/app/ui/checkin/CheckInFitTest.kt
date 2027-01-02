package com.checkin.app.ui.checkin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Check-In column's arithmetic: what an open list gets, and where the gauge stands. */
class CheckInFitTest {

    private fun limit(room: Int, whole: Int) = CheckInFit.sessionsLimit(room, whole, most = 200, least = 96)

    @Test
    fun `a long day is capped and scrolls inside itself`() {
        assertEquals(200, limit(room = 340, whole = 420))
    }

    @Test
    fun `a list with less room than the cap takes the room there is`() {
        assertEquals(150, limit(room = 150, whole = 420))
        assertEquals(96, limit(room = 96, whole = 420))
    }

    @Test
    fun `too little room for a long list gives it whole so the screen scrolls`() {
        assertEquals(420, limit(room = 95, whole = 420))
        assertEquals(420, limit(room = 0, whole = 420))
        assertEquals(420, limit(room = -80, whole = 420))
    }

    @Test
    fun `a short list that fits is never sent to the scrolling screen`() {
        assertTrue(limit(room = 60, whole = 48) >= 48)
        assertEquals(48, limit(room = 47, whole = 48))
    }

    @Test
    fun `a closed list asks for nothing whatever the room`() {
        assertEquals(0, limit(room = -80, whole = 0))
        assertTrue(limit(room = 10, whole = 0) >= 0)
    }

    @Test
    fun `a bounded list never takes more than the room left`() {
        for (room in 0..400) {
            val given = limit(room, whole = 420)
            assertTrue(given == 420 || given <= room, "room $room gave $given")
        }
    }

    @Test
    fun `free height splits around the gauge six to ten`() {
        assertEquals(GaugeGaps(above = 60, below = 100), CheckInFit.gaugeGaps(160, leastAbove = 8, leastBelow = 12))
    }

    @Test
    fun `the split spends exactly the free height so the action stands at the foot`() {
        for (free in 21..500) {
            val gaps = CheckInFit.gaugeGaps(free, leastAbove = 8, leastBelow = 12)
            assertEquals(free, gaps.above + gaps.below)
        }
    }

    @Test
    fun `a screen with no height to spare keeps the least gaps`() {
        val least = GaugeGaps(above = 8, below = 12)
        assertEquals(least, CheckInFit.gaugeGaps(20, leastAbove = 8, leastBelow = 12))
        assertEquals(least, CheckInFit.gaugeGaps(0, leastAbove = 8, leastBelow = 12))
        assertEquals(least, CheckInFit.gaugeGaps(-300, leastAbove = 8, leastBelow = 12))
    }

    private fun mark(wanted: Int, room: Int) = CheckInFit.markSide(wanted, room, least = 150, compact = 110)

    @Test
    fun `the mark gives way to a short room then steps down to its compact size`() {
        assertEquals(166, mark(wanted = 166, room = 400))
        assertEquals(158, mark(wanted = 166, room = 158))
        assertEquals(110, mark(wanted = 166, room = 149))
        assertEquals(110, mark(wanted = 166, room = -40))
    }

    @Test
    fun `a compact mark stays compact whatever the room`() {
        assertEquals(110, mark(wanted = 110, room = 400))
        assertEquals(110, mark(wanted = 110, room = 0))
    }
}
