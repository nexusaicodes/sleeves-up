package com.checkin.app.notify.nudge

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The alarm and the eligibility rule both read this object, and a disagreement between them is
 * silence with nothing to point at: an alarm firing at an instant the rule then declines to act on
 * looks exactly like an alarm that never fired.
 */
class NudgeScheduleTest {

    private val utc = TimeZone.UTC
    private val day = LocalDate(2026, 6, 15)
    private val nextDay = day.plus(1, DateTimeUnit.DAY)
    private val hour = 8

    /** [hour] o'clock as the minute of the day the schedule takes. */
    private val minute = hour * 60

    /** A UTC wall time as epoch millis; UTC has no transitions, so this cannot disagree with `java.time`. */
    private fun at(date: LocalDate, hour: Int, minute: Int = 0): Long = LocalDateTime(date, LocalTime(hour, minute))
        .toInstant(utc, TransitionHandler.USE_OFFSET_BEFORE).toEpochMilliseconds()

    // Instants in zones with an offset or a transition, computed with `java.time` so the schedule is
    // checked against an independent reading of the zone rules rather than against itself.
    private val kolkataJun15At0700 = 1_781_487_000_000L
    private val kolkataJun15At0800 = 1_781_490_600_000L
    private val newYorkMar8At0100 = 1_772_949_600_000L
    private val newYorkMar8At0800 = 1_772_971_200_000L
    private val newYorkMar9Midnight = 1_773_028_800_000L
    private val newYorkMar8At0330 = 1_772_955_000_000L
    private val londonOct25At0130FirstBst = 1_792_888_200_000L

    /** A corrupt stored value is read as the nearest minute of the day, never used as-is. */
    @Test
    fun `a stored minute outside the day is clamped to it`() {
        assertEquals(0, NudgeSchedule.clampMinute(-1))
        assertEquals(23 * 60 + 59, NudgeSchedule.clampMinute(24 * 60))
        assertEquals(0, NudgeSchedule.clampMinute(0))
        assertEquals(23 * 60 + 59, NudgeSchedule.clampMinute(23 * 60 + 59))
    }

    @Test
    fun `the range is the whole day`() {
        assertEquals(0, NudgeSchedule.minuteRange.first)
        assertEquals(23 * 60 + 59, NudgeSchedule.minuteRange.last)
        assertEquals(24 * 60, NudgeSchedule.minuteRange.count())
    }

    @Test
    fun `the default time is choosable`() {
        assertTrue(NudgeSchedule.DEFAULT_MINUTE in NudgeSchedule.minuteRange)
    }

    /** Reminders are chosen to the minute, and the band opens on that minute rather than its hour. */
    @Test
    fun `a time off the hour opens the band on its minute`() {
        val quarterPast = minute + 15

        assertEquals(
            at(day, hour, 15) until at(nextDay, 0),
            NudgeSchedule.bandOn(day, utc, quarterPast),
        )
        assertEquals(at(day, hour, 15), NudgeSchedule.nextBandAfter(at(day, hour), utc, quarterPast))
    }

    // --- fallbackAfter ---

    @Test
    fun `the fallback before the band aims at its opening`() {
        assertEquals(at(day, hour), NudgeSchedule.fallbackAfter(at(day, hour - 2), utc, minute))
    }

    /** A ladder may be ringing, so the fallback never waits for tomorrow while a band is open. */
    @Test
    fun `the fallback inside the band wakes one shortest snooze length on`() {
        assertEquals(at(day, 14, 10), NudgeSchedule.fallbackAfter(at(day, 14), utc, minute))
        assertEquals(at(day, hour, 10), NudgeSchedule.fallbackAfter(at(day, hour), utc, minute))
    }

    // --- nextBandAfter ---

    @Test
    fun `before the chosen hour the next band is today's`() {
        assertEquals(at(day, hour), NudgeSchedule.nextBandAfter(at(day, hour - 2), utc, minute))
    }

    /**
     * Strictly after, and that is load-bearing: the fallback can be armed from inside the pass the
     * alarm just triggered (see the Android app's `armFallback`), so an inclusive
     * comparison would schedule the instant that had only just fired and spin on it.
     */
    @Test
    fun `an instant exactly on the band's opening yields tomorrow's`() {
        assertEquals(at(nextDay, hour), NudgeSchedule.nextBandAfter(at(day, hour), utc, minute))
    }

    @Test
    fun `inside or after the band it rolls to tomorrow's`() {
        assertEquals(at(nextDay, hour), NudgeSchedule.nextBandAfter(at(day, 23, 59), utc, minute))
    }

    /** Changing the time moves the next alarm with it — the reason every chooser re-arms at once. */
    @Test
    fun `a different chosen hour arms a different instant`() {
        assertEquals(at(day, 15), NudgeSchedule.nextBandAfter(at(day, 6), utc, 15 * 60))
    }

    /** The alarm is armed in local wall time, so the zone has to reach the calculation. */
    @Test
    fun `the zone decides which instant the band opens at`() {
        val kolkata = TimeZoneContext.System.get("Asia/Kolkata")
        assertEquals(kolkataJun15At0800, NudgeSchedule.nextBandAfter(kolkataJun15At0700, kolkata, minute))
    }

    /**
     * Through the calendar, not by adding hours to an epoch: on a spring-forward day the wall clock
     * loses an hour, so arithmetic on millis would drift the band's opening after the transition.
     */
    @Test
    fun `a DST day still opens the band at its stated local hour`() {
        val newYork = TimeZoneContext.System.get("America/New_York")
        val springForward = LocalDate(2026, 3, 8)

        assertEquals(newYorkMar8At0800, NudgeSchedule.nextBandAfter(newYorkMar8At0100, newYork, minute))
        assertEquals(newYorkMar8At0800 until newYorkMar9Midnight, NudgeSchedule.bandOn(springForward, newYork, minute))
    }

    @Test
    fun `a minute a spring-forward skips opens the band a gap later`() {
        val newYork = TimeZoneContext.System.get("America/New_York")
        assertEquals(
            newYorkMar8At0330 until newYorkMar9Midnight,
            NudgeSchedule.bandOn(LocalDate(2026, 3, 8), newYork, 2 * 60 + 30),
        )
    }

    @Test
    fun `a minute a fall-back repeats opens at its first occurrence`() {
        val london = TimeZoneContext.System.get("Europe/London")
        assertEquals(londonOct25At0130FirstBst, NudgeSchedule.bandOn(LocalDate(2026, 10, 25), london, 90).first)
    }

    // --- bandOn ---

    /** The one span both the derivation and the alarm read, so they mean the same band. */
    @Test
    fun `the band's instants run from the chosen hour to midnight`() {
        assertEquals(at(day, hour) until at(nextDay, 0), NudgeSchedule.bandOn(day, utc, minute))
    }

    @Test
    fun `the day's last minute opens a one-minute band`() {
        assertEquals(at(day, 23, 59) until at(nextDay, 0), NudgeSchedule.bandOn(day, utc, 23 * 60 + 59))
    }

    @Test
    fun `midnight's band is the whole day`() {
        assertEquals(at(day, 0) until at(nextDay, 0), NudgeSchedule.bandOn(day, utc, 0))
    }

    /** Re-arming repeatedly must converge rather than walk the alarm forward a day at a time. */
    @Test
    fun `re-arming from the result is stable within the day`() {
        val next = NudgeSchedule.nextBandAfter(at(day, 6), utc, minute)

        assertEquals(next, NudgeSchedule.nextBandAfter(next - 1, utc, minute))
        assertTrue(NudgeSchedule.nextBandAfter(next, utc, minute) > next)
    }

    // --- the same-minute rule ---

    private fun hm(h: Int, m: Int = 0) = h * 60 + m

    private fun slot(uuid: String, minute: Int) = ReminderSlot(uuid, minute)

    /** The slots after applying [moves], in their original order. */
    private fun applied(slots: List<ReminderSlot>, moves: List<ReminderSlot>): List<ReminderSlot> {
        val moved = moves.associateBy { it.habitUuid }
        return slots.map { moved[it.habitUuid] ?: it }
    }

    @Test
    fun `the same minute on another active habit clashes`() {
        val gym = slot("gym", hm(10))
        assertEquals(gym, NudgeSchedule.clashFor(hm(10), listOf(slot("read", hm(7)), gym), forUuid = "write"))
    }

    @Test
    fun `a minute apart is no clash`() {
        assertNull(NudgeSchedule.clashFor(hm(10, 1), listOf(slot("gym", hm(10))), forUuid = "write"))
    }

    @Test
    fun `a habit never clashes with itself`() {
        assertNull(NudgeSchedule.clashFor(hm(10), listOf(slot("gym", hm(10))), forUuid = "gym"))
    }

    @Test
    fun `a new habit clashes with any holder`() {
        val first = slot("gym", hm(10))
        assertEquals(first, NudgeSchedule.clashFor(hm(10), listOf(first, slot("read", hm(10))), forUuid = null))
    }

    /** A stored minute outside the day reads as its clamped minute, so that is what it holds. */
    @Test
    fun `clashes compare clamped minutes`() {
        val corrupt = slot("gym", 24 * 60 + 30)
        assertEquals(corrupt, NudgeSchedule.clashFor(23 * 60 + 59, listOf(corrupt), forUuid = null))
        assertNull(NudgeSchedule.clashFor(hm(22), listOf(slot("gym", hm(23))), forUuid = null))
    }

    @Test
    fun `the free minute is the preferred one when nobody holds it`() {
        assertEquals(hm(10), NudgeSchedule.freeMinute(hm(10), listOf(slot("gym", hm(9)))))
        assertEquals(hm(10), NudgeSchedule.freeMinute(hm(10), listOf(slot("gym", hm(10))), forUuid = "gym"))
    }

    @Test
    fun `a taken minute takes the nearest free step later first on a tie`() {
        assertEquals(hm(10, 15), NudgeSchedule.freeMinute(hm(10), listOf(slot("a", hm(10)))))
        assertEquals(hm(9, 45), NudgeSchedule.freeMinute(hm(10), listOf(slot("a", hm(10)), slot("b", hm(10, 15)))))
    }

    @Test
    fun `a taken minute at the day's last minute steps back rather than wrapping`() {
        assertEquals(hm(23, 44), NudgeSchedule.freeMinute(hm(23, 59), listOf(slot("a", hm(23, 59)))))
    }

    @Test
    fun `a taken midnight steps forward rather than wrapping`() {
        assertEquals(hm(0, 15), NudgeSchedule.freeMinute(0, listOf(slot("a", 0))))
    }

    @Test
    fun `steps keep the minute's own offset`() {
        assertEquals(hm(10, 22), NudgeSchedule.freeMinute(hm(10, 7), listOf(slot("a", hm(10, 7)))))
        assertEquals(
            hm(9, 52),
            NudgeSchedule.freeMinute(hm(10, 7), listOf(slot("a", hm(10, 7)), slot("b", hm(10, 22)))),
        )
    }

    @Test
    fun `the free minute is always inside the day`() {
        val held = listOf(slot("a", hm(23, 59)), slot("b", 0))
        for (preferred in listOf(-5, 0, hm(12), hm(23, 59), 1500)) {
            assertTrue(NudgeSchedule.freeMinute(preferred, held) in NudgeSchedule.minuteRange, "preferred $preferred")
        }
    }

    /** Every quarter step from 10:00 held, and then some: the search falls back to single minutes. */
    @Test
    fun `every free minute is unheld while one exists`() {
        val range = NudgeSchedule.minuteRange
        val quarterSteps = (range.first..range.last step NudgeSchedule.FREE_STEP_MINUTES).map { slot("q$it", it) }
        val free = NudgeSchedule.freeMinute(hm(10), quarterSteps)
        assertTrue(quarterSteps.none { it.minute == free }, "landed on a held minute $free")
        assertEquals(hm(10, 1), free)

        val crowded = range.filter { it != hm(13, 37) }.map { slot("m$it", it) }
        assertEquals(hm(13, 37), NudgeSchedule.freeMinute(hm(10), crowded))
    }

    @Test
    fun `the first holder keeps a shared minute and later ones move`() {
        val moves = NudgeSchedule.clashMoves(listOf(slot("a", hm(10)), slot("b", hm(10))))
        assertEquals(listOf(slot("b", hm(10, 15))), moves)
    }

    @Test
    fun `a habit holding a minute alone is never moved`() {
        val slots = listOf(slot("a", hm(10)), slot("b", hm(10)), slot("c", hm(10, 15)))
        assertEquals(listOf(slot("b", hm(9, 45))), NudgeSchedule.clashMoves(slots))
    }

    @Test
    fun `two habits at the day's last minute end at 23 59 and 23 44`() {
        val slots = listOf(slot("a", hm(23, 59)), slot("b", hm(23, 59)))
        assertEquals(listOf(hm(23, 59), hm(23, 44)), applied(slots, NudgeSchedule.clashMoves(slots)).map { it.minute })
    }

    @Test
    fun `moved minutes clash neither with each other nor with the rest`() {
        val slots = listOf(
            slot("a", hm(10)),
            slot("b", hm(10)),
            slot("c", hm(10)),
            slot("d", hm(10, 15)),
            slot("e", hm(9, 45)),
            slot("f", hm(10)),
            slot("g", hm(21)),
            slot("h", hm(21)),
        )
        val after = applied(slots, NudgeSchedule.clashMoves(slots)).map { it.minute }
        assertEquals(after.size, after.toSet().size, "a minute is still shared: $after")
        assertEquals(listOf(hm(10), hm(10, 15), hm(9, 45), hm(21)), listOf(after[0], after[3], after[4], after[6]))
    }

    @Test
    fun `resolving a resolved list moves nothing`() {
        val slots =
            listOf(slot("a", hm(10)), slot("b", hm(10)), slot("c", hm(10)), slot("d", hm(21)), slot("e", hm(21)))
        val once = applied(slots, NudgeSchedule.clashMoves(slots))
        assertEquals(emptyList(), NudgeSchedule.clashMoves(once))
    }

    @Test
    fun `three habits at the default end at 10 00 10 15 and 09 45`() {
        val default = NudgeSchedule.DEFAULT_MINUTE
        val slots = listOf(slot("a", default), slot("b", default), slot("c", default))
        assertEquals(
            listOf(hm(10), hm(10, 15), hm(9, 45)),
            applied(slots, NudgeSchedule.clashMoves(slots)).map {
                it.minute
            },
        )
    }
}
