package com.checkin.app.data.local

import android.content.Context
import com.checkin.app.platform.SettingsStore
import com.checkin.app.time.TimeSource

/**
 * What the record's migration reads of today's stores and writes to the new ones
 * (docs/target/app-data.md §11): `reminder_prefs` (each habit's minute and snooze length, by its
 * old uuid) and `session_zone_prefs` (the open session's zone, by its old row id) are read; the
 * selection goes to `settings` under its habit's new id. [retire] deletes the old files once the
 * migrated record has opened, so a migration that has to run again still finds them.
 */
class LegacyStores(
    private val context: Context,
    private val settings: SettingsStore,
    private val timeSource: TimeSource,
) : RecordMigration.Legacy {

    private val reminders get() = context.getSharedPreferences(REMINDER_PREFS, Context.MODE_PRIVATE)
    private val zones get() = context.getSharedPreferences(SESSION_ZONE_PREFS, Context.MODE_PRIVATE)

    override fun reminderMinute(oldHabitUuid: String): Int? = reminders.all["reminder_minute_$oldHabitUuid"] as? Int

    override fun snoozeMinutes(oldHabitUuid: String): Int? = reminders.all["snooze_minutes_$oldHabitUuid"] as? Int

    override fun openSessionZone(oldSessionId: Long): String? = zones.takeIf {
        it.getLong("session_id", -1L) == oldSessionId
    }?.getString("zone_id", null)

    override val deviceZone: String get() = timeSource.zone().id

    override fun saveSelection(habitId: String?) = settings.setSelectedHabitId(habitId)

    /** Deletes the files the migration read; idempotent. */
    fun retire() {
        listOf(REMINDER_PREFS, SESSION_ZONE_PREFS).forEach(context::deleteSharedPreferences)
    }

    companion object {
        const val REMINDER_PREFS = "reminder_prefs"
        const val SESSION_ZONE_PREFS = "session_zone_prefs"
    }
}
