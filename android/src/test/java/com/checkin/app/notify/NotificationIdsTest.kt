package com.checkin.app.notify

import com.checkin.app.notify.NotificationIds
import com.checkin.app.notify.nudge.Nudge
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Posting twice under one id replaces rather than adds, and the senders never see each other: the
 * service, the session reminder and every nudge would each look correct in isolation while one
 * silently took another's place in the tray.
 */
class NotificationIdsTest {

    /** Across habits too: a hundred habits' worth of blocks, every slot, plus every fixed and retired id. */
    @Test
    fun `no two notifications share an id`() {
        val habitIds = (1..100).map { "habit-$it" }.flatMap { habit ->
            (0 until NotificationIds.HABIT_NUDGE_SLOTS).map { NotificationIds.habitNudge(habit, it) }
        }
        val ids = listOf(NotificationIds.TIMER, NotificationIds.SESSION_REMINDER, NotificationIds.SYNC_REFUSAL) +
            NotificationIds.RETIRED_NUDGES + habitIds
        assertEquals(ids.size, ids.toSet().size)
    }

    /** The block is the id's hash folded into the block range; the nudge's slot picks within it. */
    @Test
    fun `a habit's nudge id is its block plus the nudge's slot`() {
        val id = "0190f6a2-6c1e-7a00-8000-000000000001"
        val block = id.hashCode().mod(NotificationIds.HABIT_NUDGE_BLOCKS)
        val expected =
            NotificationIds.HABIT_NUDGE_BASE + block * NotificationIds.HABIT_NUDGE_SLOTS + Nudge.NOT_CHECKED_IN.slot
        assertEquals(expected, Nudge.NOT_CHECKED_IN.notificationIdFor(id))
    }

    /** A slot past the block would land in the next habit's ids. */
    @Test(expected = IllegalArgumentException::class)
    fun `a slot outside a habit's block is refused`() {
        NotificationIds.habitNudge("habit-1", NotificationIds.HABIT_NUDGE_SLOTS)
    }

    /** Every id an earlier build posted a nudge under stays reserved, so nothing new is ever posted under one. */
    @Test
    fun `v3_0's nudge ids stay retired`() {
        assertEquals(listOf(10, 11, 12), NotificationIds.RETIRED_NUDGES)
    }
}
