package com.checkin.app.testing

import com.checkin.app.notify.nudge.NudgeConfig
import com.checkin.app.notify.nudge.NudgeSchedule
import com.checkin.app.notify.nudge.ReminderSettings
import com.checkin.app.notify.nudge.ReminderSlot
import com.checkin.app.notify.nudge.SharedPrefsReminderSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine

class FakeReminderSettings(vararg minutes: Pair<String, Int>) : ReminderSettings {
    private val stored = MutableStateFlow(minutes.associate { (uuid, m) -> uuid to NudgeSchedule.clampMinute(m) })
    private val snoozes = MutableStateFlow(emptyMap<String, Int>())

    override fun reminderMinute(habitUuid: String): Int = stored.value[habitUuid] ?: NudgeSchedule.DEFAULT_MINUTE

    override fun setReminderMinute(habitUuid: String, minute: Int) {
        stored.value = stored.value + (habitUuid to NudgeSchedule.clampMinute(minute))
    }

    override fun snoozeMinutes(habitUuid: String): Int = snoozes.value[habitUuid] ?: NudgeConfig.DEFAULT_SNOOZE_MINUTES

    override fun setSnoozeMinutes(habitUuid: String, minutes: Int) {
        snoozes.value = snoozes.value + (habitUuid to NudgeConfig.snoozeMinutes(minutes))
    }

    var active: Set<String>? = null
        private set

    override fun earliestMinute(): Int = SharedPrefsReminderSettings.earliest(stored.value, active)

    override fun rememberActive(habitUuids: Set<String>) {
        active = habitUuids
    }

    /** Every list [resolveClashes] was handed, in order. */
    val resolved = mutableListOf<List<String>>()

    override fun resolveClashes(activeInCreationOrder: List<String>): Boolean {
        resolved += activeInCreationOrder
        val moves = NudgeSchedule.clashMoves(activeInCreationOrder.map { ReminderSlot(it, reminderMinute(it)) })
        if (moves.isNotEmpty()) stored.value = stored.value + moves.associate { it.habitUuid to it.minute }
        return moves.isNotEmpty()
    }

    override fun changes(): Flow<Unit> = combine(stored, snoozes) { _, _ -> }
}
