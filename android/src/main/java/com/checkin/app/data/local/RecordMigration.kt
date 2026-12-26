package com.checkin.app.data.local

import com.checkin.app.notify.nudge.NudgeConfig
import com.checkin.app.notify.nudge.NudgeSchedule
import com.checkin.app.record.EndReason
import com.checkin.app.record.EndSource
import com.checkin.app.record.HabitStatus
import com.checkin.app.record.RecordDays
import com.checkin.app.record.RecordFormats
import com.checkin.app.record.RecordSchema
import com.checkin.app.record.Uuid7

/** The SQL a migration needs, over Room's database in the app or a bundled SQLite in a test. */
interface MigrationSql {
    fun exec(sql: String, args: List<Any?> = emptyList())

    /** Every row of [sql], each as its column values in order. */
    fun query(sql: String): List<List<Any?>>
}

/**
 * Today's record (Room version 2, or the unshipped 3 that only added `sessions.uuid`) into the
 * record of docs/target/app-data.md §11: the new tables built beside the old, copied, the old
 * dropped, in the one transaction Room runs a migration in.
 *
 * - Habits get a new UUIDv7 each, its time taken from `created_at`; the integer id goes. The name is
 *   cleaned ([RecordFormats.habitName]); `archived` becomes `status`; the reminder minute and snooze
 *   length come in from `reminder_prefs` by the old uuid ([Legacy]), a missing or invalid one as the
 *   default; the channel id is dropped (derived from the id from now on).
 * - Sessions get a new UUIDv7 each from `started_at`, and their habit's new id. An end before its
 *   start becomes the start. The open session takes its recorded zone; every closed one takes the
 *   device's zone now (lossy, accepted). `closed_by` splits into `end_reason` and `end_source`.
 * - The selection moves to `settings` under its habit's new id ([Legacy.saveSelection]).
 *
 * **It never refuses today's data**: there is no destructive fallback, so an abort leaves the app
 * unable to open. A value the validation triggers would refuse is mapped, never carried; a session
 * whose habit is missing is filed under the oldest habit, and a second open session (which the old
 * schema never held) closes at its own midnight. The triggers are created first, so a format bug in
 * this code fails the migration on a test device rather than reaching a user's record.
 */
class RecordMigration(private val legacy: Legacy, private val nowMillis: () -> Long = System::currentTimeMillis) {

    /** What the migration reads and writes outside the database. */
    interface Legacy {
        fun reminderMinute(oldHabitUuid: String): Int?

        fun snoozeMinutes(oldHabitUuid: String): Int?

        /** The zone recorded for the open session, by its old row id. */
        fun openSessionZone(oldSessionId: Long): String?

        val deviceZone: String

        fun saveSelection(habitId: String?)
    }

    private data class OldHabit(
        val id: Long,
        val uuid: String,
        val name: String?,
        val archived: Boolean,
        val createdAt: Long,
    )

    private data class OldSession(
        val id: Long,
        val startedAt: Long,
        val stoppedAt: Long?,
        val closedBy: String?,
        val habitId: Long,
    )

    fun migrate(sql: MigrationSql) {
        sql.exec("ALTER TABLE `habits` RENAME TO `habits_v2`")
        sql.exec("ALTER TABLE `sessions` RENAME TO `sessions_v2`")
        RecordTables.CREATE.forEach { sql.exec(it) }
        RecordSchema.STATEMENTS.forEach { sql.exec(it) }

        val habits = readHabits(sql)
        val newIds = copyHabits(sql, habits)
        copySessions(sql, readSessions(sql), newIds, habits.minByOrNull { it.createdAt }?.id)
        val selected = sql.query("SELECT `selected_habit_id` FROM `app_state` LIMIT 1")
            .firstOrNull()?.firstOrNull()?.let { (it as Number).toLong() }

        sql.exec("DROP TABLE `sessions_v2`")
        sql.exec("DROP TABLE `habits_v2`")
        sql.exec("DROP TABLE IF EXISTS `app_state`")
        legacy.saveSelection(selected?.let(newIds::get))
    }

    private fun readHabits(sql: MigrationSql) =
        sql.query("SELECT `id`, `uuid`, `name`, `archived`, `created_at` FROM `habits_v2` ORDER BY `created_at`, `id`")
            .map { r ->
                OldHabit(
                    id = (r[0] as Number).toLong(),
                    uuid = r[1] as String,
                    name = r[2] as String?,
                    archived = (r[3] as Number).toLong() != 0L,
                    createdAt = (r[4] as Number).toLong(),
                )
            }

    private fun readSessions(sql: MigrationSql) = sql.query(
        "SELECT `id`, `started_at`, `stopped_at`, `closed_by`, `habit_id` FROM `sessions_v2` ORDER BY `started_at`, `id`",
    )
        .map { r ->
            OldSession(
                id = (r[0] as Number).toLong(),
                startedAt = (r[1] as Number).toLong(),
                stoppedAt = (r[2] as Number?)?.toLong(),
                closedBy = r[3] as String?,
                habitId = (r[4] as Number).toLong(),
            )
        }

    private fun copyHabits(sql: MigrationSql, habits: List<OldHabit>): Map<Long, String> = habits.associate { old ->
        val id = Uuid7.at(old.createdAt.coerceAtLeast(0L))
        val minute = legacy.reminderMinute(old.uuid)?.let(NudgeSchedule::clampMinute) ?: NudgeSchedule.DEFAULT_MINUTE
        val snooze = NudgeConfig.snoozeMinutes(legacy.snoozeMinutes(old.uuid) ?: NudgeConfig.DEFAULT_SNOOZE_MINUTES)
        sql.exec(
            "INSERT INTO `habits` (`id`, `name`, `status`, `reminder_time`, `snooze_duration`, " +
                "`created_at`, `updated_at`) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?)",
            listOf(
                id,
                RecordFormats.habitName(old.name),
                (if (old.archived) HabitStatus.ARCHIVED else HabitStatus.ACTIVE).key,
                RecordFormats.reminderTime(minute),
                RecordFormats.snoozeDuration(snooze),
                old.createdAt,
                old.createdAt,
            ),
        )
        old.id to id
    }

    private fun copySessions(
        sql: MigrationSql,
        sessions: List<OldSession>,
        habitIds: Map<Long, String>,
        oldestHabit: Long?,
    ) {
        val fallbackHabit = oldestHabit?.let(habitIds::get) ?: return
        val open = sessions.filter { it.stoppedAt == null }
        val keptOpen = open.maxByOrNull { it.startedAt }
        // Closed rows first, so the one open row arrives last and the one-open trigger never sees two.
        (sessions - open.toSet() + listOfNotNull(keptOpen)).forEach { old ->
            insertSession(sql, old, habitIds[old.habitId] ?: fallbackHabit, isKeptOpen = old == keptOpen)
        }
        (open - setOfNotNull(keptOpen)).forEach { old ->
            insertSession(sql, old, habitIds[old.habitId] ?: fallbackHabit, isKeptOpen = false)
        }
    }

    private fun insertSession(sql: MigrationSql, old: OldSession, habitId: String, isKeptOpen: Boolean) {
        val id = Uuid7.at(old.startedAt.coerceAtLeast(0L))
        val zone = (if (isKeptOpen) legacy.openSessionZone(old.id) else null)
            ?.takeIf(RecordFormats::isZone)
            ?: legacy.deviceZone.takeIf(RecordFormats::isZone)
            ?: "UTC"
        val (endedAt, reason, source) = when {
            old.stoppedAt != null -> Triple(
                old.stoppedAt.coerceAtLeast(old.startedAt),
                reasonOf(old.closedBy),
                sourceOf(old.closedBy),
            )
            isKeptOpen -> Triple(null, null, null)
            else -> {
                val midnight = RecordDays.midnightOf(old.startedAt, zone)
                Triple(minOf(midnight, maxOf(nowMillis(), old.startedAt)), EndReason.DAY_BOUNDARY, null)
            }
        }
        sql.exec(
            "INSERT INTO `sessions` (`id`, `habit_id`, `started_at`, `ended_at`, `time_zone`) VALUES (?, ?, ?, ?, ?)",
            listOf(id, habitId, old.startedAt, endedAt, zone),
        )
        sql.exec(
            "INSERT INTO `session_meta` (`session_id`, `start_source`, `start_device_id`, " +
                "`end_reason`, `end_source`, " +
                "`end_device_id`) VALUES (?, NULL, NULL, ?, ?, NULL)",
            listOf(id, reason?.key, source?.key),
        )
    }

    companion object {
        /** `closed_by` → `end_reason`; a closed row from before the column reads as a check-out. */
        fun reasonOf(closedBy: String?): EndReason = when (closedBy) {
            ClosedBy.DAY_BOUNDARY.storedValue -> EndReason.DAY_BOUNDARY
            ClosedBy.HANDOVER.storedValue -> EndReason.HANDOVER
            else -> EndReason.CHECKED_OUT
        }

        /** `closed_by` → `end_source`, set only for a check-out the user made through a known door. */
        fun sourceOf(closedBy: String?): EndSource? = when (closedBy) {
            ClosedBy.IN_APP.storedValue -> EndSource.IN_APP
            ClosedBy.WIDGET.storedValue -> EndSource.WIDGET
            ClosedBy.TIMER_NOTIFICATION.storedValue -> EndSource.TIMER_NOTIFICATION
            ClosedBy.REMINDER_NOTIFICATION.storedValue -> EndSource.SESSION_REMINDER
            else -> null
        }
    }
}
