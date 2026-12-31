package com.checkin.app.notify.nudge

import com.checkin.app.notify.nudge.NudgeVoice.Voice
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NudgePlanTest {

    private val hour = 3_600_000L
    private val minute = 60_000L
    private val day = 24 * hour

    // 2026-06-15 00:00 UTC; UTC wall times need no zone rules.
    private val jun15 = 1_781_481_600_000L

    private data class Key(override val key: String) : NudgeVariant

    private val copy: (Voice) -> VoiceKeys = { voice ->
        val prefix = voice.name.lowercase()
        VoiceKeys(listOf(Key("$prefix.t1"), Key("$prefix.t2")), listOf(Key("$prefix.b1"), Key("$prefix.b2")))
    }

    private val tenMinutes = 10 * minute

    /** Minutes after a 10-minute ladder's first ring at which each re-ring lands when all are left alone. */
    private val tenMinuteBackOff = listOf(10, 30, 70) + (130..790 step 60)
    private val jun16 = LocalDate(2026, 6, 16)
    private val today = LocalDate(2026, 6, 15)

    private fun habitId(id: Long) = "habit-$id"

    private fun ladderHabit(
        id: Long,
        minuteOfDay: Int = 10 * 60,
        snoozeMinutes: Int = NudgeConfig.DEFAULT_SNOOZE_MINUTES,
        savedAt: Long = 0L,
        lastSession: LocalDate? = null,
        sessionToday: Boolean = false,
        skipped: Boolean = false,
        lastRing: Long? = null,
        rings: List<Long> = listOfNotNull(lastRing),
        lastSnooze: Long? = null,
        held: Boolean = false,
        lastCheckOut: Long? = null,
        todaysWording: RingWording? = null,
        shown: Map<String, Long> = emptyMap(),
    ) = LadderHabit(
        habitId = habitId(id),
        today = NudgeFacts(
            nowMillis = 0L,
            reminderMinute = minuteOfDay,
            snoozeMinutes = snoozeMinutes,
            habitSavedAtMs = savedAt,
            hasCheckedInToday = sessionToday,
            skippedToday = skipped,
            refusedToday = false,
            ringsTodayMs = rings,
            lastSnoozeAtMs = lastSnooze,
            heldByOtherSession = held,
            lastCheckOutTodayMs = lastCheckOut,
        ),
        lastSessionDayBeforeToday = lastSession,
        nextStepToday = rings.size,
        todaysWording = todaysWording,
        shownWording = shown,
    )

    private fun ladders(vararg habits: LadderHabit, now: Long = jun15 + 9 * hour) =
        NudgePlan.planLadders(habits.toList(), now, TimeZone.UTC, copy)

    private fun RingPlan.todays(id: Long = 1) = rings.filter { it.habitId == habitId(id) && it.date == today }

    @Test
    fun `one habit plans fourteen first rings and todays and tomorrows ladders to midnight`() {
        val plan = ladders(ladderHabit(1))
        assertEquals(
            (0 until NudgePlan.MAX_DAYS).map { jun15 + it * day + 10 * hour },
            plan.rings.filter { it.ring == NudgeDay.Ring.FIRST }.map { it.fireAtMs },
        )
        // 14 first rings and two backed-off ladders of 15 re-rings each, 10:10 to 23:10: 44 of 52 slots.
        val again = plan.rings.filter { it.ring == NudgeDay.Ring.AGAIN }
        for ((date, dayStart) in listOf(today to jun15, jun16 to jun15 + day)) {
            assertEquals(
                tenMinuteBackOff.map { dayStart + 10 * hour + it * minute },
                again.filter { it.date == date }.map { it.fireAtMs },
                "$date",
            )
        }
        assertEquals(44, plan.rings.size)
        assertNull(plan.truncatedAtMs)
    }

    /** The figure the docs quote: from 05:50 one habit's two backed-off ladders and first rings all fit. */
    @Test
    fun `one habit's ladders fit whole from a 05 50 reminder and are cut before it`() {
        val fits = ladders(ladderHabit(1, minuteOfDay = 5 * 60 + 50), now = jun15)
        assertEquals(NudgePlan.BUDGET, fits.rings.size)
        assertNull(fits.truncatedAtMs)
        assertTrue(ladders(ladderHabit(1, minuteOfDay = 5 * 60 + 49), now = jun15).truncatedAtMs != null)
    }

    @Test
    fun `ladder days ahead split the first ring share`() {
        val expected = mapOf(
            0 to 0, 1 to 14, 2 to 13, 3 to 8, 4 to 6, 5 to 5, 6 to 4, 10 to 2, 14 to 2, 26 to 2, 27 to 1, 60 to 1,
        )
        assertEquals(expected, expected.keys.associateWith { NudgePlan.daysAhead(it) })
    }

    @Test
    fun `fourteen habits done for today still plan tomorrows first rings`() {
        val plan = ladders(*(1L..14L).map { ladderHabit(it, sessionToday = true) }.toTypedArray())
        assertTrue(plan.todays().isEmpty())
        for (id in 1L..14L) {
            val first = plan.rings.single { it.habitId == habitId(id) && it.ring == NudgeDay.Ring.FIRST }
            assertEquals(jun15 + day + 10 * hour, first.fireAtMs, "habit $id")
        }
        // 38 re-rings: rounds of fourteen at 10:10 and 10:30, then ten at 11:10, so habit 11's 11:10 is the cut.
        assertEquals(jun15 + day + 11 * hour + 10 * minute, plan.truncatedAtMs)
    }

    @Test
    fun `a plan covering only today reports tomorrows earliest first ring as the cut`() {
        val habits = (1L..27L).map { ladderHabit(it, minuteOfDay = 10 * 60 + it.toInt(), sessionToday = true) }
        assertEquals(RingPlan(emptyList(), jun15 + day + 10 * hour + minute), ladders(*habits.toTypedArray()))
    }

    @Test
    fun `five habits each get at least five re-rings`() {
        val plan = ladders(*(1L..5L).map { ladderHabit(it, minuteOfDay = (9 + it.toInt()) * 60) }.toTypedArray())
        assertEquals(NudgePlan.BUDGET, plan.rings.size)
        for (id in 1L..5L) {
            val again = plan.rings.count { it.habitId == habitId(id) && it.ring == NudgeDay.Ring.AGAIN }
            assertTrue(again >= 5, "habit $id has $again re-rings")
            assertEquals(
                5,
                plan.rings.count {
                    it.habitId == habitId(id) && it.ring == NudgeDay.Ring.FIRST
                },
                "habit $id",
            )
            // The figure the docs quote: each ignored ladder today reaches three hours past its first ring.
            val todays = plan.todays(id).map { it.fireAtMs }
            assertTrue(todays.last() - todays.first() >= 3 * hour, "habit $id reaches ${todays.last()}")
        }
    }

    @Test
    fun `a session today plans tomorrows ladder instead`() {
        val plan = ladders(ladderHabit(1, sessionToday = true))
        assertTrue(plan.todays().isEmpty())
        val tomorrows = plan.rings.filter { it.date == jun16 }
        assertEquals(NudgeDay.Ring.FIRST, tomorrows.first().ring)
        assertEquals(jun15 + day + 10 * hour, tomorrows.first().fireAtMs)
        assertEquals(jun15 + day + 10 * hour + tenMinutes, tomorrows[1].fireAtMs)
        assertEquals(
            tenMinuteBackOff.map { jun15 + day + 10 * hour + it * minute },
            tomorrows.filter { it.ring == NudgeDay.Ring.AGAIN }.map { it.fireAtMs },
        )
        assertNull(plan.truncatedAtMs)
    }

    @Test
    fun `a ladder still ringing today leaves room for tomorrows`() {
        val plan = ladders(ladderHabit(1, minuteOfDay = 21 * 60), now = jun15 + 21 * hour + 5 * minute)
        val nineTomorrow = jun15 + day + 21 * hour
        assertEquals(
            listOf(10, 30, 70, 130).map { nineTomorrow + it * minute },
            plan.rings.filter { it.date == jun16 && it.ring == NudgeDay.Ring.AGAIN }.map { it.fireAtMs },
        )
        // The first ring is due, so it comes at 21:15, then 21:25, 21:45, 22:25 and 23:25.
        assertEquals(
            listOf(25, 45, 85, 145).map { jun15 + 21 * hour + it * minute },
            plan.todays().filter { it.ring == NudgeDay.Ring.AGAIN }.map { it.fireAtMs },
        )
        assertNull(plan.truncatedAtMs)
    }

    @Test
    fun `todays ladders take the budget before tomorrows`() {
        val plan = ladders(ladderHabit(1, sessionToday = true), ladderHabit(2, minuteOfDay = 11 * 60))
        // 25 first rings (habit 1 from tomorrow, habit 2 from today) leave 27 re-rings: habit 2's whole
        // ladder today (14, to 23:10), then 13 shared round-robin tomorrow, the odd one to habit 1's earlier ring.
        assertEquals(14, plan.todays(2).count { it.ring == NudgeDay.Ring.AGAIN })
        val tomorrows = plan.rings.filter { it.date == jun16 && it.ring == NudgeDay.Ring.AGAIN }
        assertEquals(7, tomorrows.count { it.habitId == habitId(1L) })
        assertEquals(6, tomorrows.count { it.habitId == habitId(2L) })
        // Both ladders' next unplanned ring tomorrow is 16:10.
        assertEquals(jun15 + day + 16 * hour + 10 * minute, plan.truncatedAtMs)
    }

    @Test
    fun `a ring already today continues one interval after it`() {
        val plan = ladders(ladderHabit(1, lastRing = jun15 + 10 * hour), now = jun15 + 10 * hour + 3 * minute)
        val todays = plan.todays()
        assertTrue(todays.none { it.ring == NudgeDay.Ring.FIRST })
        assertEquals(jun15 + 10 * hour + tenMinutes, todays.first().fireAtMs)
    }

    @Test
    fun `an open band with nothing rung starts one snooze length from now`() {
        val todays = ladders(ladderHabit(1), now = jun15 + 15 * hour).todays()
        assertEquals(NudgeDay.Ring.FIRST, todays[0].ring)
        assertEquals(jun15 + 15 * hour + tenMinutes, todays[0].fireAtMs)
        assertEquals(jun15 + 15 * hour + 2 * tenMinutes, todays[1].fireAtMs)
    }

    @Test
    fun `at 23 55 an open band gives way to tomorrow`() {
        val plan = ladders(ladderHabit(1), now = jun15 + 23 * hour + 55 * minute)
        assertTrue(plan.todays().isEmpty())
        assertEquals(jun15 + day + 10 * hour, plan.rings.first().fireAtMs)
        assertTrue(plan.rings.any { it.date == jun16 && it.ring == NudgeDay.Ring.AGAIN })
    }

    @Test
    fun `two habits a minute apart keep their own ladders`() {
        val plan = ladders(ladderHabit(1), ladderHabit(2, minuteOfDay = 10 * 60 + 1))
        val first = plan.todays(1).map { it.fireAtMs }
        val second = plan.todays(2).map { it.fireAtMs }
        assertEquals(jun15 + 10 * hour, first[0])
        assertEquals(jun15 + 10 * hour + minute, second[0])
        assertTrue(first.all { (it - jun15 - 10 * hour) % tenMinutes == 0L })
        assertTrue(second.all { (it - jun15 - 10 * hour - minute) % tenMinutes == 0L })
        assertEquals(first.size, second.size)
    }

    @Test
    fun `a ladder stops before midnight`() {
        val todays = ladders(
            ladderHabit(1, minuteOfDay = 21 * 60, snoozeMinutes = 45),
            now = jun15 + 20 * hour,
        ).todays()
        val nine = jun15 + 21 * hour
        assertEquals(
            listOf(nine, nine + 45 * minute, nine + 105 * minute, nine + 165 * minute),
            todays.map {
                it.fireAtMs
            },
        )
        assertTrue(todays.all { it.fireAtMs < jun15 + day })
    }

    @Test
    fun `a skipped day plans nothing more today`() {
        val plan = ladders(
            ladderHabit(1, skipped = true, lastRing = jun15 + 10 * hour),
            now =
            jun15 + 10 * hour + 30 * minute,
        )
        assertTrue(plan.todays().isEmpty())
        assertEquals(jun15 + day + 10 * hour, plan.rings.first().fireAtMs)
    }

    @Test
    fun `a held habit plans no re-rings today but keeps a first ring not yet rung`() {
        val notYetRung = ladders(ladderHabit(1, held = true)).todays()
        assertEquals(listOf(jun15 + 10 * hour), notYetRung.map { it.fireAtMs })
        assertEquals(NudgeDay.Ring.FIRST, notYetRung.single().ring)

        val rung = ladders(ladderHabit(1, held = true, lastRing = jun15 + 10 * hour), now = jun15 + 11 * hour)
        assertTrue(rung.todays().isEmpty())
    }

    @Test
    fun `after the other habits check-out the ladder resumes one interval later`() {
        val habit = ladderHabit(1, lastRing = jun15 + 10 * hour, lastCheckOut = jun15 + 11 * hour)
        val todays = ladders(habit, now = jun15 + 11 * hour + 5 * minute).todays()
        assertEquals(jun15 + 11 * hour + tenMinutes, todays.first().fireAtMs)
    }

    @Test
    fun `a snooze moves todays ladder to one interval after it`() {
        val habit = ladderHabit(1, lastRing = jun15 + 10 * hour, lastSnooze = jun15 + 10 * hour + 7 * minute)
        val todays = ladders(habit, now = jun15 + 10 * hour + 8 * minute).todays()
        assertEquals(jun15 + 10 * hour + 17 * minute, todays.first().fireAtMs)
    }

    @Test
    fun `every ring of a day carries that days wording`() {
        val plan = ladders(ladderHabit(1), ladderHabit(2, minuteOfDay = 12 * 60, sessionToday = true))
        for ((_, rings) in plan.rings.groupBy { it.habitId to it.date }) {
            assertEquals(1, rings.map { it.titleKey to it.bodyKey }.toSet().size, "${rings.first()}")
        }
    }

    @Test
    fun `todays rung wording is reused`() {
        val habit = ladderHabit(
            1,
            lastRing = jun15 + 10 * hour,
            todaysWording = RingWording("not_started.t2", "not_started.b1"),
            shown = mapOf("not_started.t2" to jun15 + 10 * hour, "not_started.b1" to jun15 + 10 * hour),
        )
        val todays = ladders(habit, now = jun15 + 10 * hour + minute).todays()
        assertTrue(todays.isNotEmpty())
        assertTrue(todays.all { it.titleKey == "not_started.t2" && it.bodyKey == "not_started.b1" })
    }

    @Test
    fun `a long snoozes unused share goes to other ladders`() {
        val late = ladderHabit(1, minuteOfDay = 21 * 60, snoozeMinutes = 45)
        val early = ladderHabit(2)
        val plan = ladders(late, early)
        // Two habits: 13 days of first rings each, 26 slots left. Today the late ladder uses 3 and the
        // early one 15; tomorrow's 8 go round-robin until the late ladder's 3 run out, then all to the early one.
        assertEquals(6, plan.rings.count { it.habitId == habitId(1L) && it.ring == NudgeDay.Ring.AGAIN })
        assertEquals(20, plan.rings.count { it.habitId == habitId(2L) && it.ring == NudgeDay.Ring.AGAIN })
        assertEquals(NudgePlan.BUDGET, plan.rings.size)
    }

    @Test
    fun `the plan is sorted and every ring is inside its band`() {
        val habits =
            listOf(ladderHabit(1, minuteOfDay = 9 * 60 + 30), ladderHabit(2, minuteOfDay = 7 * 60), ladderHabit(3))
        val minutes = habits.associate { it.habitId to it.today.reminderMinute }
        val plan = NudgePlan.planLadders(habits, jun15 + 9 * hour, TimeZone.UTC, copy)
        assertEquals(plan.rings.sortedWith(compareBy({ it.fireAtMs }, { it.habitId })), plan.rings)
        for (ring in plan.rings) {
            val band = NudgeSchedule.bandOn(ring.date, TimeZone.UTC, minutes.getValue(ring.habitId))
            assertTrue(ring.fireAtMs in band, "$ring")
        }
    }

    @Test
    fun `the cut is reported when todays ladder is truncated`() {
        // Six habits leave 52 - 24 first rings = 28 re-rings, four rounds of six and four more today.
        val six = (1L..6L).map { ladderHabit(it, minuteOfDay = (9 + it.toInt()) * 60) }
        val plan = ladders(*six.toTypedArray())
        assertEquals(NudgePlan.BUDGET, plan.rings.size)
        assertTrue(plan.truncatedAtMs!! < jun15 + day, "${plan.truncatedAtMs}")
        val fits = ladders(ladderHabit(1, minuteOfDay = 21 * 60, snoozeMinutes = 45), now = jun15 + 20 * hour)
        assertNull(fits.truncatedAtMs)
    }

    @Test
    fun `no habits plan nothing`() {
        assertEquals(RingPlan(emptyList(), null), NudgePlan.planLadders(emptyList(), jun15, TimeZone.UTC, copy))
    }

    @Test
    fun `first rings of consecutive days turn round the whole pool before a line repeats`() {
        val firsts = ladders(ladderHabit(1)).rings.filter { it.ring == NudgeDay.Ring.FIRST }
        assertNotEquals(firsts[0].titleKey, firsts[1].titleKey)
        assertEquals(firsts[0].titleKey, firsts[2].titleKey)
        assertNotEquals(firsts[0].bodyKey, firsts[1].bodyKey)
        assertEquals(firsts[0].bodyKey, firsts[2].bodyKey)
    }

    @Test
    fun `wording shown before the plan is picked last`() {
        val plan = ladders(ladderHabit(1, shown = mapOf("not_started.t1" to jun15 - day)))
        assertEquals("not_started.t2", plan.rings.first().titleKey)
    }

    @Test
    fun `later ladder days turn returning as empty days add up after a session`() {
        val firsts = ladders(ladderHabit(1, sessionToday = true)).rings.filter { it.ring == NudgeDay.Ring.FIRST }
        assertEquals(
            listOf(Voice.STEADY, Voice.STEADY, Voice.RETURNING),
            firsts.take(3).map {
                it.voice
            },
            "days 16, 17 and 18",
        )

        val lapsed = ladders(ladderHabit(1, lastSession = LocalDate(2026, 6, 10)))
        assertTrue(lapsed.rings.all { it.voice == Voice.RETURNING })
    }

    @Test
    fun `steps count on from what rang today and from nought on later days`() {
        val plan = ladders(ladderHabit(1, lastRing = jun15 + 10 * hour), now = jun15 + 10 * hour + 3 * minute)
        val todays = plan.todays()
        assertEquals((1..todays.size).toList(), todays.map { it.step })
        val tomorrows = plan.rings.filter { it.date == jun16 }
        assertEquals(tomorrows.indices.toList(), tomorrows.map { it.step })
        assertEquals(NudgeDay.Ring.FIRST, tomorrows.first().ring)
    }

    @Test
    fun `rings due together keep the order the habits are given in`() {
        val plan = ladders(ladderHabit(2), ladderHabit(1), now = jun15 + 9 * hour)
        assertEquals(listOf(habitId(2), habitId(1)), plan.rings.take(2).map { it.habitId })
    }

    @Test
    fun `a habit saved late plans nothing today and tomorrow whole`() {
        val plan = ladders(ladderHabit(1, savedAt = jun15 + 15 * hour), now = jun15 + 15 * hour)
        assertTrue(plan.todays().isEmpty())
        val tomorrows = plan.rings.filter { it.date == jun16 }
        assertEquals(jun15 + 34 * hour, tomorrows.first().fireAtMs)
        assertEquals(NudgeDay.Ring.FIRST, tomorrows.first().ring)
        assertEquals(1 + tenMinuteBackOff.size, tomorrows.size)
    }
}
