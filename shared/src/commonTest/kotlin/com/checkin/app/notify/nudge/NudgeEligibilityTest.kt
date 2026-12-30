package com.checkin.app.notify.nudge

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class NudgeEligibilityTest {

    /** A chosen hour other than the default, so nothing here passes by coinciding with it. */
    private val chosen = 8

    private val utc = TimeZone.UTC
    private val day = LocalDate(2026, 6, 15)
    private val nextDay = day.plus(1, DateTimeUnit.DAY)

    /** A UTC wall time as epoch millis; UTC has no transitions, so this cannot disagree with `java.time`. */
    private fun at(hour: Int, minute: Int = 0, date: LocalDate = day): Long =
        LocalDateTime(date, LocalTime(hour, minute))
            .toInstant(utc, TransitionHandler.USE_OFFSET_BEFORE).toEpochMilliseconds()

    // --- the ladder rules: ringNow, nextRingAt, nextRingAcross ---

    private val minuteMs = 60_000L
    private val snoozeMs = NudgeConfig.DEFAULT_SNOOZE_MINUTES * minuteMs

    /** One habit's facts at [now], reminded at [chosen] o'clock with the default snooze; tests break one fact. */
    private fun ladder(
        now: Long,
        reminderMinute: Int = chosen * 60,
        snoozeMinutes: Int = NudgeConfig.DEFAULT_SNOOZE_MINUTES,
        habitSavedAtMs: Long = 0L,
        hasCheckedInToday: Boolean = false,
        skippedToday: Boolean = false,
        refusedToday: Boolean = false,
        lastRingAtMs: Long? = null,
        rings: List<Long> = listOfNotNull(lastRingAtMs),
        lastSnoozeAtMs: Long? = null,
        heldByOtherSession: Boolean = false,
        lastCheckOutTodayMs: Long? = null,
    ) = NudgeFacts(
        nowMillis = now,
        reminderMinute = reminderMinute,
        snoozeMinutes = snoozeMinutes,
        habitSavedAtMs = habitSavedAtMs,
        hasCheckedInToday = hasCheckedInToday,
        skippedToday = skippedToday,
        refusedToday = refusedToday,
        ringsTodayMs = rings,
        lastSnoozeAtMs = lastSnoozeAtMs,
        heldByOtherSession = heldByOtherSession,
        lastCheckOutTodayMs = lastCheckOutTodayMs,
    )

    private val tomorrowsBand get() = at(chosen, date = nextDay)

    @Test
    fun `a never rung habit rings first at its minute`() {
        assertEquals(NudgeDay.Ring.FIRST, NudgeEligibility.ringNow(ladder(at(chosen)), utc))
        assertEquals(NudgeDay.Ring.FIRST, NudgeEligibility.ringNow(ladder(at(chosen + 4, 30)), utc))
        assertEquals(at(chosen), NudgeEligibility.nextRingAt(ladder(at(chosen - 3)), utc))
    }

    @Test
    fun `nothing rings before the band`() {
        assertNull(NudgeEligibility.ringNow(ladder(at(chosen - 1, 59)), utc))
        assertNull(NudgeEligibility.ringNow(ladder(at(0)), utc))
    }

    @Test
    fun `nothing rings once the habit has a session today`() {
        assertNull(NudgeEligibility.ringNow(ladder(at(chosen + 1), hasCheckedInToday = true), utc))
        assertNull(
            NudgeEligibility.ringNow(ladder(at(chosen + 1), hasCheckedInToday = true, lastRingAtMs = at(chosen)), utc),
        )
    }

    /** No app-level quiet hours: the band runs to midnight, and the channel is what silences the night. */
    @Test
    fun `the last hour of the day still rings`() {
        assertEquals(NudgeDay.Ring.FIRST, NudgeEligibility.ringNow(ladder(at(23)), utc))
        assertEquals(NudgeDay.Ring.AGAIN, NudgeEligibility.ringNow(ladder(at(23, 50), lastRingAtMs = at(23, 40)), utc))
    }

    @Test
    fun `a habit that rang rings again one snooze length later`() {
        val rang = at(chosen)
        assertNull(NudgeEligibility.ringNow(ladder(at(chosen, 9), lastRingAtMs = rang), utc))
        assertEquals(NudgeDay.Ring.AGAIN, NudgeEligibility.ringNow(ladder(at(chosen, 10), lastRingAtMs = rang), utc))
        assertEquals(at(chosen, 10), NudgeEligibility.nextRingAt(ladder(at(chosen, 1), lastRingAtMs = rang), utc))
    }

    @Test
    fun `an ignored ladder's next ring backs off and a snooze brings it back`() {
        val rings = listOf(at(chosen), at(chosen, 10), at(chosen, 30))
        assertEquals(at(chosen + 1, 10), NudgeEligibility.nextRingAt(ladder(at(chosen, 31), rings = rings), utc))
        val snoozed = ladder(at(chosen, 33), rings = rings, lastSnoozeAtMs = at(chosen, 32))
        assertEquals(at(chosen, 42), NudgeEligibility.nextRingAt(snoozed, utc))
    }

    @Test
    fun `a backed-off ring past midnight arms tomorrow's band`() {
        val rings = listOf(at(22, 10), at(22, 20), at(22, 40), at(23, 20))
        val facts = ladder(at(23, 21), reminderMinute = 22 * 60 + 10, rings = rings)
        assertNull(NudgeEligibility.ringNow(facts, utc))
        assertEquals(at(22, 10, nextDay), NudgeEligibility.nextRingAt(facts, utc))
    }

    @Test
    fun `a refused ring ends the day`() {
        val refused = ladder(at(chosen + 1), refusedToday = true, lastRingAtMs = at(chosen))
        assertNull(NudgeEligibility.ringNow(refused, utc))
        assertEquals(tomorrowsBand, NudgeEligibility.nextRingAt(refused, utc))
    }

    /** Nothing crosses habits: two habits sharing a minute each ring their own first ring. */
    @Test
    fun `another habit's ring does not hold this one back`() {
        val now = at(chosen, 1)
        val rang = ladder(now, lastRingAtMs = at(chosen))
        val notYet = ladder(now)
        assertNull(NudgeEligibility.ringNow(rang, utc))
        assertEquals(NudgeDay.Ring.FIRST, NudgeEligibility.ringNow(notYet, utc))
    }

    /**
     * A due ring is armed off the back of something else, usually the user opening the app; ringing
     * then lands on them.
     */
    @Test
    fun `a first ring already due is armed one snooze length out`() {
        assertEquals(at(chosen + 1, 10), NudgeEligibility.nextRingAt(ladder(at(chosen + 1)), utc))
    }

    @Test
    fun `an overdue re-ring is armed one snooze length out`() {
        assertEquals(
            at(chosen + 1, 10),
            NudgeEligibility.nextRingAt(ladder(at(chosen + 1), lastRingAtMs = at(chosen)), utc),
        )
    }

    @Test
    fun `a due first ring near midnight gives way to tomorrow`() {
        assertEquals(tomorrowsBand, NudgeEligibility.nextRingAt(ladder(at(23, 55)), utc))
    }

    @Test
    fun `done skipped refused held and over all arm tomorrow's band`() {
        val now = at(chosen + 2)
        val rang = at(chosen + 1)
        val closed = listOf(
            "done" to ladder(now, hasCheckedInToday = true),
            "skipped" to ladder(now, skippedToday = true, lastRingAtMs = rang),
            "refused" to ladder(now, refusedToday = true, lastRingAtMs = rang),
            "held" to ladder(now, lastRingAtMs = rang, heldByOtherSession = true),
            "over" to ladder(at(23, 56), lastRingAtMs = at(23, 55)),
        )
        for ((label, facts) in closed) {
            assertNull(NudgeEligibility.ringNow(facts, utc), label)
            assertEquals(tomorrowsBand, NudgeEligibility.nextRingAt(facts, utc), label)
        }
    }

    @Test
    fun `each snooze length sets the arm interval`() {
        for (length in NudgeConfig.SNOOZE_MINUTES) {
            val gap = length * minuteMs
            val ringing = ladder(at(chosen, 1), snoozeMinutes = length, lastRingAtMs = at(chosen))
            assertEquals(at(chosen) + gap, NudgeEligibility.nextRingAt(ringing, utc), "ringing, $length min")
            val due = ladder(at(chosen + 1), snoozeMinutes = length)
            assertEquals(at(chosen + 1) + gap, NudgeEligibility.nextRingAt(due, utc), "first due, $length min")
        }
    }

    /**
     * Asked every ten minutes of each change day, in every kind of state, the alarm never lands on now
     * or before it.
     */
    @Test
    fun `the next ring is always after now`() {
        for ((zone, date) in changeDays) {
            val dayStart = date.atStartOfDayIn(zone).toEpochMilliseconds()
            val dayEnd = date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()
            for (now in dayStart until dayEnd step 10 * minuteMs) {
                val states = listOf(
                    ladder(now),
                    ladder(now, lastRingAtMs = now - minuteMs),
                    ladder(now, lastRingAtMs = now - 3 * snoozeMs),
                    ladder(now, lastRingAtMs = now - minuteMs, lastSnoozeAtMs = now),
                    ladder(now, lastRingAtMs = now - minuteMs, heldByOtherSession = true),
                    ladder(now, hasCheckedInToday = true),
                )
                for (facts in states) {
                    val next = NudgeEligibility.nextRingAt(facts, zone)
                    assertTrue(next > now, "$zone $date $facts -> $next")
                }
            }
        }
    }

    /** The habits share one alarm, so it is armed for whichever of them rings soonest. */
    @Test
    fun `the shared alarm is the soonest of any habit's ring`() {
        val now = at(9)
        val gym = ladder(now, reminderMinute = 18 * 60)
        val writing = ladder(now, reminderMinute = 8 * 60, lastRingAtMs = at(8, 55))
        val doneToday = ladder(now, reminderMinute = 7 * 60, hasCheckedInToday = true)

        assertEquals(at(9, 5), NudgeEligibility.nextRingAcross(listOf(gym, writing, doneToday), utc))
    }

    @Test
    fun `with no habits there is nothing to arm for`() {
        assertNull(NudgeEligibility.nextRingAcross(emptyList(), utc))
    }

    /** Santiago moves its clocks at midnight, so the day's end is the instant in question; London inside the night. */
    private val changeDays = listOf(
        TimeZone.UTC to LocalDate(2026, 6, 15),
        TimeZoneContext.System.get("America/Santiago") to LocalDate(2026, 9, 5),
        TimeZoneContext.System.get("America/Santiago") to LocalDate(2026, 4, 4),
        TimeZoneContext.System.get("Europe/London") to LocalDate(2026, 3, 29),
        TimeZoneContext.System.get("Europe/London") to LocalDate(2026, 10, 25),
    )

    /** The day's first and last minute, the chosen hour, and a time off it (reminders are chosen to the minute). */
    private val sweptMinutes = listOf(0, chosen * 60, chosen * 60 + 25, 23 * 60 + 59)

    /**
     * A day lived ring by ring: from the day's start, jump to [NudgeEligibility.nextRingAt], ask
     * [NudgeEligibility.ringNow] there, record the ring, and repeat until the alarm leaves the day.
     * Returns the rings, asserting at each step that the two functions agree and the instants rise.
     */
    private fun simulateDay(zone: TimeZone, date: LocalDate, reminderMinute: Int): List<Long> {
        val label = "$zone $date minute=$reminderMinute"
        val start = date.atStartOfDayIn(zone).toEpochMilliseconds()
        var facts = ladder(start, reminderMinute = reminderMinute)
        val rings = mutableListOf<Long>()
        // A band opening at the day's first instant is due at the start itself, which nextRingAt,
        // strictly after, cannot return: on a device the alarm armed the day before fires there.
        if (NudgeEligibility.ringNow(facts, zone) == NudgeDay.Ring.FIRST) {
            rings += start
            facts = facts.copy(ringsTodayMs = listOf(start))
        }
        repeat(MAX_RINGS_A_DAY) {
            val next = NudgeEligibility.nextRingAt(facts, zone)
            assertTrue(next > facts.nowMillis, "$label: the alarm did not move forward from ${facts.nowMillis}")
            if (Instant.fromEpochMilliseconds(next).toLocalDateTime(zone).date != date) return rings
            val atNext = facts.copy(nowMillis = next)
            val expected = if (rings.isEmpty()) NudgeDay.Ring.FIRST else NudgeDay.Ring.AGAIN
            assertEquals(expected, NudgeEligibility.ringNow(atNext, zone), "$label at $next")
            rings += next
            facts = atNext.copy(ringsTodayMs = facts.ringsTodayMs + next)
        }
        error("$label: more than $MAX_RINGS_A_DAY rings in a day")
    }

    /** An agreement sweep only: it asserts no instant, so its own readings of the zone need no pinning. */
    @Test
    fun `a simulated day agrees with itself ring after ring`() {
        for ((zone, date) in changeDays) {
            sweptMinutes.forEach { minute ->
                val rings = simulateDay(zone, date, minute)
                assertTrue(rings.isNotEmpty(), "$zone $date minute=$minute rang nothing")
                rings.zipWithNext().forEachIndexed { i, (a, b) ->
                    val gap = NudgeConfig.gapMs(NudgeConfig.DEFAULT_SNOOZE_MINUTES, i + 1)
                    assertEquals(gap, b - a, "$zone $date $a then $b")
                }
            }
        }
    }

    /**
     * Each change day's band opening (the minute's local time) and the midnight that ends it, as epoch
     * millis computed with java.time, keyed as [changeDays] and [sweptMinutes]. Santiago's 2026-09-05
     * ends at 2026-09-06 01:00 local, since its midnight does not exist; its 2026-04-04 is 25 hours long.
     */
    private val pinnedDays = listOf(
        PinnedDay(
            1_781_568_000_000L,
            listOf(1_781_481_600_000L, 1_781_510_400_000L, 1_781_511_900_000L, 1_781_567_940_000L),
        ),
        PinnedDay(
            1_788_667_200_000L,
            listOf(1_788_580_800_000L, 1_788_609_600_000L, 1_788_611_100_000L, 1_788_667_140_000L),
        ),
        PinnedDay(
            1_775_361_600_000L,
            listOf(1_775_271_600_000L, 1_775_300_400_000L, 1_775_301_900_000L, 1_775_357_940_000L),
        ),
        PinnedDay(
            1_774_825_200_000L,
            listOf(1_774_742_400_000L, 1_774_767_600_000L, 1_774_769_100_000L, 1_774_825_140_000L),
        ),
        PinnedDay(
            1_792_972_800_000L,
            listOf(1_792_882_800_000L, 1_792_915_200_000L, 1_792_916_700_000L, 1_792_972_740_000L),
        ),
    )

    private data class PinnedDay(val midnight: Long, val firstRings: List<Long>)

    @Test
    fun `each change day's first ring and last ring sit on pinned instants`() {
        changeDays.zip(pinnedDays).forEach { (zoneDay, pinned) ->
            val (zone, date) = zoneDay
            sweptMinutes.zip(pinned.firstRings).forEach { (minute, firstRing) ->
                val label = "$zone $date minute=$minute"
                val rings = simulateDay(zone, date, minute)
                assertEquals(firstRing, rings.first(), label)
                assertTrue(rings.last() < pinned.midnight, "$label: last ring ${rings.last()} after midnight")
                assertTrue(
                    rings.last() + NudgeConfig.gapMs(NudgeConfig.DEFAULT_SNOOZE_MINUTES, rings.size) >= pinned.midnight,
                    "$label: ladder stopped early at ${rings.last()}",
                )
            }
        }
    }

    private companion object {
        /** Far beyond a day of ten-minute rings, so a ladder that never ends fails rather than hangs. */
        const val MAX_RINGS_A_DAY = 300
    }

    @Test
    fun `a habit saved late rings nothing and arms tomorrow's band`() {
        val late = ladder(at(chosen + 2), habitSavedAtMs = at(chosen + 1))
        assertNull(NudgeEligibility.ringNow(late, utc))
        assertEquals(tomorrowsBand, NudgeEligibility.nextRingAt(late, utc))
    }
}
