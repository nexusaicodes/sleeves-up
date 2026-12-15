package com.checkin.app.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SyncRowsTest {

    private val here = "device-here"
    private val there = "device-there"

    private fun fresh(stoppedAt: Long? = null, closedBy: String? = null) = SyncSession(
        uuid = "s1",
        habitUuid = "h1",
        startedAt = 1_000L,
        dateKey = "2026-06-15",
        zone = "Asia/Kolkata",
        startedOn = here,
        stoppedAt = stoppedAt,
        closedBy = closedBy,
        closedOn = stoppedAt?.let { here },
    )

    @Test
    fun `a session the server never saw was made here`() {
        assertEquals(fresh(), SyncRows.session(fresh(), known = null))
    }

    @Test
    fun `the server's copy keeps who checked in and where`() {
        val known = fresh().copy(startedOn = there, zone = "Europe/London")
        val read = SyncRows.session(fresh(), known)
        assertEquals(there, read.startedOn)
        assertEquals("Europe/London", read.zone)
    }

    @Test
    fun `an unchanged close keeps the device that made it`() {
        val known = fresh(stoppedAt = 5_000L, closedBy = "in_app").copy(startedOn = there, closedOn = there)
        assertEquals(there, SyncRows.session(fresh(stoppedAt = 5_000L, closedBy = "in_app"), known).closedOn)
    }

    @Test
    fun `a close the server has not seen was made here`() {
        val known = fresh().copy(startedOn = there)
        val read = SyncRows.session(fresh(stoppedAt = 5_000L, closedBy = "in_app"), known)
        assertEquals(there, read.startedOn)
        assertEquals(here, read.closedOn)
    }

    private val habit = SyncHabit("h1", "Gym", false, 0L, 540, 10, editedAt = 0L, editedBy = here)

    @Test
    fun `an unedited habit is the server's copy`() {
        val known = habit.copy(editedAt = 77L, editedBy = there)
        assertSame(known, SyncRows.habit(habit, known, here, nowMs = 99L))
    }

    @Test
    fun `an edited or new habit is stamped now on this device`() {
        val known = habit.copy(name = "Run", editedAt = 77L, editedBy = there)
        assertEquals(habit.copy(editedAt = 99L, editedBy = here), SyncRows.habit(habit, known, here, nowMs = 99L))
        assertEquals(habit.copy(editedAt = 99L, editedBy = here), SyncRows.habit(habit, null, here, nowMs = 99L))
    }

    @Test
    fun `only what the server lacks is pushed`() {
        val known = SyncRecord(sessions = listOf(fresh()), habits = listOf(habit))
        val closed = fresh(stoppedAt = 5_000L, closedBy = "in_app")
        val merged = SyncRecord(sessions = listOf(closed), habits = listOf(habit))
        assertEquals(SyncRecord(sessions = listOf(closed)), SyncRows.changedSince(known, merged))
        assertTrue(SyncRows.isEmpty(SyncRows.changedSince(known, known)))
    }

    @Test
    fun `a lease reply reads as free or held or no answer`() {
        val lease = SyncWire.Lease("s9", there, 9_000L)
        assertEquals(SessionLeases.LeaseAnswer.Free, SessionLeases.answerOf(SyncWire.LeaseReply(granted = true)))
        assertEquals(
            SessionLeases.LeaseAnswer.Held(lease.toLease()),
            SessionLeases.answerOf(SyncWire.LeaseReply(granted = false, held = lease)),
        )
        assertEquals(
            SessionLeases.LeaseAnswer.Unreachable,
            SessionLeases.answerOf(SyncWire.LeaseReply(granted = false)),
        )
        assertEquals(SessionLeases.LeaseAnswer.Unreachable, SessionLeases.answerOf(null))
    }

    @Test
    fun `the saved copy is known over the pulled one`() {
        val habit = SyncHabit("h1", "Gym", false, 1L, 600, 10, editedAt = 5L, editedBy = here)
        val renamed = habit.copy(name = "Piano", editedAt = 9L, editedBy = there)
        val newcomer = habit.copy(uuid = "h2", name = "Run")
        val known = SyncRows.known(
            synced = SyncRecord(habits = listOf(habit)),
            pulled = SyncRecord(habits = listOf(renamed, newcomer)),
        )
        assertEquals(listOf(habit, newcomer), known.habits)
        // Read against it, the older copy here is no edit, so the rename wins the merge.
        assertSame(habit, SyncRows.habit(habit, known.habits.first(), here, nowMs = 99L))
    }
}
