package com.checkin.app.notify.nudge

import com.checkin.app.data.local.Habit
import com.checkin.app.record.NudgeEventKind

/**
 * What a reminder pass, re-arm or answer does, unguarded: [NudgeDispatcher]'s work, as
 * [GuardedNudges] calls it.
 */
interface NudgeWork : PostedNudges {
    /** Rings what is due and arms the next alarm; the habits rung. */
    suspend fun runOnce(): List<Habit>

    /** Arms the next alarm without ringing anything. */
    suspend fun rearm()

    /** Records an answer of [kind] to the ring of [day] (null for a tap), clears it and re-arms. */
    suspend fun respond(habitId: String, kind: NudgeEventKind, day: String?, step: Int?)
}

/** What brings another device's check-in here before a pass decides whether to ring. */
fun interface NudgeCatchUp {
    suspend fun catchUp()
}

/** Re-arms the habit-reminder alarm in the background, after a write that moved it. Never throws. */
fun interface NudgeRearm {
    fun launchRearm()
}
