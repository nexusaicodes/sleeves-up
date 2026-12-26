package com.checkin.app.ui.presence

import com.checkin.app.ui.presence.PresenceCheckSignal
import com.checkin.app.ui.presence.PresenceCheckSignal.Reason
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The signal is a process-global object with no owner to reset it, so every test clears up after
 * itself — and its expiry is the only thing standing between an abandoned gate and a check-in
 * written hours later onto a row nothing in the app can edit.
 */
class PresenceCheckSignalTest {

    private val raisedAt = 1_000_000L

    @After
    fun tearDown() = PresenceCheckSignal.clear()

    @Test
    fun `a fresh request survives`() {
        PresenceCheckSignal.raise(Reason.CHECK_IN, raisedAt)

        assertTrue(PresenceCheckSignal.expireIfStale(raisedAt))
        assertEquals(Reason.CHECK_IN, PresenceCheckSignal.request.value.reason)
    }

    @Test
    fun `a request survives the round trip out to system settings and back`() {
        // The camera-recovery screen's only escape hatch leaves the app; the user is expected back.
        PresenceCheckSignal.raise(Reason.CHECK_OUT_FROM_TIMER, raisedAt)

        val thirtySecondsLater = raisedAt + 30_000L
        assertTrue(PresenceCheckSignal.expireIfStale(thirtySecondsLater))
        assertEquals(Reason.CHECK_OUT_FROM_TIMER, PresenceCheckSignal.request.value.reason)
    }

    @Test
    fun `a request the user walked away from is dropped`() {
        // The nudge tapped in the morning, abandoned on the disclosure, reopened that evening.
        PresenceCheckSignal.raise(Reason.CHECK_IN, raisedAt)

        val twelveHoursLater = raisedAt + 12 * 60 * 60 * 1000L
        assertFalse(PresenceCheckSignal.expireIfStale(twelveHoursLater))
        assertEquals(Reason.NONE, PresenceCheckSignal.request.value.reason)
    }

    @Test
    fun `the boundary belongs to the live side`() {
        PresenceCheckSignal.raise(Reason.CHECK_OUT_FROM_TIMER, raisedAt)

        assertTrue(PresenceCheckSignal.expireIfStale(raisedAt + PresenceCheckSignal.EXPIRY_MS))
        assertFalse(PresenceCheckSignal.expireIfStale(raisedAt + PresenceCheckSignal.EXPIRY_MS + 1))
    }

    @Test
    fun `an absent request stays absent however much time passes`() {
        // Nothing was asked for, so nothing may be reported as live — expiry must not invent one.
        assertFalse(PresenceCheckSignal.expireIfStale(raisedAt))
        assertEquals(Reason.NONE, PresenceCheckSignal.request.value.reason)
    }

    @Test
    fun `clearing resets the stamp so the next request is judged on its own age`() {
        PresenceCheckSignal.raise(Reason.CHECK_IN, raisedAt)
        PresenceCheckSignal.clear()

        // Raised much later: it is fresh at that moment, and must not inherit the old timestamp.
        val muchLater = raisedAt + 12 * 60 * 60 * 1000L
        PresenceCheckSignal.raise(Reason.CHECK_IN, muchLater)
        assertTrue(PresenceCheckSignal.expireIfStale(muchLater))
        assertEquals(Reason.CHECK_IN, PresenceCheckSignal.request.value.reason)
    }

    /** The habit rides with the reason in one value, so the two cannot be read from different moments. */
    @Test
    fun `a check-in request carries its habit, and clearing drops both`() {
        PresenceCheckSignal.raise(Reason.CHECK_IN, raisedAt, habitId = "habit-4")

        assertEquals(
            PresenceCheckSignal.Request(Reason.CHECK_IN, habitId = "habit-4"),
            PresenceCheckSignal.request.value,
        )

        PresenceCheckSignal.clear()
        assertEquals(PresenceCheckSignal.Request.NONE, PresenceCheckSignal.request.value)
    }

    /** The widget's button with a choice to make: the picker is a check-in still waiting on its habit. */
    @Test
    fun `choosing is a check-in with no habit, and a check-in with one is not choosing`() {
        PresenceCheckSignal.choose(raisedAt)

        assertTrue(PresenceCheckSignal.request.value.choosingHabit)
        assertEquals(Reason.CHECK_IN, PresenceCheckSignal.request.value.reason)

        PresenceCheckSignal.raise(Reason.CHECK_IN, raisedAt, habitId = "habit-4")
        assertFalse(PresenceCheckSignal.request.value.choosingHabit)
        PresenceCheckSignal.raise(Reason.CHECK_OUT_FROM_WIDGET, raisedAt)
        assertFalse(PresenceCheckSignal.request.value.choosingHabit)
    }

    /** A picker left on screen and the app sent home expires exactly as an abandoned gate does. */
    @Test
    fun `an abandoned picker is dropped like an abandoned gate`() {
        PresenceCheckSignal.choose(raisedAt)

        assertFalse(PresenceCheckSignal.expireIfStale(raisedAt + PresenceCheckSignal.EXPIRY_MS + 1))
        assertEquals(PresenceCheckSignal.Request.NONE, PresenceCheckSignal.request.value)
    }

    /** The pick is a fresh raise, so the gate it opens gets its own ten minutes, not the picker's. */
    @Test
    fun `a pick restamps the request`() {
        PresenceCheckSignal.choose(raisedAt)
        val pickedAt = raisedAt + PresenceCheckSignal.EXPIRY_MS - 1
        PresenceCheckSignal.raise(Reason.CHECK_IN, pickedAt, habitId = "habit-4")

        assertTrue(PresenceCheckSignal.expireIfStale(pickedAt + PresenceCheckSignal.EXPIRY_MS))
        assertEquals("habit-4", PresenceCheckSignal.request.value.habitId)
    }
}
