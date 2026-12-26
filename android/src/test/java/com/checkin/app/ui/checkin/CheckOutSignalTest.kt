package com.checkin.app.ui.checkin

import com.checkin.app.data.local.ClosedBy
import com.checkin.app.testing.FakeCheckInSessionDao
import com.checkin.app.testing.FakeHabitDao
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.SEED_HABIT_ID
import com.checkin.app.testing.open
import com.checkin.app.testing.testCheckInRepository
import com.checkin.app.testing.testHabitRepository
import com.checkin.app.ui.checkin.CheckOutSignal
import com.checkin.app.ui.checkin.raiseCheckOutCelebration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

/**
 * The celebration is process-global state shared by two writers, so every test here clears it either
 * side of itself — a leaked `Completed` would otherwise congratulate the next test.
 */
class CheckOutSignalTest {

    @Before
    fun reset() = CheckOutSignal.clear()

    @After
    fun tearDown() = CheckOutSignal.clear()

    @Test
    fun `nothing is celebrated until a session closes`() {
        assertNull(CheckOutSignal.completed.value)
    }

    @Test
    fun `clearing retires the celebration`() {
        CheckOutSignal.raise(
            sessionMs = 1000L,
            dayTotalMs = 1000L,
            daySessionCount = 1,
            habitName = null,
            nowMillis = 0L,
        )
        assertEquals(1000L, CheckOutSignal.completed.value?.sessionMs)

        CheckOutSignal.clear()

        assertNull(CheckOutSignal.completed.value)
    }

    /**
     * Nothing closes the overlay on a timer, so a raise landing as the app is backgrounded has no one
     * to dismiss it. Without this the next launch opens on a congratulation for a session long closed.
     */
    @Test
    fun `a celebration nobody saw is dropped once it is stale`() {
        CheckOutSignal.raise(
            sessionMs = 1000L,
            dayTotalMs = 1000L,
            daySessionCount = 1,
            habitName = null,
            nowMillis = 0L,
        )

        assertFalse(CheckOutSignal.expireIfStale(CheckOutSignal.EXPIRY_MS + 1))

        assertNull(CheckOutSignal.completed.value)
    }

    /** The ordinary case: raised and shown in the same breath, so returning to it must not clear it. */
    @Test
    fun `a celebration inside the window survives`() {
        CheckOutSignal.raise(
            sessionMs = 1000L,
            dayTotalMs = 1000L,
            daySessionCount = 1,
            habitName = null,
            nowMillis = 0L,
        )

        assertTrue(CheckOutSignal.expireIfStale(CheckOutSignal.EXPIRY_MS))

        assertEquals(1000L, CheckOutSignal.completed.value?.sessionMs)
    }

    /** Expiry is measured from the raise, so a second check-out gets its own full window. */
    @Test
    fun `re-raising restarts the window`() {
        CheckOutSignal.raise(
            sessionMs = 1000L,
            dayTotalMs = 1000L,
            daySessionCount = 1,
            habitName = null,
            nowMillis = 0L,
        )
        val late = CheckOutSignal.EXPIRY_MS * 10
        CheckOutSignal.raise(
            sessionMs = 2000L,
            dayTotalMs = 3000L,
            daySessionCount = 2,
            habitName = null,
            nowMillis = late,
        )

        assertTrue(CheckOutSignal.expireIfStale(late + 1))

        assertEquals(2000L, CheckOutSignal.completed.value?.sessionMs)
    }

    /** Nothing raised is nothing to retire — the check must not report a celebration that isn't there. */
    @Test
    fun `expiring an empty signal reports nothing live`() {
        assertFalse(CheckOutSignal.expireIfStale(CheckOutSignal.EXPIRY_MS * 10))

        assertNull(CheckOutSignal.completed.value)
    }

    /** The stored duration, not a recomputed one, so it cannot disagree with the row it describes. */
    @Test
    fun `the raised figures come off the closed row and its own day`() = runBlocking {
        val dao = FakeCheckInSessionDao()
        val day = LocalDate.of(2026, 6, 15)
        val hour = 3_600_000L
        dao.seedCompleted(day.toString(), startedAt = 0L, durationMs = hour)
        val repo = testCheckInRepository(dao, FakeTimeSource(5 * hour, day))
        val session = repo.open()
        val closed = repo.checkOutAt(session.id, session.startedAt + 2 * hour, ClosedBy.IN_APP)

        raiseCheckOutCelebration(repo, habitsOver(dao), closed!!, nowMillis = 0L)

        val completed = CheckOutSignal.completed.value!!
        assertEquals(2 * hour, completed.sessionMs)
        // Both sessions on that day, the just-closed one included.
        assertEquals(3 * hour, completed.dayTotalMs)
        assertEquals(2, completed.daySessionCount)
    }

    /**
     * A session belongs wholly to the day it began on. One opened before midnight and closed after
     * it must report that day, not the empty one it happened to end in — reading "today" instead
     * would congratulate the user against a day holding none of the work.
     */
    @Test
    fun `a session that ends after midnight reports the day it began on`() = runBlocking {
        val dao = FakeCheckInSessionDao()
        val startDay = LocalDate.of(2026, 6, 15)
        val hour = 3_600_000L
        val repo = testCheckInRepository(dao, FakeTimeSource(23 * hour, startDay))
        val session = repo.open()
        // Closed at 01:00 on the following day; the session's day is read from its start.
        val nextDay = FakeTimeSource(hour, startDay.plusDays(1))
        val closed = testCheckInRepository(dao, nextDay).checkOutAt(session.id, nextDay.nowMillis(), ClosedBy.IN_APP)

        raiseCheckOutCelebration(repo, habitsOver(dao), closed!!, nowMillis = 0L)

        val completed = CheckOutSignal.completed.value!!
        assertEquals(2 * hour, completed.sessionMs)
        assertEquals(2 * hour, completed.dayTotalMs)
        assertEquals(1, completed.daySessionCount)
    }

    /** The day figures are the closed session's habit's alone, and the celebration names it. */
    @Test
    fun `the day figures never fold in another habit's sessions`() = runBlocking {
        val dao = FakeCheckInSessionDao()
        val day = LocalDate.of(2026, 6, 15)
        val hour = 3_600_000L
        dao.seedCompleted(day.toString(), startedAt = 0L, durationMs = hour, habitId = "habit-2")
        val repo = testCheckInRepository(dao, FakeTimeSource(5 * hour, day))
        val session = repo.open(SEED_HABIT_ID)
        val closed = repo.checkOutAt(session.id, session.startedAt + hour, ClosedBy.IN_APP)

        raiseCheckOutCelebration(repo, habitsOver(dao), closed!!, nowMillis = 0L)

        val completed = CheckOutSignal.completed.value!!
        assertEquals(hour, completed.dayTotalMs)
        assertEquals(1, completed.daySessionCount)
        assertEquals("Seed", completed.habitName)
    }

    private fun habitsOver(dao: FakeCheckInSessionDao) =
        testHabitRepository(FakeHabitDao(), dao, FakeTimeSource(0L, java.time.LocalDate.of(2026, 6, 15)))
}
