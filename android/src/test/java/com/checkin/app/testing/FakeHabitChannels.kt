package com.checkin.app.testing

import com.checkin.app.data.local.Habit
import com.checkin.app.notify.HabitChannels

class FakeHabitChannels : HabitChannels {
    val synced = mutableListOf<List<Habit>>()

    override fun sync(habits: List<Habit>) {
        synced += habits
    }

    /** Recorded as a sync of [habit] alone, which is what a test asks of the dispatcher's guard. */
    override fun ensure(habit: Habit) {
        synced += listOf(habit)
    }
}
