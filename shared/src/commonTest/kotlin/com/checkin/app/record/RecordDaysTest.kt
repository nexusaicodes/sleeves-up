package com.checkin.app.record

import com.checkin.app.data.local.ClosedBy
import com.checkin.app.record.RecordFixtures.HABIT_1
import com.checkin.app.record.RecordFixtures.HABIT_2
import com.checkin.app.record.RecordFixtures.HOUR
import com.checkin.app.record.RecordFixtures.T0
import com.checkin.app.record.RecordFixtures.event
import com.checkin.app.record.RecordFixtures.habit
import com.checkin.app.record.RecordFixtures.session
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordDaysTest {

    @Test
    fun `a session's day and midnight are in its own zone`() {
        // 2025-12-21T21:00Z is already the 22nd in Dubai (UTC+4).
        val start = T0 + 12 * HOUR
        assertEquals(LocalDate(2025, 12, 22), RecordDays.dayOf(start, "Asia/Dubai"))
        assertEquals(LocalDate(2025, 12, 21), RecordDays.dayOf(start, "Europe/London"))
        // Midnight ending the 22nd in Dubai is 2025-12-22T20:00Z.
        assertEquals(T0 + 35 * HOUR, RecordDays.midnightOf(start, "Asia/Dubai"))
    }

    @Test
    fun `the window holds every zone's version of the days`() {
        val day = LocalDate(2025, 12, 21)
        val window = RecordDays.window(day, day)
        listOf("Pacific/Kiritimati", "Pacific/Pago_Pago", "UTC").forEach { zone ->
            fun at(hour: Int, minute: Int) = LocalDateTime(2025, 12, 21, hour, minute)
                .toInstant(TimeZoneContext.System.get(zone), TransitionHandler.REJECT_TRANSITIONS).toEpochMilliseconds()
            val first = at(0, 0)
            val last = at(23, 59)
            assertTrue(first in window && last in window, zone)
        }
    }

    @Test
    fun `aggregates sum closed sessions by derived day`() {
        val sessions = listOf(
            session(id = RecordFixtures.id(1), startedAt = T0, endedAt = T0 + HOUR),
            session(
                id = RecordFixtures.id(2),
                startedAt = T0 + 2 * HOUR,
                endedAt = T0 + 3 * HOUR,
                endReason = EndReason.CHECKED_OUT,
                endSource = EndSource.SESSION_REMINDER,
            ),
            session(id = RecordFixtures.id(3), startedAt = T0 + 4 * HOUR),
        )
        val day = RecordDays.aggregates(sessions).single()
        assertEquals("2025-12-21", day.dateKey)
        assertEquals(2 * HOUR, day.totalDurationMs)
        assertEquals(2, day.sessionCount)
        assertEquals(1, day.inAppCheckOuts)
        assertEquals(1, day.reminderNotificationCheckOuts)
    }

    @Test
    fun `a close's reason and source map to the frozen export value`() {
        val s = session(endedAt = T0 + 1)
        assertEquals(ClosedBy.IN_APP, RecordDays.closedBy(s.meta.copy(endSource = null)))
        assertEquals(
            ClosedBy.HANDOVER,
            RecordDays.closedBy(s.meta.copy(endReason = EndReason.HANDOVER, endSource = null)),
        )
        assertNull(RecordDays.closedBy(session().meta))
    }

    @Test
    fun `the selection shown prefers the open session then the stored then the first`() {
        val active = listOf(habit(HABIT_1), habit(HABIT_2, name = "Run"))
        assertEquals(HABIT_2, RecordDays.selectionShown(HABIT_2, HABIT_1, active))
        assertEquals(HABIT_2, RecordDays.selectionShown(null, HABIT_2, active))
        assertEquals(HABIT_1, RecordDays.selectionShown(null, RecordFixtures.HABIT_3, active))
        assertNull(RecordDays.selectionShown(null, null, emptyList()))
    }

    @Test
    fun `a ring shown on two devices counts once at its earliest`() {
        val facts = NudgeRecord.facts(
            nowMs = T0 + HOUR,
            reminderMinute = 600,
            snoozeMinutes = 10,
            habitSavedAtMs = 0L,
            todaysEvents = listOf(
                event(id = RecordFixtures.id(1), at = T0 + 5_000, device = RecordFixtures.DEVICE_B),
                event(id = RecordFixtures.id(2), at = T0),
                event(id = RecordFixtures.id(3), step = 1, at = T0 + 600_000),
                event(id = RecordFixtures.id(4), step = 1, kind = NudgeEventKind.TAPPED, at = T0 + 700_000),
            ),
            hasCheckedInToday = false,
            heldByOtherSession = false,
            lastCheckOutTodayMs = null,
        )
        assertEquals(listOf(T0, T0 + 600_000), facts.ringsTodayMs)
        assertEquals(T0 + 700_000, facts.lastSnoozeAtMs)
    }

    @Test
    fun `another device's refusal leaves the day as if it never rang`() {
        val refused = event(kind = NudgeEventKind.REFUSED, device = RecordFixtures.DEVICE_B)
        val refusedNext = refused.copy(id = RecordFixtures.id(3), step = 1)
        assertEquals(emptyList(), NudgeRecord.heardOn(RecordFixtures.DEVICE_A, listOf(refused)))

        val shown = event(id = RecordFixtures.id(2), at = T0 + 5_000)
        val events = NudgeRecord.heardOn(RecordFixtures.DEVICE_A, listOf(refused, shown, refusedNext))
        val facts = factsOf(events)
        assertFalse(facts.refusedToday)
        assertEquals(listOf(T0 + 5_000), facts.ringsTodayMs)
        assertEquals(1, NudgeRecord.nextStep(events))
    }

    @Test
    fun `a refusal ends the day on the device it happened on`() {
        val refused = event(kind = NudgeEventKind.REFUSED, device = RecordFixtures.DEVICE_B)
        assertTrue(factsOf(NudgeRecord.heardOn(RecordFixtures.DEVICE_B, listOf(refused))).refusedToday)
    }

    private fun factsOf(events: List<NudgeEventRow>) = NudgeRecord.facts(
        nowMs = T0 + HOUR,
        reminderMinute = 600,
        snoozeMinutes = 10,
        habitSavedAtMs = 0L,
        todaysEvents = events,
        hasCheckedInToday = false,
        heldByOtherSession = false,
        lastCheckOutTodayMs = null,
    )

    @Test
    fun `a nudge's state is its latest event and steps follow the day's highest`() {
        assertEquals(
            NudgeEventKind.SKIPPED,
            NudgeRecord.stateOf(
                listOf(
                    event(at = T0),
                    event(
                        id = RecordFixtures.id(9),
                        kind = NudgeEventKind.SKIPPED,
                        at =
                        T0 + 1,
                    ),
                ),
            ),
        )
        assertEquals(0, NudgeRecord.nextStep(emptyList()))
        assertEquals(3, NudgeRecord.nextStep(listOf(event(step = 2), event(step = 0))))
    }

    @Test
    fun `wording history keeps each key's last showing`() {
        val history = NudgeRecord.wordingHistory(listOf(event(at = T0), event(id = RecordFixtures.id(2), at = T0 + 9)))
        assertEquals(mapOf("t1" to T0 + 9, "b1" to T0 + 9), history)
        assertEquals("t1", NudgeRecord.todaysWording(listOf(event()))?.titleKey)
        assertEquals(HABIT_1, habit().id)
    }
}
