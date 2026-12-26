package com.checkin.app.sync

import com.checkin.app.record.ChangeSet
import com.checkin.app.record.EndReason
import com.checkin.app.record.HabitStatus
import com.checkin.app.record.RecordFixtures.DEVICE_A
import com.checkin.app.record.RecordFixtures.DEVICE_B
import com.checkin.app.record.RecordFixtures.HABIT_1
import com.checkin.app.record.RecordFixtures.HABIT_2
import com.checkin.app.record.RecordFixtures.HOUR
import com.checkin.app.record.RecordFixtures.T0
import com.checkin.app.record.RecordFixtures.event
import com.checkin.app.record.RecordFixtures.habit
import com.checkin.app.record.RecordFixtures.id
import com.checkin.app.record.RecordFixtures.nudge
import com.checkin.app.record.RecordFixtures.session
import com.checkin.app.record.SessionWithMeta
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The merge matrices of docs/app-data.md §9, one test per cell. */
class RecordMergeTest {

    private fun base(
        habits: List<com.checkin.app.record.HabitRow> = emptyList(),
        sessions: List<SessionWithMeta> = emptyList(),
        nudgeKeys: Set<com.checkin.app.record.NudgeKey> = emptySet(),
        eventIds: Set<String> = emptySet(),
        pending: Set<String> = emptySet(),
    ) = MergeBase(
        habits.associateBy { it.id },
        sessions.associateBy { it.id },
        nudgeKeys,
        eventIds,
        pending,
        deviceId = DEVICE_A,
        retentionCutoffMs = T0 - 60 * 24 * HOUR,
    )

    private fun entry(seq: Long, changeSet: ChangeSet, device: String = DEVICE_B) =
        IncomingEntry(seq, id(seq.toInt() + 9000), device, changeSet)

    // Habits

    @Test
    fun `a habit this device lacks is inserted`() {
        val plan = RecordMerge.plan(base(), listOf(entry(1, ChangeSet(habits = listOf(habit())))))
        assertEquals(listOf(habit()), plan.habits)
    }

    @Test
    fun `a held habit with no pending edit is replaced whole`() {
        val edited = habit(name = "Piano", updatedAt = T0 + 1)
        val plan = RecordMerge.plan(base(listOf(habit())), listOf(entry(1, ChangeSet(habits = listOf(edited)))))
        assertEquals(listOf(edited), plan.habits)
    }

    @Test
    fun `a habit with an edit in the outbox is skipped`() {
        val plan = RecordMerge.plan(
            base(listOf(habit()), pending = setOf(HABIT_1)),
            listOf(entry(1, ChangeSet(habits = listOf(habit(name = "Piano"))))),
        )
        assertTrue(plan.habits.isEmpty())
    }

    @Test
    fun `this device's own habit coming back is skipped`() {
        val plan = RecordMerge.plan(
            base(listOf(habit())),
            listOf(entry(1, ChangeSet(habits = listOf(habit(name = "Old"))), DEVICE_A)),
        )
        assertTrue(plan.habits.isEmpty())
    }

    @Test
    fun `the later entry in server order wins`() {
        val plan = RecordMerge.plan(
            base(),
            listOf(
                entry(2, ChangeSet(habits = listOf(habit(name = "Second")))),
                entry(1, ChangeSet(habits = listOf(habit(name = "First")))),
            ),
        )
        assertEquals("Second", plan.habits.single().name)
    }

    @Test
    fun `an archive of the running habit applies`() {
        val running = session()
        val plan = RecordMerge.plan(
            base(listOf(habit()), listOf(running)),
            listOf(entry(1, ChangeSet(habits = listOf(habit(status = HabitStatus.ARCHIVED))))),
        )
        assertEquals(HabitStatus.ARCHIVED, plan.habits.single().status)
        assertTrue(plan.updates.isEmpty())
    }

    @Test
    fun `merged habits on one minute are separated and the older keeps it`() {
        val older = habit(HABIT_1, createdAt = T0)
        val newer = habit(HABIT_2, name = "Run", createdAt = T0 + 1)
        val plan = RecordMerge.plan(base(listOf(older)), listOf(entry(1, ChangeSet(habits = listOf(newer)))))
        val moved = plan.habits.single()
        assertEquals(HABIT_2, moved.id)
        assertTrue(moved.reminderTime != older.reminderTime)
        assertEquals(newer.updatedAt, moved.updatedAt)
    }

    // Sessions

    @Test
    fun `a session this device lacks is inserted open or closed`() {
        val open = session(id(1))
        val closed = session(id(2), startedAt = T0 - 2 * HOUR, endedAt = T0 - HOUR)
        val plan = RecordMerge.plan(base(), listOf(entry(1, ChangeSet.of(listOf(open, closed)))))
        assertEquals(listOf(closed, open), plan.inserts)
    }

    @Test
    fun `an open copy changes nothing`() {
        val held = session(endedAt = T0 + HOUR)
        assertTrue(
            RecordMerge.plan(base(sessions = listOf(held)), listOf(entry(1, ChangeSet.of(listOf(session()))))).isEmpty,
        )
        assertTrue(
            RecordMerge.plan(
                base(sessions = listOf(session())),
                listOf(entry(1, ChangeSet.of(listOf(session())))),
            ).isEmpty,
        )
    }

    @Test
    fun `an open session here is closed by an incoming close`() {
        val close = session(endedAt = T0 + HOUR, endDevice = DEVICE_B)
        val b = base(sessions = listOf(session()))
        val plan = RecordMerge.plan(b, listOf(entry(1, ChangeSet.of(listOf(close)))))
        assertEquals(listOf(close), plan.updates)
        assertEquals(listOf(close.id), plan.closedOpenSessions(b))
    }

    @Test
    fun `a check-out outranks the day boundary which outranks a handover`() {
        val checkout = session(endedAt = T0 + 5 * HOUR, endDevice = DEVICE_B)
        val boundary = session(endedAt = T0 + HOUR, endReason = EndReason.DAY_BOUNDARY, endDevice = DEVICE_A)
        val handover = session(endedAt = T0 + HOUR, endReason = EndReason.HANDOVER, endDevice = null)
        assertEquals(checkout, RecordMerge.join(boundary, checkout))
        assertEquals(checkout, RecordMerge.join(checkout, boundary))
        assertEquals(boundary, RecordMerge.join(handover, boundary))
    }

    @Test
    fun `then the close made on the device that checked in`() {
        val starter = session(endedAt = T0 + 2 * HOUR, endDevice = DEVICE_A)
        val other = session(endedAt = T0 + HOUR, endDevice = DEVICE_B)
        assertEquals(starter, RecordMerge.join(other, starter))
        assertEquals(starter, RecordMerge.join(starter, other))
    }

    @Test
    fun `then the earlier end and then the lower device with a null one first`() {
        val early =
            session(endedAt = T0 + HOUR, endReason = EndReason.DAY_BOUNDARY, endDevice = DEVICE_B, startDevice = id(77))
        val late =
            session(
                endedAt = T0 + 2 * HOUR,
                endReason = EndReason.DAY_BOUNDARY,
                endDevice = DEVICE_A,
                startDevice = id(77),
            )
        assertEquals(early, RecordMerge.join(late, early))
        val nullDevice = early.copy(meta = early.meta.copy(endDeviceId = null))
        assertEquals(nullDevice, RecordMerge.join(early, nullDevice))
        assertEquals(nullDevice, RecordMerge.join(nullDevice, early))
    }

    @Test
    fun `a losing close here is restamped`() {
        val mine = session(endedAt = T0 + HOUR, endReason = EndReason.DAY_BOUNDARY)
        val theirs = session(endedAt = T0 + 2 * HOUR, endDevice = DEVICE_B)
        val plan = RecordMerge.plan(base(sessions = listOf(mine)), listOf(entry(1, ChangeSet.of(listOf(theirs)))))
        assertEquals(listOf(theirs), plan.updates)
    }

    @Test
    fun `start fields stay as the first copy wrote them`() {
        val held = session()
        val incoming = session(endedAt = T0 + HOUR, startSource = null, startDevice = DEVICE_B, endDevice = DEVICE_B)
        val joined = RecordMerge.join(held, incoming)
        assertEquals(held.meta.startSource, joined.meta.startSource)
        assertEquals(held.meta.startDeviceId, joined.meta.startDeviceId)
        assertEquals(T0 + HOUR, joined.session.endedAt)
    }

    @Test
    fun `two open sessions hand over with closes written before the insert`() {
        val mine = session(id(1), startedAt = T0)
        val theirs = session(id(2), habitId = HABIT_2, startedAt = T0 + HOUR, startDevice = DEVICE_B)
        val plan = RecordMerge.plan(base(sessions = listOf(mine)), listOf(entry(1, ChangeSet.of(listOf(theirs)))))
        val closed = plan.updates.single()
        assertEquals(id(1), closed.id)
        assertEquals(T0 + HOUR, closed.session.endedAt)
        assertEquals(EndReason.HANDOVER, closed.meta.endReason)
        assertEquals(null, closed.meta.endDeviceId)
        assertEquals(listOf(theirs), plan.inserts)
    }

    @Test
    fun `an earlier open session past its midnight closes at it instead`() {
        val mine = session(id(1), startedAt = T0)
        val nextDay = session(id(2), startedAt = T0 + 30 * HOUR, startDevice = DEVICE_B)
        val plan = RecordMerge.plan(base(sessions = listOf(mine)), listOf(entry(1, ChangeSet.of(listOf(nextDay)))))
        assertEquals(EndReason.DAY_BOUNDARY, plan.updates.single().meta.endReason)
        assertEquals(com.checkin.app.record.RecordDays.midnightOf(mine.session), plan.updates.single().session.endedAt)
    }

    @Test
    fun `overlapping closed sessions are kept`() {
        val a = session(id(1), startedAt = T0, endedAt = T0 + 2 * HOUR)
        val b = session(id(2), startedAt = T0 + HOUR, endedAt = T0 + 3 * HOUR, startDevice = DEVICE_B)
        val plan = RecordMerge.plan(base(sessions = listOf(a)), listOf(entry(1, ChangeSet.of(listOf(b)))))
        assertEquals(listOf(b), plan.inserts)
        assertTrue(plan.updates.isEmpty())
    }

    @Test
    fun `the merge is order-free for sessions`() {
        val one = session(endedAt = T0 + HOUR, endDevice = DEVICE_B)
        val two = session(endedAt = T0 + 2 * HOUR, endReason = EndReason.DAY_BOUNDARY, endDevice = DEVICE_B)
        val forward = RecordMerge.plan(
            base(),
            listOf(entry(1, ChangeSet.of(listOf(one))), entry(2, ChangeSet.of(listOf(two)))),
        )
        val backward = RecordMerge.plan(
            base(),
            listOf(entry(1, ChangeSet.of(listOf(two))), entry(2, ChangeSet.of(listOf(one)))),
        )
        assertEquals(forward.inserts, backward.inserts)
    }

    // Nudges and events

    @Test
    fun `nudges insert once and the first copy wins`() {
        val first = nudge(dueAt = T0)
        val second = nudge(dueAt = T0 + 5)
        val plan = RecordMerge.plan(
            base(),
            listOf(entry(1, ChangeSet(nudges = listOf(first))), entry(2, ChangeSet(nudges = listOf(second)))),
        )
        assertEquals(listOf(first), plan.nudges)
        assertTrue(
            RecordMerge.plan(
                base(nudgeKeys = setOf(first.key)),
                listOf(entry(1, ChangeSet(nudges = listOf(second)))),
            ).nudges.isEmpty(),
        )
    }

    @Test
    fun `rows past the window are dropped`() {
        val old = T0 - 61 * 24 * HOUR
        val plan = RecordMerge.plan(
            base(),
            listOf(entry(1, ChangeSet(nudges = listOf(nudge(dueAt = old)), nudgeEvents = listOf(event(at = old))))),
        )
        assertTrue(plan.nudges.isEmpty() && plan.events.isEmpty())
    }

    @Test
    fun `an event needs its nudge here or in the same entry`() {
        val withNudge = RecordMerge.plan(
            base(),
            listOf(entry(1, ChangeSet(nudges = listOf(nudge()), nudgeEvents = listOf(event())))),
        )
        assertEquals(1, withNudge.events.size)
        val held = RecordMerge.plan(
            base(nudgeKeys = setOf(nudge().key)),
            listOf(entry(1, ChangeSet(nudgeEvents = listOf(event())))),
        )
        assertEquals(1, held.events.size)
        val pruned = RecordMerge.plan(base(), listOf(entry(1, ChangeSet(nudgeEvents = listOf(event())))))
        assertTrue(pruned.events.isEmpty())
        val duplicate = RecordMerge.plan(
            base(nudgeKeys = setOf(nudge().key), eventIds = setOf(event().id)),
            listOf(entry(1, ChangeSet(nudgeEvents = listOf(event())))),
        )
        assertTrue(duplicate.events.isEmpty())
    }
}
