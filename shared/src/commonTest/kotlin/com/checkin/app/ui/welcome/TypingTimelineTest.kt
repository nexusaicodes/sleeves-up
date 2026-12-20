package com.checkin.app.ui.welcome

import com.checkin.app.ui.welcome.TypingTimeline.Companion.GAP_MS
import com.checkin.app.ui.welcome.TypingTimeline.Companion.HOLD_MS
import com.checkin.app.ui.welcome.TypingTimeline.Companion.LETTER_MS
import com.checkin.app.ui.welcome.TypingTimeline.Companion.RISE_MS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TypingTimelineTest {

    private val timeline = TypingTimeline(listOf(3, 5))

    private val firstLineMs = 3 * LETTER_MS + HOLD_MS + RISE_MS

    /** Where the second line starts: the first on screen, then the empty beat. */
    private val secondLineFrom = firstLineMs + GAP_MS

    @Test
    fun `the page lasts every line typing then holding then rising`() {
        assertEquals(8 * LETTER_MS + 2 * HOLD_MS + 2 * RISE_MS + GAP_MS, timeline.totalMs)
    }

    @Test
    fun `no letter shows at the start and one more every letter step`() {
        assertEquals(TypingTimeline.Frame(0, 0, 0f), timeline.frameAt(0))
        assertEquals(TypingTimeline.Frame(0, 0, 0f), timeline.frameAt(LETTER_MS - 1))
        assertEquals(TypingTimeline.Frame(0, 1, 0f), timeline.frameAt(LETTER_MS))
        assertEquals(TypingTimeline.Frame(0, 2, 0f), timeline.frameAt(2 * LETTER_MS))
        assertEquals(TypingTimeline.Frame(0, 3, 0f), timeline.frameAt(3 * LETTER_MS))
    }

    @Test
    fun `a full line holds before it rises`() {
        assertEquals(TypingTimeline.Frame(0, 3, 0f), timeline.frameAt(3 * LETTER_MS + HOLD_MS - 1))
    }

    @Test
    fun `the rise runs linearly from zero to one`() {
        val riseFrom = 3 * LETTER_MS + HOLD_MS
        assertEquals(0f, timeline.frameAt(riseFrom).rise)
        assertEquals(0.5f, timeline.frameAt(riseFrom + RISE_MS / 2).rise)
    }

    @Test
    fun `the page stays empty for a beat between lines`() {
        assertEquals(TypingTimeline.Frame(0, 3, 1f), timeline.frameAt(firstLineMs))
        assertEquals(TypingTimeline.Frame(0, 3, 1f), timeline.frameAt(secondLineFrom - 1))
        assertEquals(TypingTimeline.Frame(1, 0, 0f), timeline.frameAt(secondLineFrom))
    }

    @Test
    fun `the last line rises out too`() {
        val riseFrom = secondLineFrom + 5 * LETTER_MS + HOLD_MS
        assertEquals(TypingTimeline.Frame(1, 5, 0.5f), timeline.frameAt(riseFrom + RISE_MS / 2))
    }

    @Test
    fun `past the end the last line has risen out`() {
        assertEquals(TypingTimeline.Frame(1, 5, 1f), timeline.frameAt(timeline.totalMs))
        assertEquals(TypingTimeline.Frame(1, 5, 1f), timeline.frameAt(timeline.totalMs + 10_000))
    }

    @Test
    fun `a negative time reads as the start`() {
        assertEquals(timeline.frameAt(0), timeline.frameAt(-50))
        assertEquals(0f, timeline.progressAt(-50))
    }

    @Test
    fun `progress runs from zero to one over the whole page and stops there`() {
        assertEquals(0f, timeline.progressAt(0))
        assertEquals(0.5f, timeline.progressAt(timeline.totalMs / 2))
        assertEquals(1f, timeline.progressAt(timeline.totalMs))
        assertEquals(1f, timeline.progressAt(timeline.totalMs * 2))
    }

    @Test
    fun `the page is done exactly at its end`() {
        assertFalse(timeline.isDone(timeline.totalMs - 1))
        assertTrue(timeline.isDone(timeline.totalMs))
    }

    @Test
    fun `an empty line holds and rises with nothing typed`() {
        val blank = TypingTimeline(listOf(0))
        assertEquals(TypingTimeline.Frame(0, 0, 0f), blank.frameAt(0))
        assertEquals(HOLD_MS + RISE_MS, blank.totalMs)
    }

    @Test
    fun `a page with no lines or a negative length is refused`() {
        assertFailsWith<IllegalArgumentException> { TypingTimeline(emptyList()) }
        assertFailsWith<IllegalArgumentException> { TypingTimeline(listOf(2, -1)) }
    }

    @Test
    fun `the elapsed time of a line starts with the line and runs through its rise`() {
        assertEquals(0L, timeline.lineElapsedAt(0))
        assertEquals(secondLineFrom - 1, timeline.lineElapsedAt(secondLineFrom - 1))
        assertEquals(0L, timeline.lineElapsedAt(secondLineFrom))
        assertEquals(LETTER_MS, timeline.lineElapsedAt(secondLineFrom + LETTER_MS))
    }

    @Test
    fun `the elapsed time of a line is clamped before the start and past the end`() {
        assertEquals(0L, timeline.lineElapsedAt(-50))
        assertEquals(5 * LETTER_MS + HOLD_MS + RISE_MS, timeline.lineElapsedAt(timeline.totalMs + 1_000))
    }

    @Test
    fun `typing time is the letters of each line at one letter step each`() {
        assertEquals(3 * LETTER_MS, timeline.typingMs(0))
        assertEquals(5 * LETTER_MS, timeline.typingMs(1))
    }

    @Test
    fun `the last line is the final index`() {
        assertEquals(1, timeline.lastLine)
        assertEquals(0, TypingTimeline(listOf(4)).lastLine)
    }

    private val led = TypingTimeline(listOf(3, 5), leadMs = listOf(100L, 200L), beatMs = listOf(0L, 300L))

    @Test
    fun `a lead and a beat lengthen each line by their own time`() {
        assertEquals(timeline.totalMs + 100L + 200L + 300L, led.totalMs)
    }

    @Test
    fun `no letter shows through the lead of a line`() {
        assertEquals(TypingTimeline.Frame(0, 0, 0f), led.frameAt(100L + LETTER_MS - 1))
        assertEquals(TypingTimeline.Frame(0, 1, 0f), led.frameAt(100L + LETTER_MS))
        assertEquals(100L, led.typingStartMs(0))
    }

    @Test
    fun `a line rises only once its beat has passed`() {
        val rise = led.riseStartMs(1)
        assertEquals(led.slotStartMs(1) + 200L + 5 * LETTER_MS + HOLD_MS + 300L, rise)
        assertEquals(0f, led.frameAt(rise - 1).rise)
        assertEquals(0.5f, led.frameAt(rise + RISE_MS / 2).rise)
    }

    @Test
    fun `the slot of a line starts after the one before and its empty beat`() {
        assertEquals(0L, led.slotStartMs(0))
        assertEquals(100L + firstLineMs + GAP_MS, led.slotStartMs(1))
        assertEquals(led.slotStartMs(1) + 200L, led.typingStartMs(1))
    }

    @Test
    fun `a lead or hold or beat list of the wrong length or a negative time is refused`() {
        assertFailsWith<IllegalArgumentException> { TypingTimeline(listOf(2, 2), leadMs = listOf(0L)) }
        assertFailsWith<IllegalArgumentException> { TypingTimeline(listOf(2), beatMs = listOf(-1L)) }
        assertFailsWith<IllegalArgumentException> { TypingTimeline(listOf(2, 2), holdMs = listOf(0L)) }
        assertFailsWith<IllegalArgumentException> { TypingTimeline(listOf(2), holdMs = listOf(-1L)) }
    }

    @Test
    fun `a line held for its own time rises that much after its last letter`() {
        val held = TypingTimeline(listOf(3, 5), holdMs = listOf(HOLD_MS, GAP_MS))
        assertEquals(timeline.riseStartMs(0), held.riseStartMs(0))
        assertEquals(held.slotStartMs(1) + 5 * LETTER_MS + GAP_MS, held.riseStartMs(1))
        assertEquals(timeline.totalMs - HOLD_MS + GAP_MS, held.totalMs)
    }
}
