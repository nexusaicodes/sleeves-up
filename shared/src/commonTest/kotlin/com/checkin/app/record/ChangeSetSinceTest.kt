package com.checkin.app.record

import com.checkin.app.record.RecordFixtures.HABIT_2
import com.checkin.app.record.RecordFixtures.HOUR
import com.checkin.app.record.RecordFixtures.T0
import com.checkin.app.record.RecordFixtures.event
import com.checkin.app.record.RecordFixtures.habit
import com.checkin.app.record.RecordFixtures.id
import com.checkin.app.record.RecordFixtures.nudge
import com.checkin.app.record.RecordFixtures.session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a record holds that an earlier reading of it did not. */
class ChangeSetSinceTest {
    private val open = session()
    private val earlier = ChangeSet.of(listOf(open)).copy(
        habits = listOf(habit()),
        nudges = listOf(nudge()),
        nudgeEvents = listOf(event()),
    )

    @Test
    fun `an unchanged record has no changes`() = assertTrue(earlier.since(earlier).isEmpty)

    @Test
    fun `everything is new since an empty record`() = assertEquals(earlier, earlier.since(ChangeSet()))

    @Test
    fun `new and edited habits are changes`() {
        val edited = habit(name = "Piano", updatedAt = T0 + HOUR)
        val added = habit(id = HABIT_2, name = "Gym")

        assertEquals(
            ChangeSet(habits = listOf(edited, added)),
            earlier.copy(habits = listOf(edited, added)).since(earlier),
        )
    }

    @Test
    fun `a session closed or added comes with its meta`() {
        val closed = session(endedAt = T0 + HOUR)
        val added = session(id = id(101), startedAt = T0 + 2 * HOUR)
        val now = ChangeSet.of(listOf(closed, added))

        assertEquals(now, now.since(ChangeSet.of(listOf(open))))
    }

    @Test
    fun `a session whose meta alone changed comes whole`() {
        val here = session(endedAt = T0 + HOUR)
        val there = session(endedAt = T0 + HOUR, endDevice = RecordFixtures.DEVICE_B)

        assertEquals(ChangeSet.of(listOf(there)), ChangeSet.of(listOf(there)).since(ChangeSet.of(listOf(here))))
    }

    @Test
    fun `a new event brings its nudge and only its own`() {
        val other = nudge(step = 1, dueAt = T0 + HOUR)
        val before = earlier.copy(nudges = listOf(nudge(), other))
        val snoozed = event(id = id(501), kind = NudgeEventKind.SNOOZED)

        assertEquals(
            ChangeSet(nudges = listOf(nudge()), nudgeEvents = listOf(snoozed)),
            before.copy(nudgeEvents = before.nudgeEvents + snoozed).since(before),
        )
    }

    @Test
    fun `a row pruned since is not a change`() =
        assertTrue(earlier.copy(nudges = emptyList(), nudgeEvents = emptyList()).since(earlier).isEmpty)
}
