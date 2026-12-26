package com.checkin.app.data.local

import com.checkin.app.notify.NotificationChannels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class HabitTest {

    /** A habit's channel is named from its id, so it is the same on every device the record reaches. */
    @Test
    fun `a habit's channel is built from its id`() {
        val habit = Habit(id = "0190f6a2-6c1e-7a00-8000-000000000001", name = "Gym", createdAt = 0L)
        assertEquals("nudge_h_0190f6a2-6c1e-7a00-8000-000000000001", habit.channelId)
    }

    /** The pre-habits channel is retired, never reused for a habit: its settings were the old habit's. */
    @Test
    fun `no habit takes the pre-habits reminder channel`() {
        assertNotEquals(NotificationChannels.NUDGE, Habit(id = "", name = null, createdAt = 0L).channelId)
    }
}
