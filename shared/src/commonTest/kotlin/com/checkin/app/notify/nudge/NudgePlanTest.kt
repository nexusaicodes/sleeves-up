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

    private fun habit(
        id: Long,
        minuteOfDay: Int = 10 * 60,
        lastSession: LocalDate? = null,
        sessionToday: Boolean = false,
        shownToday: Boolean = false,
    ) = PlanHabit(id, "uuid-$id", minuteOfDay, lastSession, sessionToday, shownToday, emptyMap())

    private fun plan(vararg habits: PlanHabit, now: Long = jun15 + 9 * hour, lastShown: Long? = null) =
        NudgePlan.plan(habits.toList(), now, TimeZone.UTC, lastShown, copy)

    @Test
    fun `a habit is reminded once a day at its minute for as many days as fit`() {
        val planned = plan(habit(1))
        assertEquals(NudgePlan.MAX_DAYS, planned.size)
        assertEquals((0 until NudgePlan.MAX_DAYS).map { jun15 + it * day + 10 * hour }, planned.map { it.fireAtMs })
        assertTrue(planned.all { it.voice == Voice.NOT_STARTED })
    }

    @Test
    fun `the plan shrinks to keep every habit inside the pending limit`() {
        assertEquals(10, NudgePlan.daysAhead(habitCount = 5))
        assertEquals(0, NudgePlan.daysAhead(habitCount = 0))
        val planned = plan(*(1L..5L).map { habit(it, minuteOfDay = 5 * 60 + it.toInt() * 120) }.toTypedArray())
        assertEquals(50, planned.size)
        assertTrue(planned.size <= NudgePlan.PENDING_LIMIT - NudgePlan.RESERVED)
    }

    @Test
    fun `a day already holding a session or a shown reminder plans nothing for today`() {
        assertEquals(jun15 + day + 10 * hour, plan(habit(1, sessionToday = true)).first().fireAtMs)
        assertEquals(jun15 + day + 10 * hour, plan(habit(1, shownToday = true)).first().fireAtMs)
    }

    @Test
    fun `a band already open is put off by the due-now delay and dropped past midnight`() {
        val afternoon = jun15 + 15 * hour
        assertEquals(afternoon + NudgeConfig.DUE_NOW_DELAY_MS, plan(habit(1), now = afternoon).first().fireAtMs)

        val lateNight = jun15 + 23 * hour + 45 * minute
        assertEquals(jun15 + day + 10 * hour, plan(habit(1), now = lateNight).first().fireAtMs)
    }

    @Test
    fun `the gap defers a later habit's reminder and holds after the last one shown`() {
        val planned = plan(habit(1), habit(2, minuteOfDay = 10 * 60 + 30))
        assertEquals(listOf(jun15 + 10 * hour, jun15 + 11 * hour + 30 * minute), planned.take(2).map { it.fireAtMs })

        val afterShown = plan(habit(1), lastShown = jun15 + 9 * hour + 45 * minute)
        assertEquals(jun15 + 11 * hour + 15 * minute, afterShown.first().fireAtMs)
    }

    @Test
    fun `a reminder the gap pushes past midnight is dropped for that day`() {
        val now = jun15 + 22 * hour + 50 * minute
        val planned = plan(habit(1, minuteOfDay = 21 * 60), now = now, lastShown = jun15 + 22 * hour + 45 * minute)
        assertEquals(jun15 + day + 21 * hour, planned.first().fireAtMs)
    }

    @Test
    fun `later days turn returning as empty days add up after a session`() {
        val voices = plan(habit(1, sessionToday = true)).map { it.voice }
        assertEquals(listOf(Voice.STEADY, Voice.STEADY, Voice.RETURNING), voices.take(3), "days 16, 17 and 18")

        val lapsed = plan(habit(1, lastSession = LocalDate(2026, 6, 10)))
        assertTrue(lapsed.all { it.voice == Voice.RETURNING })
    }

    @Test
    fun `wording turns all the way round before a line repeats`() {
        val planned = plan(habit(1))
        assertNotEquals(planned[0].titleKey, planned[1].titleKey)
        assertEquals(planned[0].titleKey, planned[2].titleKey)
        assertNotEquals(planned[0].bodyKey, planned[1].bodyKey)
        assertEquals(planned[0].bodyKey, planned[2].bodyKey)
    }

    @Test
    fun `wording shown before the plan is the first to wait`() {
        val shown = PlanHabit(1, "uuid-1", 10 * 60, null, false, false, mapOf("not_started.t1" to jun15 - day))
        val planned = NudgePlan.plan(listOf(shown), jun15 + 9 * hour, TimeZone.UTC, null, copy)
        assertEquals("not_started.t2", planned.first().titleKey)
    }

    // --- planLadders ---

    private val tenMinutes = 10 * minute
    private val jun16 = LocalDate(2026, 6, 16)
    private val today = LocalDate(2026, 6, 15)

    private fun ladderHabit(
        id: Long,
        minuteOfDay: Int = 10 * 60,
        snoozeMinutes: Int = NudgeConfig.DEFAULT_SNOOZE_MINUTES,
        lastSession: LocalDate? = null,
        sessionToday: Boolean = false,
        skipped: Boolean = false,
        lastRing: Long? = null,
        lastSnooze: Long? = null,
        held: Boolean = false,
        lastCheckOut: Long? = null,
        todaysWording: RingWording? = null,
        shown: Map<String, Long> = emptyMap(),
    ) = LadderHabit(
        habitId = id,
        uuid = "uuid-$id",
        today = NudgeFacts(
            nowMillis = 0L,
            reminderMinute = minuteOfDay,
            snoozeMinutes = snoozeMinutes,
            hasCheckedInToday = sessionToday,
            skippedToday = skipped,
            refusedToday = false,
            lastRingAtMs = lastRing,
            lastSnoozeAtMs = lastSnooze,
            heldByOtherSession = held,
            lastCheckOutTodayMs = lastCheckOut,
        ),
        lastSessionDayBeforeToday = lastSession,
        todaysWording = todaysWording,
        shownWording = shown,
    )

    private fun ladders(vararg habits: LadderHabit, now: Long = jun15 + 9 * hour) =
        NudgePlan.planLadders(habits.toList(), now, TimeZone.UTC, copy)

    private fun RingPlan.todays(habitId: Long = 1) = rings.filter { it.habitId == habitId && it.date == today }

    @Test
    fun `one habit plans fourteen first rings and spends the rest on todays ladder`() {
        val plan = ladders(ladderHabit(1))
        assertEquals(NudgePlan.BUDGET, plan.rings.size)
        assertEquals(
            (0 until NudgePlan.MAX_DAYS).map { jun15 + it * day + 10 * hour },
            plan.rings.filter { it.ring == NudgeDay.Ring.FIRST }.map { it.fireAtMs },
        )
        // 52 slots less 14 first rings leaves 38 re-rings: 10:10 to 16:20.
        assertEquals(
            (1..38).map { jun15 + 10 * hour + it * tenMinutes },
            plan.rings.filter { it.ring == NudgeDay.Ring.AGAIN }.map { it.fireAtMs },
        )
        assertTrue(plan.rings.filter { it.ring == NudgeDay.Ring.AGAIN }.all { it.date == today })
    }

    @Test
    fun `ladder days ahead split the first ring share`() {
        val expected = mapOf(
            0 to 0, 1 to 14, 2 to 13, 3 to 8, 4 to 6, 5 to 5, 6 to 4, 10 to 2, 14 to 2, 26 to 2, 27 to 1, 60 to 1,
        )
        assertEquals(expected, expected.keys.associateWith { NudgePlan.ladderDaysAhead(it) })
    }

    @Test
    fun `fourteen habits done for today still plan tomorrows first rings`() {
        val plan = ladders(*(1L..14L).map { ladderHabit(it, sessionToday = true) }.toTypedArray())
        assertTrue(plan.todays().isEmpty())
        for (id in 1L..14L) {
            val first = plan.rings.single { it.habitId == id && it.ring == NudgeDay.Ring.FIRST }
            assertEquals(jun15 + day + 10 * hour, first.fireAtMs, "habit $id")
        }
        assertNull(plan.truncatedAtMs)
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
            val again = plan.rings.count { it.habitId == id && it.ring == NudgeDay.Ring.AGAIN }
            assertTrue(again >= 5, "habit $id has $again re-rings")
            assertEquals(5, plan.rings.count { it.habitId == id && it.ring == NudgeDay.Ring.FIRST }, "habit $id")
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
        assertEquals(NudgePlan.BUDGET - (NudgePlan.MAX_DAYS - 1), tomorrows.count { it.ring == NudgeDay.Ring.AGAIN })
        assertNull(plan.truncatedAtMs, "only today's ladders are cut")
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
            listOf(nine, nine + 45 * minute, nine + 90 * minute, nine + 135 * minute),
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
        // Two habits: 13 days of first rings each, 26 slots left; the late ladder can use only 3.
        assertEquals(3, plan.rings.count { it.habitId == 1L && it.ring == NudgeDay.Ring.AGAIN })
        assertEquals(23, plan.rings.count { it.habitId == 2L && it.ring == NudgeDay.Ring.AGAIN })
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
        assertEquals(jun15 + 16 * hour + 30 * minute, ladders(ladderHabit(1)).truncatedAtMs)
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
}
