package com.checkin.app.testing

import com.checkin.app.notify.nudge.PostedNudges

class FakePostedNudges : PostedNudges {
    val retired = mutableListOf<String>()
    val retireCount: Int get() = retired.size

    override fun retire(habitId: String) {
        retired += habitId
    }
}
