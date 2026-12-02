package com.checkin.app.notify.nudge

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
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

    private val hour = 60 * 60 * 1000L

    /** A chosen hour other than the default, so nothing here passes by coinciding with it. */
    private val chosen = 8

    /**
     * One habit's state in which its nudge should fire; individual tests break one thing at a time.
     * Times are given as an hour plus an optional [minute] / [reminderMinute] past it.
     */
    private fun eligible(
        hourOfDay: Int = chosen,
        reminderHour: Int = chosen,
        hasCheckedInToday: Boolean = false,
        spentToday: Set<Nudge> = emptySet(),
        lastShownAtMs: Long? = null,
        nowMillis: Long = 100 * hour,
        minute: Int = 0,
        reminderMinute: Int = 0,
    ) = NudgeSnapshot(
        nowMillis = nowMillis,
        minuteOfDay = hourOfDay * 60 + minute,
        reminderMinute = reminderHour * 60 + reminderMinute,
        hasCheckedInToday = hasCheckedInToday,
        spentToday = spentToday,
        lastShownAtMs = lastShownAtMs,
    )

    /**
     * The baseline carries no history of any kind — no first check-in, nothing sent before. That is
     * deliberate: these nudges tell a user they haven't checked in today, and a user who has never
     * checked in is exactly who they are for. A tracking-started gate would lock them away from them.
     */
    @Test
    fun `a snapshot with no history at all is eligible`() {
        assertEquals(Nudge.NOT_CHECKED_IN, NudgeEligibility.select(eligible()))
    }

    /** One band, from the chosen hour to midnight; an hour inside it is as good as its opening. */
    @Test
    fun `any hour from the chosen one to midnight is eligible`() {
        for (h in chosen..23) {
            assertEquals(
                Nudge.NOT_CHECKED_IN,
                NudgeEligibility.select(eligible(hourOfDay = h)),
                "hour $h",
            )
        }
    }

    /** Pins the boundary itself rather than the number, so a retune moves one constant. */
    @Test
    fun `nothing fires before the chosen hour`() {
        assertNull(NudgeEligibility.select(eligible(hourOfDay = chosen - 1)))
        assertNull(NudgeEligibility.select(eligible(hourOfDay = 0)))
    }

    /** The band follows the time chosen for the habit, not a fixed clock. */
    @Test
    fun `the chosen hour moves the band`() {
        assertNull(NudgeEligibility.select(eligible(hourOfDay = 10, reminderHour = 15)))
        assertEquals(Nudge.NOT_CHECKED_IN, NudgeEligibility.select(eligible(hourOfDay = 15, reminderHour = 15)))
    }

    @Test
    fun `nothing fires once the habit has a session today`() {
        assertNull(NudgeEligibility.select(eligible(hasCheckedInToday = true)))
    }

    /**
     * Once a day per habit, however often the question is asked inside the band — the checkpoint
     * alarm, then the hourly worker. Without this a later pass reposts the same nudge under the same
     * id with the same copy, re-alerting on a high-importance channel. Moving the time does not
     * reopen it either: the dedup is per nudge, not per time.
     */
    @Test
    fun `a nudge already attempted today does not fire again`() {
        assertNull(NudgeEligibility.select(eligible(hourOfDay = 20, spentToday = setOf(Nudge.NOT_CHECKED_IN))))
        assertNull(
            NudgeEligibility.select(
                eligible(hourOfDay = 15, reminderHour = 15, spentToday = setOf(Nudge.NOT_CHECKED_IN)),
            ),
        )
    }

    /**
     * There is no app-level do-not-disturb window; the band simply runs to the end of the day, and
     * Android's per-channel settings are what a user silences the night with.
     */
    @Test
    fun `the last hour of the day is still eligible`() {
        assertEquals(Nudge.NOT_CHECKED_IN, NudgeEligibility.select(eligible(hourOfDay = 23)))
    }

    /**
     * The gap spans habits: two habits sharing a time, or one whose inexact alarm slipped into
     * another's, would otherwise arrive as two high-importance messages back to back.
     */
    @Test
    fun `a nudge is refused until the minimum gap after any habit's has passed`() {
        val now = 100 * hour
        val gap = NudgeConfig.MIN_GAP_MS

        assertNull(NudgeEligibility.select(eligible(hourOfDay = 12, lastShownAtMs = now - gap + 1, nowMillis = now)))
        assertEquals(
            Nudge.NOT_CHECKED_IN,
            NudgeEligibility.select(eligible(hourOfDay = 12, lastShownAtMs = now - gap, nowMillis = now)),
        )
    }

    /** A clock moved backwards must not read as "long enough ago" and unlock a burst. */
    @Test
    fun `a backwards clock does not unlock a nudge inside the gap`() {
        assertNull(NudgeEligibility.select(eligible(hourOfDay = 12, lastShownAtMs = 100 * hour, nowMillis = 10 * hour)))
    }

    // --- nextEligibleAt ---

    private val utc = TimeZone.UTC
    private val day = LocalDate(2026, 6, 15)
    private val nextDay = day.plus(1, DateTimeUnit.DAY)

    /** A UTC wall time as epoch millis; UTC has no transitions, so this cannot disagree with `java.time`. */
    private fun at(hour: Int, minute: Int = 0, date: LocalDate = day): Long =
        LocalDateTime(date, LocalTime(hour, minute)).toInstant(utc).toEpochMilliseconds()

    /** A snapshot whose minute of the day is derived from its instant, as the dispatcher builds one. */
    private fun live(
        nowMs: Long,
        spentToday: Set<Nudge> = emptySet(),
        lastShownAtMs: Long? = null,
        hasCheckedInToday: Boolean = false,
        reminderHour: Int = chosen,
    ) = eligible(
        hourOfDay = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(utc).hour,
        minute = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(utc).minute,
        reminderHour = reminderHour,
        hasCheckedInToday = hasCheckedInToday,
        spentToday = spentToday,
        lastShownAtMs = lastShownAtMs,
        nowMillis = nowMs,
    )

    @Test
    fun `before the band the alarm is its opening`() {
        assertEquals(at(chosen), NudgeEligibility.nextEligibleAt(live(at(chosen - 3)), utc))
    }

    /**
     * The case a plain "next band" arm loses: a re-arm landing inside the band with the nudge unsent.
     * The next band opening after now is tomorrow's; this habit's nudge is due now.
     */
    @Test
    fun `an open band that is unsent is due now`() {
        val now = at(chosen + 3, minute = 30)
        assertEquals(now, NudgeEligibility.nextEligibleAt(live(now), utc))
    }

    /** Another habit's reminder holds this one until the gap clears, not until tomorrow. */
    @Test
    fun `a nudge held back by the gap is due when the gap clears`() {
        val lastShown = at(chosen) - 30 * 60 * 1000L
        val snapshot = live(at(chosen), lastShownAtMs = lastShown)

        assertNull(NudgeEligibility.select(snapshot))
        assertEquals(lastShown + NudgeConfig.MIN_GAP_MS, NudgeEligibility.nextEligibleAt(snapshot, utc))
    }

    @Test
    fun `nothing left today arms tomorrow's band`() {
        val tomorrow = at(chosen, date = nextDay)

        assertEquals(tomorrow, NudgeEligibility.nextEligibleAt(live(at(20), setOf(Nudge.NOT_CHECKED_IN)), utc))
        assertEquals(tomorrow, NudgeEligibility.nextEligibleAt(live(at(chosen), hasCheckedInToday = true), utc))
    }

    /**
     * A clock moved backwards puts the last send in the future. The gap then clears later than it
     * would have, and the alarm must wait for exactly that — the moment [NudgeEligibility.select]
     * next allows a send — rather than fire early into a pass that declines.
     */
    @Test
    fun `a clock moved backwards waits for the gap the rule will apply`() {
        val now = at(12)
        val lastShown = now + 3 * hour

        assertEquals(
            lastShown + NudgeConfig.MIN_GAP_MS,
            NudgeEligibility.nextEligibleAt(live(now, lastShownAtMs = lastShown), utc),
        )
    }

    /**
     * The two questions must agree, or the alarm fires at an instant the rule then declines — silence
     * with nothing to point at — or the rule would send at an instant the alarm never wakes for. Swept
     * every ten minutes across a day in each state the day passes through, `nextEligibleAt` must be
     * now exactly when `select` returns a nudge, and never earlier than now otherwise.
     */
    @Test
    fun `nextEligibleAt is now exactly when select sends`() {
        val states: List<(Long) -> NudgeSnapshot> = listOf(
            { now -> live(now) },
            { now -> live(now, lastShownAtMs = at(chosen, 10)) },
            { now -> live(now, lastShownAtMs = at(22, 40)) },
            { now -> live(now, setOf(Nudge.NOT_CHECKED_IN), lastShownAtMs = at(chosen)) },
            { now -> live(now, hasCheckedInToday = true) },
        )
        for (state in states) {
            for (minute in 0 until 24 * 60 step 10) {
                val now = at(0) + minute * 60_000L
                val snapshot = state(now)
                val next = NudgeEligibility.nextEligibleAt(snapshot, utc)

                assertTrue(next >= now, "next before now at minute $minute")
                assertEquals(NudgeEligibility.select(snapshot) != null, next == now, "minute $minute")
            }
        }
    }

    /**
     * The same agreement at the ends of the choosable range and across DST transitions, where [select]
     * reads a local minute and [NudgeEligibility.nextEligibleAt] reads instants. Santiago moves its
     * clocks *at* midnight, so the day's end is the instant in question; London moves them inside the
     * night. Swept over each local day's real instants, so a skipped or repeated hour is swept
     * exactly as the device lives it.
     */
    @Test
    fun `nextEligibleAt agrees with select at the range ends and across DST`() {
        val days = listOf(
            TimeZone.UTC to LocalDate(2026, 6, 15),
            TimeZone.of("America/Santiago") to LocalDate(2026, 9, 5),
            TimeZone.of("America/Santiago") to LocalDate(2026, 4, 4),
            TimeZone.of("Europe/London") to LocalDate(2026, 3, 29),
            TimeZone.of("Europe/London") to LocalDate(2026, 10, 25),
        )
        // A time off the hour among them, since reminders are chosen to the minute.
        val minutes =
            listOf(NudgeSchedule.minuteRange.first, chosen * 60, chosen * 60 + 25, NudgeSchedule.minuteRange.last)
        for ((zone, date) in days) {
            minutes.forEach { assertAgreementOver(zone, date, it) }
        }
    }

    private fun assertAgreementOver(zone: TimeZone, date: LocalDate, reminderMinute: Int) {
        fun local(minuteOfDay: Int) =
            LocalDateTime(date, LocalTime(minuteOfDay / 60, minuteOfDay % 60)).toInstant(zone).toEpochMilliseconds()
        val states: List<Pair<Set<Nudge>, Long?>> = listOf(
            emptySet<Nudge>() to null,
            emptySet<Nudge>() to local(reminderMinute + 10),
            setOf(Nudge.NOT_CHECKED_IN) to local(reminderMinute),
        )
        val dayStart = date.atStartOfDayIn(zone).toEpochMilliseconds()
        val dayEnd = date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()
        for ((spent, lastShown) in states) {
            for (now in dayStart until dayEnd step 10 * 60_000L) {
                val snapshot = NudgeSnapshot(
                    nowMillis = now,
                    minuteOfDay = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone).let {
                        it.hour * 60 +
                            it.minute
                    },
                    reminderMinute = reminderMinute,
                    hasCheckedInToday = false,
                    spentToday = spent,
                    lastShownAtMs = lastShown,
                )
                val next = NudgeEligibility.nextEligibleAt(snapshot, zone)
                val label = "$zone $date minute=$reminderMinute spent=$spent at ${Instant.fromEpochMilliseconds(now)}"

                assertTrue(next >= now, "next before now: $label")
                assertEquals(NudgeEligibility.select(snapshot) != null, next == now, label)
            }
        }
    }

    // --- nextAlarmAt ---

    private val delay = NudgeConfig.DUE_NOW_DELAY_MS

    /**
     * The alarm never fires straight away. A due nudge is armed off the back of a process start or a
     * new time — usually the user opening the app — and posting then lands over the screen they
     * opened to check in from.
     */
    @Test
    fun `a nudge already due is put off`() {
        val now = at(chosen + 2, minute = 30)
        val snapshot = live(now)

        assertEquals(now, NudgeEligibility.nextEligibleAt(snapshot, utc))
        assertEquals(now + delay, NudgeEligibility.nextAlarmAt(snapshot, utc))
    }

    /** Put off past midnight, the band gives way to tomorrow's. */
    @Test
    fun `a due nudge near midnight gives way to tomorrow`() {
        assertEquals(at(chosen, date = nextDay), NudgeEligibility.nextAlarmAt(live(at(23, minute = 50)), utc))
    }

    /**
     * Only a due nudge moves: an on-time band opening and a gap-deferred nudge are armed exactly
     * where the rules allow them, and nothing is ever armed for now.
     */
    @Test
    fun `nextAlarmAt differs from nextEligibleAt only for a nudge already due`() {
        val states: List<(Long) -> NudgeSnapshot> = listOf(
            { now -> live(now) },
            { now -> live(now, lastShownAtMs = at(chosen + 1, 40)) },
            { now -> live(now, setOf(Nudge.NOT_CHECKED_IN), lastShownAtMs = at(chosen)) },
        )
        for (state in states) {
            for (minute in 0 until 24 * 60 step 10) {
                val now = at(0) + minute * 60_000L
                val snapshot = state(now)
                val eligible = NudgeEligibility.nextEligibleAt(snapshot, utc)
                val alarm = NudgeEligibility.nextAlarmAt(snapshot, utc)

                assertTrue(alarm > now, "alarm not ahead of now at minute $minute")
                if (eligible > now) assertEquals(eligible, alarm, "minute $minute")
            }
        }
    }

    // --- nextAlarmAcross ---

    /** The habits share one alarm, so it is armed for whichever of them is due soonest. */
    @Test
    fun `the shared alarm is the soonest of any habit's`() {
        val now = at(6)
        val gym = live(now, reminderHour = 18)
        val writing = live(now, reminderHour = 9)
        val doneToday = live(now, reminderHour = 7, hasCheckedInToday = true)

        assertEquals(at(9), NudgeEligibility.nextAlarmAcross(listOf(gym, writing, doneToday), utc))
    }

    /** Two habits at one time: the one the gap holds back is armed for when it clears. */
    @Test
    fun `a habit held behind another's reminder is armed for the gap clearing`() {
        val now = at(9, 5)
        val reminded = live(now, setOf(Nudge.NOT_CHECKED_IN), lastShownAtMs = at(9), reminderHour = 9)
        val heldBack = live(now, lastShownAtMs = at(9), reminderHour = 9)

        assertEquals(
            at(9) + NudgeConfig.MIN_GAP_MS,
            NudgeEligibility.nextAlarmAcross(listOf(reminded, heldBack), utc),
        )
    }

    @Test
    fun `with no habits there is nothing to arm for`() {
        assertNull(NudgeEligibility.nextAlarmAcross(emptyList(), utc))
    }

    // --- the ladder rules: ringNow, nextRingAt, nextRingAcross ---

    private val minuteMs = 60_000L
    private val snoozeMs = NudgeConfig.DEFAULT_SNOOZE_MINUTES * minuteMs

    /** One habit's facts at [now], reminded at [chosen] o'clock with the default snooze; tests break one fact. */
    private fun ladder(
        now: Long,
        reminderMinute: Int = chosen * 60,
        snoozeMinutes: Int = NudgeConfig.DEFAULT_SNOOZE_MINUTES,
        hasCheckedInToday: Boolean = false,
        skippedToday: Boolean = false,
        refusedToday: Boolean = false,
        lastRingAtMs: Long? = null,
        lastSnoozeAtMs: Long? = null,
        heldByOtherSession: Boolean = false,
        lastCheckOutTodayMs: Long? = null,
    ) = NudgeFacts(
        nowMillis = now,
        reminderMinute = reminderMinute,
        snoozeMinutes = snoozeMinutes,
        hasCheckedInToday = hasCheckedInToday,
        skippedToday = skippedToday,
        refusedToday = refusedToday,
        lastRingAtMs = lastRingAtMs,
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
    fun `with no habits there is nothing to arm for ring`() {
        assertNull(NudgeEligibility.nextRingAcross(emptyList(), utc))
    }

    /** Santiago moves its clocks at midnight, so the day's end is the instant in question; London inside the night. */
    private val changeDays = listOf(
        TimeZone.UTC to LocalDate(2026, 6, 15),
        TimeZone.of("America/Santiago") to LocalDate(2026, 9, 5),
        TimeZone.of("America/Santiago") to LocalDate(2026, 4, 4),
        TimeZone.of("Europe/London") to LocalDate(2026, 3, 29),
        TimeZone.of("Europe/London") to LocalDate(2026, 10, 25),
    )

    /** The range ends, the chosen hour, and a time off the hour, since reminders are chosen to the minute. */
    private val sweptMinutes =
        listOf(NudgeSchedule.minuteRange.first, chosen * 60, chosen * 60 + 25, NudgeSchedule.minuteRange.last)

    /**
     * A day lived ring by ring: from the day's start, jump to [NudgeEligibility.nextRingAt], ask
     * [NudgeEligibility.ringNow] there, record the ring, and repeat until the alarm leaves the day.
     * Returns the rings, asserting at each step that the two functions agree and the instants rise.
     */
    private fun simulateDay(zone: TimeZone, date: LocalDate, reminderMinute: Int): List<Long> {
        val label = "$zone $date minute=$reminderMinute"
        var facts = ladder(date.atStartOfDayIn(zone).toEpochMilliseconds(), reminderMinute = reminderMinute)
        val rings = mutableListOf<Long>()
        repeat(MAX_RINGS_A_DAY) {
            val next = NudgeEligibility.nextRingAt(facts, zone)
            assertTrue(next > facts.nowMillis, "$label: the alarm did not move forward from ${facts.nowMillis}")
            if (Instant.fromEpochMilliseconds(next).toLocalDateTime(zone).date != date) return rings
            val atNext = facts.copy(nowMillis = next)
            val expected = if (rings.isEmpty()) NudgeDay.Ring.FIRST else NudgeDay.Ring.AGAIN
            assertEquals(expected, NudgeEligibility.ringNow(atNext, zone), "$label at $next")
            rings += next
            facts = atNext.copy(lastRingAtMs = next)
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
                rings.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= snoozeMs, "$zone $date $a then $b") }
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
            listOf(1_781_499_600_000L, 1_781_510_400_000L, 1_781_511_900_000L, 1_781_557_200_000L),
        ),
        PinnedDay(
            1_788_667_200_000L,
            listOf(1_788_598_800_000L, 1_788_609_600_000L, 1_788_611_100_000L, 1_788_656_400_000L),
        ),
        PinnedDay(
            1_775_361_600_000L,
            listOf(1_775_289_600_000L, 1_775_300_400_000L, 1_775_301_900_000L, 1_775_347_200_000L),
        ),
        PinnedDay(
            1_774_825_200_000L,
            listOf(1_774_756_800_000L, 1_774_767_600_000L, 1_774_769_100_000L, 1_774_814_400_000L),
        ),
        PinnedDay(
            1_792_972_800_000L,
            listOf(1_792_904_400_000L, 1_792_915_200_000L, 1_792_916_700_000L, 1_792_962_000_000L),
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
                    rings.last() + snoozeMs >= pinned.midnight,
                    "$label: ladder stopped early at ${rings.last()}",
                )
            }
        }
    }

    private companion object {
        /** Far beyond a day of ten-minute rings, so a ladder that never ends fails rather than hangs. */
        const val MAX_RINGS_A_DAY = 300
    }
}
