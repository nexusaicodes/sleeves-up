package com.checkin.app.testing

import com.checkin.app.data.local.Habit
import com.checkin.app.notify.nudge.NudgeResponses

class FakeNudgeResponses : NudgeResponses {
    /** Each tapped habit's uuid, in order. */
    val tapped = mutableListOf<String>()

    override fun tapped(habit: Habit) {
        tapped += habit.uuid
    }
}
