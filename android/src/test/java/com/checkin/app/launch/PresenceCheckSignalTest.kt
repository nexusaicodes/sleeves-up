package com.checkin.app.launch

import com.checkin.app.launch.PresenceCheckSignal.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The signal's expiry is the only thing standing between an abandoned gate and a check-in written
 * hours later onto a row nothing in the app can edit.
 */
class PresenceCheckSignalTest {

    private val signal = PresenceCheckSignal()
    private val raisedAt = 1_000_000L

    @Test
    fun `a fresh request survives`() {
        signal.raise(Reason.CHECK_IN, raisedAt)

        assertTrue(signal.expireIfStale(raisedAt))
        assertEquals(Reason.CHECK_IN, signal.request.value.reason)
    }

    @Test
    fun `a request survives the round trip out to system settings and back`() {
        // The camera-recovery screen's only escape hatch leaves the app; the user is expected back.
        signal.raise(Reason.CHECK_OUT_FROM_TIMER, raisedAt)

        val thirtySecondsLater = raisedAt + 30_000L
        assertTrue(signal.expireIfStale(thirtySecondsLater))
        assertEquals(Reason.CHECK_OUT_FROM_TIMER, signal.request.value.reason)
    }

    @Test
    fun `a request the user walked away from is dropped`() {
        // The nudge tapped in the morning, abandoned on the disclosure, reopened that evening.
        signal.raise(Reason.CHECK_IN, raisedAt)

        val twelveHoursLater = raisedAt + 12 * 60 * 60 * 1000L
        assertFalse(signal.expireIfStale(twelveHoursLater))
        assertEquals(Reason.NONE, signal.request.value.reason)
    }

    @Test
    fun `the boundary belongs to the live side`() {
        signal.raise(Reason.CHECK_OUT_FROM_TIMER, raisedAt)

        assertTrue(signal.expireIfStale(raisedAt + GateExpiry.REQUEST_EXPIRY_MS))
        assertFalse(signal.expireIfStale(raisedAt + GateExpiry.REQUEST_EXPIRY_MS + 1))
    }

    @Test
    fun `an absent request stays absent however much time passes`() {
        // Nothing was asked for, so nothing may be reported as live — expiry must not invent one.
        assertFalse(signal.expireIfStale(raisedAt))
        assertEquals(Reason.NONE, signal.request.value.reason)
    }

    @Test
    fun `clearing resets the stamp so the next request is judged on its own age`() {
        signal.raise(Reason.CHECK_IN, raisedAt)
        signal.clear()

        // Raised much later: it is fresh at that moment, and must not inherit the old timestamp.
        val muchLater = raisedAt + 12 * 60 * 60 * 1000L
        signal.raise(Reason.CHECK_IN, muchLater)
        assertTrue(signal.expireIfStale(muchLater))
        assertEquals(Reason.CHECK_IN, signal.request.value.reason)
    }

    /** The habit rides with the reason in one value, so the two cannot be read from different moments. */
    @Test
    fun `a check-in request carries its habit, and clearing drops both`() {
        signal.raise(Reason.CHECK_IN, raisedAt, habitId = "habit-4")

        assertEquals(
            PresenceCheckSignal.Request(Reason.CHECK_IN, habitId = "habit-4"),
            signal.request.value,
        )

        signal.clear()
        assertEquals(PresenceCheckSignal.Request.NONE, signal.request.value)
    }

    /** The widget's button with a choice to make: the picker is a check-in still waiting on its habit. */
    @Test
    fun `choosing is a check-in with no habit, and a check-in with one is not choosing`() {
        signal.choose(raisedAt)

        assertTrue(signal.request.value.choosingHabit)
        assertEquals(Reason.CHECK_IN, signal.request.value.reason)

        signal.raise(Reason.CHECK_IN, raisedAt, habitId = "habit-4")
        assertFalse(signal.request.value.choosingHabit)
        signal.raise(Reason.CHECK_OUT_FROM_WIDGET, raisedAt)
        assertFalse(signal.request.value.choosingHabit)
    }

    /** A picker left on screen and the app sent home expires exactly as an abandoned gate does. */
    @Test
    fun `an abandoned picker is dropped like an abandoned gate`() {
        signal.choose(raisedAt)

        assertFalse(signal.expireIfStale(raisedAt + GateExpiry.REQUEST_EXPIRY_MS + 1))
        assertEquals(PresenceCheckSignal.Request.NONE, signal.request.value)
    }

    /** The pick is a fresh raise, so the gate it opens gets its own ten minutes, not the picker's. */
    @Test
    fun `a pick restamps the request`() {
        signal.choose(raisedAt)
        val pickedAt = raisedAt + GateExpiry.REQUEST_EXPIRY_MS - 1
        signal.raise(Reason.CHECK_IN, pickedAt, habitId = "habit-4")

        assertTrue(signal.expireIfStale(pickedAt + GateExpiry.REQUEST_EXPIRY_MS))
        assertEquals("habit-4", signal.request.value.habitId)
    }
}
