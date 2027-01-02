package com.checkin.app.data

import com.checkin.app.notify.nudge.NudgeConfig

/**
 * A habit as its form holds it, before anything is checked or stored: the [name] as typed, the minute
 * of the day its first reminder is due and how long it waits between rings. One value from the form
 * to the write, so the two numbers beside each other cannot be passed the wrong way round.
 */
data class HabitDraft(
    val name: String,
    val reminderMinute: Int,
    val snoozeMinutes: Int = NudgeConfig.DEFAULT_SNOOZE_MINUTES,
) {
    /**
     * Whether saving this over [stored] would change nothing, the name compared as it would be stored.
     * Such a save writes nothing, since a write stamps `updated_at`, which can quiet the day's reminders.
     */
    fun sameAs(stored: HabitDraft): Boolean = HabitRules.normalise(name) == HabitRules.normalise(stored.name) &&
        reminderMinute == stored.reminderMinute &&
        snoozeMinutes == stored.snoozeMinutes
}
