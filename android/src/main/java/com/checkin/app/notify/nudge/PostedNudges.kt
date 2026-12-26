package com.checkin.app.notify.nudge

import com.checkin.app.data.local.Habit

/**
 * Clears a habit's reminder from the tray.
 *
 * A seam with one method, because it has one caller-visible job and callers that must not know how
 * reminders are posted: every check-in writer. A reminder asking for a check-in is stale the moment
 * that habit gets one — left posted, tapping it later runs the user through the full presence gate
 * and then resolves to nothing, which reads as a check-in that silently failed. Only that habit's:
 * another habit's reminder is still true.
 *
 * Takes the row id, not the uuid, because a notification id is built from it (see
 * `NotificationIds.habitNudge`) and every caller already holds the session's habit id.
 *
 * Cancelling only — this seam records nothing; the rings and answers are `NudgeLog`'s.
 */
interface PostedNudges {
    fun retire(habitId: String)
}

/**
 * What a tap on a habit's reminder does to it: the tap counts as a snooze, so if the gate it opens is
 * abandoned, the reminder rings again one snooze length after the tap rather than over the gate.
 */
interface NudgeResponses {
    /** Retires [habit]'s reminder at once and records a snooze in the background, never throwing. */
    fun tapped(habit: Habit)
}
