package com.checkin.app.testing

import com.checkin.app.data.local.Habit
import com.checkin.app.notify.nudge.NudgeWork
import com.checkin.app.record.NudgeEventKind

/** The nudge layer's unguarded work, each call answered by the test. */
class FakeNudgeWork(
    private val onRunOnce: suspend () -> Unit = {},
    private val onRearm: suspend () -> Unit = {},
    private val onRespond: suspend (String, NudgeEventKind, String?, Int?) -> Unit = { _, _, _, _ -> },
    private val onRetire: (String) -> Unit = {},
) : NudgeWork {
    override suspend fun runOnce(): List<Habit> {
        onRunOnce()
        return emptyList()
    }

    override suspend fun rearm() = onRearm()

    override suspend fun respond(habitId: String, kind: NudgeEventKind, day: String?, step: Int?) =
        onRespond(habitId, kind, day, step)

    override fun retire(habitId: String) = onRetire(habitId)
}
