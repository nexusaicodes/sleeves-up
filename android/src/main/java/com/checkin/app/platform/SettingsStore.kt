package com.checkin.app.platform

import kotlinx.coroutines.flow.Flow

/**
 * The `settings` store, backed up with the record (docs/target/app-data.md §8): the habit last chosen
 * in the switcher or by a tap. A hint only: what is shown is derived (`RecordDays.selectionShown`),
 * so a stale or missing id falls back to the first active habit.
 */
class SettingsStore(private val values: KeyValues) {

    fun selectedHabitId(): String? = values.string(SELECTED_HABIT_ID)

    fun selectedHabitIdFlow(): Flow<String?> = values.flowOf(SELECTED_HABIT_ID) { string(it) }

    fun setSelectedHabitId(id: String?) = values.put(SELECTED_HABIT_ID, id)

    companion object {
        const val FILE = "settings"
        const val SELECTED_HABIT_ID = "selected_habit_id"
    }
}
