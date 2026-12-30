package com.checkin.app.notify.nudge

import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.asTimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * One habit's day as the ladder rules read it. Each test breaks one fact at a time away from a habit
 * reminded at 08:00 UTC with the default ten-minute snooze and nothing recorded today.
 */
class NudgeDayTest {

    private val utc = TimeZone.UTC
    private val minute = 60_000L
    private val hour = 60 * minute
    private val snooze = 10 * minute

    // 2026-06-15 00:00 UTC; UTC wall times need no zone rules.
    private val jun15 = 1_781_481_600_000L
    private val jun16 = jun15 + 24 * hour

    private fun utcAt(h: Int, m: Int = 0) = jun15 + h * hour + m * minute

    private fun facts(
        now: Long,
        reminderMinute: Int = 8 * 60,
        snoozeMinutes: Int = 10,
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

    private fun day(facts: NudgeFacts, zone: TimeZone = utc) = NudgeDay.of(facts, zone)

    @Test
    fun `before the band with nothing rung is before band`() {
        assertEquals(NudgeDay.BeforeBand(utcAt(8)), day(facts(utcAt(6))))
    }

    @Test
    fun `the band open with nothing rung is first due`() {
        assertEquals(NudgeDay.FirstDue, day(facts(utcAt(8))))
        assertEquals(NudgeDay.FirstDue, day(facts(utcAt(23, 59))))
    }

    @Test
    fun `a ring is followed by another one snooze length later`() {
        assertEquals(NudgeDay.Ringing(utcAt(8) + snooze), day(facts(utcAt(8, 1), lastRingAtMs = utcAt(8))))
        assertEquals(
            NudgeDay.Ringing(utcAt(8) + 45 * minute),
            day(facts(utcAt(8, 1), snoozeMinutes = 45, lastRingAtMs = utcAt(8))),
        )
    }

    @Test
    fun `a snooze moves the next ring to one interval after the tap`() {
        val tap = utcAt(8, 4)
        assertEquals(
            NudgeDay.Ringing(tap + snooze),
            day(facts(utcAt(8, 5), lastRingAtMs = utcAt(8), lastSnoozeAtMs = tap)),
        )
    }

    @Test
    fun `a snooze older than the last ring does not pull the next ring earlier`() {
        val lastRing = utcAt(9)
        assertEquals(
            NudgeDay.Ringing(lastRing + snooze),
            day(facts(utcAt(9, 1), lastRingAtMs = lastRing, lastSnoozeAtMs = utcAt(8, 5))),
        )
    }

    @Test
    fun `an ignored ladder backs off 10 20 40 then hourly`() {
        val rings = listOf(utcAt(8), utcAt(8, 10), utcAt(8, 30), utcAt(9, 10), utcAt(10, 10))
        val expectedNext = listOf(utcAt(8, 10), utcAt(8, 30), utcAt(9, 10), utcAt(10, 10), utcAt(11, 10))
        for (n in 1..rings.size) {
            val soFar = rings.take(n)
            val next = day(facts(soFar.last() + minute, rings = soFar))
            assertEquals(NudgeDay.Ringing(expectedNext[n - 1]), next, "after $n")
        }
    }

    @Test
    fun `a snooze resets the back-off to the snooze length`() {
        val rings = listOf(utcAt(8), utcAt(8, 10), utcAt(8, 30))
        val snoozedAt = utcAt(8, 32)
        assertEquals(
            NudgeDay.Ringing(snoozedAt + snooze),
            day(facts(utcAt(8, 33), rings = rings, lastSnoozeAtMs = snoozedAt)),
        )
    }

    @Test
    fun `a ring after a snooze counts the back-off from one`() {
        val rings = listOf(utcAt(8), utcAt(8, 10), utcAt(8, 30), utcAt(8, 42), utcAt(8, 52))
        val facts = facts(utcAt(8, 53), rings = rings, lastSnoozeAtMs = utcAt(8, 32))
        assertEquals(2, facts.ringsSinceReset)
        assertEquals(NudgeDay.Ringing(utcAt(8, 52) + 2 * snooze), day(facts))
    }

    @Test
    fun `another habit's check-out resets the back-off`() {
        val rings = listOf(utcAt(8), utcAt(8, 10), utcAt(8, 30), utcAt(9, 10))
        val checkOut = utcAt(9, 40)
        val facts = facts(utcAt(9, 41), rings = rings, lastCheckOutTodayMs = checkOut)
        assertEquals(0, facts.ringsSinceReset)
        assertEquals(NudgeDay.Ringing(checkOut + snooze), day(facts))
    }

    /** A swipe or Clear records no response, so the ladder reads it as a ring left alone. */
    @Test
    fun `a swiped ring does not reset the back-off`() {
        val rings = listOf(utcAt(8), utcAt(8, 10), utcAt(8, 30))
        assertEquals(NudgeDay.Ringing(utcAt(9, 10)), day(facts(utcAt(8, 35), rings = rings)))
    }

    /** Nothing records when the snooze length changed, so the new length takes the step the ladder had reached. */
    @Test
    fun `a snooze length changed mid-ladder keeps its step`() {
        val rings = listOf(utcAt(8), utcAt(8, 10), utcAt(8, 30))
        assertEquals(NudgeDay.Ringing(utcAt(9, 30)), day(facts(utcAt(8, 35), snoozeMinutes = 15, rings = rings)))
    }

    @Test
    fun `skip today silences the rest of the day`() {
        assertEquals(NudgeDay.Skipped, day(facts(utcAt(9), skippedToday = true, lastRingAtMs = utcAt(8))))
        assertEquals(NudgeDay.Skipped, day(facts(utcAt(6), skippedToday = true)))
    }

    /** The facts are today's only, so tomorrow's carry no skip and the day opens as any other. */
    @Test
    fun `tomorrow starts fresh after a skip`() {
        assertEquals(NudgeDay.BeforeBand(jun16 + 8 * hour), day(facts(jun16 + 6 * hour)))
    }

    /** A band opening at 23:59 lasts one minute, so its first ring is its last. */
    @Test
    fun `a ring at the day's last minute is its only ring`() {
        val lastMinute = 23 * 60 + 59
        assertEquals(NudgeDay.FirstDue, day(facts(utcAt(23, 59), reminderMinute = lastMinute)))
        assertEquals(
            NudgeDay.Over,
            day(facts(utcAt(23, 59) + 30_000L, reminderMinute = lastMinute, lastRingAtMs = utcAt(23, 59))),
        )
    }

    /** A first ring slipping past midnight finds the next band not yet open, so its own day never rings. */
    @Test
    fun `a first ring slipping past midnight meets the next day's band unopened`() {
        assertEquals(
            NudgeDay.BeforeBand(jun16 + 23 * hour + 59 * minute),
            day(facts(jun16 + 30 * minute, reminderMinute = 23 * 60 + 59)),
        )
    }

    @Test
    fun `a check-in ends the day whatever else is recorded`() {
        val everything = facts(
            utcAt(9),
            hasCheckedInToday = true,
            skippedToday = true,
            refusedToday = true,
            lastRingAtMs = utcAt(8),
            lastSnoozeAtMs = utcAt(8, 30),
            heldByOtherSession = true,
        )
        assertEquals(NudgeDay.Done, day(everything))
        assertEquals(NudgeDay.Done, day(facts(utcAt(6), hasCheckedInToday = true)))
    }

    @Test
    fun `a refused ring ends the day even after a later snooze`() {
        assertEquals(
            NudgeDay.Refused,
            day(facts(utcAt(9), refusedToday = true, lastRingAtMs = utcAt(8), lastSnoozeAtMs = utcAt(8, 30))),
        )
    }

    @Test
    fun `the first ring is not held by another habit's session`() {
        assertEquals(NudgeDay.FirstDue, day(facts(utcAt(8, 30), heldByOtherSession = true)))
        assertEquals(NudgeDay.BeforeBand(utcAt(8)), day(facts(utcAt(7), heldByOtherSession = true)))
    }

    @Test
    fun `re-rings are held while another habit's session from today is open`() {
        assertEquals(NudgeDay.Held, day(facts(utcAt(9), lastRingAtMs = utcAt(8), heldByOtherSession = true)))
    }

    @Test
    fun `the ladder resumes one interval after the other habit's check-out`() {
        val checkOut = utcAt(11)
        assertEquals(
            NudgeDay.Ringing(checkOut + snooze),
            day(facts(utcAt(11, 1), lastRingAtMs = utcAt(8), lastCheckOutTodayMs = checkOut)),
        )
    }

    @Test
    fun `a check-out before the last ring does not move the next ring`() {
        val lastRing = utcAt(9)
        assertEquals(
            NudgeDay.Ringing(lastRing + snooze),
            day(facts(utcAt(9, 1), lastRingAtMs = lastRing, lastCheckOutTodayMs = utcAt(7))),
        )
    }

    @Test
    fun `a ring that would land at midnight is over`() {
        assertEquals(NudgeDay.Over, day(facts(utcAt(23, 55), lastRingAtMs = utcAt(23, 50))))
        assertEquals(NudgeDay.Ringing(jun16 - minute), day(facts(utcAt(23, 52), lastRingAtMs = utcAt(23, 49))))
    }

    @Test
    fun `a reminder moved later after ringing waits for the new minute`() {
        assertEquals(
            NudgeDay.Ringing(utcAt(15)),
            day(facts(utcAt(9), reminderMinute = 15 * 60, lastRingAtMs = utcAt(8, 30))),
        )
    }

    /** A clock moved back leaves the last ring ahead of now; the ladder waits for it rather than bursting. */
    @Test
    fun `a ring recorded in the future waits beyond it`() {
        val future = utcAt(12)
        assertEquals(NudgeDay.Ringing(future + snooze), day(facts(utcAt(10), lastRingAtMs = future)))
    }

    /**
     * Nuuk falls back at midnight on 2026-10-25, to 23:00 on the 24th, so the 24th's last hour runs
     * twice inside a 21:00 band. A ring at 23:55 -01 is followed ten real minutes later, at 23:05 -02
     * on the same day, not at a wall-clock 00:05 that would end the day. Pinned with java.time.
     */
    @Test
    fun `the interval counts real instants across the Nuuk autumn change`() {
        val nuuk = TimeZoneContext.System.get("America/Nuuk")
        val oct24At2355Summer = 1_792_889_700_000L
        val oct24At2305Standard = 1_792_890_300_000L
        val reminder = 21 * 60
        assertEquals(
            NudgeDay.Ringing(oct24At2305Standard),
            day(facts(oct24At2355Summer + minute, reminderMinute = reminder, lastRingAtMs = oct24At2355Summer), nuuk),
        )
    }

    /** 2026-03-08 in New York is 23 hours long; its ladder ends at its own midnight, pinned with java.time. */
    @Test
    fun `the ladder ends at a short day's own midnight`() {
        val newYork = TimeZoneContext.System.get("America/New_York")
        val mar8At2345Edt = 1_773_027_900_000L
        val mar8At2355Edt = 1_773_028_500_000L
        val mar9Midnight = 1_773_028_800_000L
        val reminder = 21 * 60
        assertEquals(
            NudgeDay.Ringing(mar8At2355Edt),
            day(facts(mar8At2345Edt + minute, reminderMinute = reminder, lastRingAtMs = mar8At2345Edt), newYork),
        )
        // Ten minutes after 23:50 EDT is the midnight itself, which belongs to the next day.
        val mar8At2350Edt = mar9Midnight - snooze
        assertEquals(
            NudgeDay.Over,
            day(facts(mar8At2350Edt + minute, reminderMinute = reminder, lastRingAtMs = mar8At2350Edt), newYork),
        )
    }

    /** The band opens at 08:00: a habit saved from that minute on was not in force when it came. */
    @Test
    fun `a habit saved at or after its minute is silent for the day`() {
        assertEquals(NudgeDay.SavedLate, day(facts(utcAt(8), habitSavedAtMs = utcAt(8))))
        assertEquals(NudgeDay.SavedLate, day(facts(utcAt(20), habitSavedAtMs = utcAt(15))))
    }

    /** The reminder was in force when its minute came, so it was missed and still rings. */
    @Test
    fun `a habit saved before its minute or on an earlier day still rings`() {
        assertEquals(NudgeDay.FirstDue, day(facts(utcAt(14), habitSavedAtMs = utcAt(8) - 1)))
        assertEquals(NudgeDay.FirstDue, day(facts(utcAt(14), habitSavedAtMs = utcAt(15) - 24 * hour)))
    }

    @Test
    fun `a day done skipped or saved late clears its reminder and no other does`() {
        val rang = facts(utcAt(9), lastRingAtMs = utcAt(8, 55))
        assertTrue(day(rang.copy(hasCheckedInToday = true)).clearsReminder)
        assertTrue(day(rang.copy(skippedToday = true)).clearsReminder)
        assertTrue(day(rang.copy(habitSavedAtMs = utcAt(8, 58))).clearsReminder)
        assertFalse(day(rang).clearsReminder)
        assertFalse(day(rang.copy(refusedToday = true)).clearsReminder)
        assertFalse(day(rang.copy(heldByOtherSession = true)).clearsReminder)
        assertFalse(day(facts(utcAt(23, 56), lastRingAtMs = utcAt(23, 55))).clearsReminder)
    }

    @Test
    fun `a late save ends a ladder already ringing`() {
        val rung =
            facts(utcAt(9), lastRingAtMs = utcAt(8), lastSnoozeAtMs = utcAt(8, 30), habitSavedAtMs = utcAt(8, 45))
        assertEquals(NudgeDay.SavedLate, day(rung))
    }

    @Test
    fun `a minute corrected to one still ahead rings today`() {
        val evening = facts(utcAt(15, 1), reminderMinute = 21 * 60, habitSavedAtMs = utcAt(15))
        assertEquals(NudgeDay.BeforeBand(utcAt(21)), day(evening))
        assertEquals(NudgeDay.FirstDue, day(evening.copy(nowMillis = utcAt(21))))
    }

    @Test
    fun `a skip outlasts a minute moved later`() {
        val moved = facts(utcAt(18), reminderMinute = 18 * 60, skippedToday = true, habitSavedAtMs = utcAt(8, 10))
        assertEquals(NudgeDay.Skipped, day(moved))
    }

    @Test
    fun `the day after a late save rings as any other`() {
        assertEquals(NudgeDay.FirstDue, day(facts(utcAt(8) + 24 * hour, habitSavedAtMs = utcAt(15))))
    }

    /** Five hours west the minute has not come yet, so the reminder is in force when it does. */
    @Test
    fun `a late save followed by a westward zone change rings at the minute there`() {
        val west = UtcOffset(hours = -5).asTimeZone()
        val saved = utcAt(9)
        assertEquals(NudgeDay.SavedLate, day(facts(utcAt(10), habitSavedAtMs = saved)))
        assertEquals(NudgeDay.BeforeBand(utcAt(13)), day(facts(utcAt(10), habitSavedAtMs = saved), west))
    }
}
