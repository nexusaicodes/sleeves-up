package com.checkin.app.sync

import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.local.Habit
import com.checkin.app.data.local.HabitDao
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.notify.nudge.ReminderSettings
import com.checkin.app.session.SessionRules
import com.checkin.app.session.SessionZones
import com.checkin.app.sync.SyncMerge.LocalChange
import java.time.DateTimeException
import java.time.ZoneId

/**
 * This device's record as a [SyncRecord], and the writes that make it match a merged one.
 *
 * Reading needs what `_app` does not hold, from `known`: the server's last copy of each row
 * (`sync.db`), else the copy just pulled ([SyncRows.known]). A session neither holds was checked
 * in here. A close that differs from the known copy's was made here, and so was a habit edit.
 */
class LocalRecord(
    private val sessions: CheckInRepository,
    private val habits: HabitDao,
    private val reminders: ReminderSettings,
    private val zones: SessionZones,
    private val writes: SessionWrites,
    private val zone: () -> ZoneId,
    private val nowMs: () -> Long,
) {

    /** The session writes that keep alarms in step, as `SessionLifecycle` makes them. */
    interface SessionWrites {
        suspend fun adopt(session: CheckInSession, zone: ZoneId): CheckInSession?

        suspend fun close(uuid: String, atMillis: Long, closedBy: ClosedBy): CheckInSession?
    }

    /** What [apply] wrote, so the caller knows which side effects to run. */
    data class Applied(val opened: Boolean, val closed: Boolean, val habitsChanged: Boolean)

    suspend fun read(deviceId: String, known: SyncRecord): SyncRecord {
        val allHabits = habits.allHabits()
        val habitUuids = allHabits.associate { it.id to it.uuid }
        val knownSessions = known.sessions.associateBy { it.uuid }
        val knownHabits = known.habits.associateBy { it.uuid }
        val records = sessions.allSessions().mapNotNull { row ->
            val habitUuid = habitUuids[row.habitId] ?: return@mapNotNull null
            sessionOf(row, habitUuid, knownSessions[row.uuid], deviceId)
        }
        return SyncRecord(
            sessions = records,
            habits = allHabits.map { habitOf(it, knownHabits[it.uuid], deviceId) },
        )
    }

    private fun sessionOf(row: CheckInSession, habitUuid: String, known: SyncSession?, deviceId: String): SyncSession {
        val fresh = SyncSession(
            uuid = row.uuid,
            habitUuid = habitUuid,
            startedAt = row.startedAt,
            dateKey = row.dateKey,
            zone = ((if (row.stoppedAt == null) zones.zoneOf(row.id) else null) ?: zone()).id,
            startedOn = deviceId,
            stoppedAt = row.stoppedAt,
            closedBy = row.closedBy?.storedValue,
            closedOn = row.stoppedAt?.let { deviceId },
        )
        return SyncRows.session(fresh, known)
    }

    private fun habitOf(habit: Habit, known: SyncHabit?, deviceId: String): SyncHabit = SyncRows.habit(
        SyncHabit(
            uuid = habit.uuid,
            name = habit.name,
            archived = habit.archived,
            createdAt = habit.createdAt,
            reminderMinute = reminders.reminderMinute(habit.uuid),
            snoozeMinutes = reminders.snoozeMinutes(habit.uuid),
            editedAt = 0L,
            editedBy = deviceId,
        ),
        known,
        deviceId,
        nowMs(),
    )

    /** On joining [account]: the account habit the seed habit becomes ([SyncJoin]), or null. */
    suspend fun seedTarget(deviceId: String, account: SyncRecord): SyncHabit? {
        val seed = habits.byId(Habit.SEED_ID) ?: return null
        return SyncJoin.seedTarget(seed.uuid, read(deviceId, account), account)
    }

    /** The seed habit takes [target]'s identity: uuid, name, reminder time and snooze length. */
    suspend fun adoptSeed(target: SyncHabit) {
        habits.adoptIdentity(Habit.SEED_ID, target.uuid, target.name, target.archived, target.createdAt)
        reminders.setReminderMinute(target.uuid, target.reminderMinute)
        reminders.setSnoozeMinutes(target.uuid, target.snoozeMinutes)
    }

    /**
     * Writes [changes]: habits first, so a session's habit is here before it is; then closes, so
     * the session open here is closed before another device's open one arrives. A change naming an
     * ending this build does not know is skipped; such an ending comes with a newer
     * `SyncCodec.FORMAT`, which this build does not read.
     */
    suspend fun apply(changes: List<LocalChange>): Applied {
        var opened = false
        var closed = false
        var habitsChanged = false
        changes.filterIsInstance<LocalChange.PutHabit>().forEach {
            putHabit(it.habit)
            habitsChanged = true
        }
        changes.forEach { change ->
            when (change) {
                is LocalChange.CloseSession -> {
                    val by = ClosedBy.fromStored(change.closedBy) ?: return@forEach
                    if (writes.close(change.uuid, change.stoppedAt, by) != null) closed = true
                }
                is LocalChange.RestampClose -> {
                    val by = ClosedBy.fromStored(change.closedBy) ?: return@forEach
                    sessions.restampClose(change.uuid, change.stoppedAt, by)
                }
                else -> Unit
            }
        }
        changes.filterIsInstance<LocalChange.InsertSession>().forEach {
            val row = insert(it.session)
            if (row != null && row.stoppedAt == null) opened = true
        }
        if (keepArchiveRules()) habitsChanged = true
        return Applied(opened, closed, habitsChanged)
    }

    /**
     * `HabitWrites.archiveRefusal`'s rules, which a merge does not know: two devices apart may each
     * archive a habit the other still needed. The habit with the open session is restored, and when
     * no habit is left active, the newest is ([Habit.inSharedOrder], so every device picks the same
     * one). The restore reads as an edit made here and syncs as one. True when it restored a habit.
     */
    private suspend fun keepArchiveRules(): Boolean {
        val all = habits.allHabits()
        val running = sessions.getActiveSession()?.habitId
        val restore = all.firstOrNull { it.id == running && it.archived }
            ?: Habit.inSharedOrder(all).lastOrNull()?.takeIf { all.none { habit -> !habit.archived } }
            ?: return false
        habits.putSynced(restore.id, restore.name, archived = false)
        return true
    }

    private suspend fun putHabit(habit: SyncHabit) {
        val held = habits.byUuid(habit.uuid)
        if (held == null) {
            habits.insert(
                Habit(
                    uuid = habit.uuid,
                    name = habit.name,
                    archived = habit.archived,
                    createdAt = habit.createdAt,
                    channelId = Habit.CHANNEL_PREFIX + habit.uuid,
                ),
            )
        } else {
            habits.putSynced(held.id, habit.name, habit.archived)
        }
        reminders.setReminderMinute(habit.uuid, habit.reminderMinute)
        reminders.setSnoozeMinutes(habit.uuid, habit.snoozeMinutes)
    }

    private suspend fun insert(session: SyncSession): CheckInSession? {
        val habit = habits.byUuid(session.habitUuid) ?: return null
        val closedBy = session.closedBy?.let { ClosedBy.fromStored(it) ?: return null }
        val row = CheckInSession(
            startedAt = session.startedAt,
            stoppedAt = session.stoppedAt,
            duration = session.stoppedAt?.let { SessionRules.durationMs(session.startedAt, it) },
            dateKey = session.dateKey,
            closedBy = closedBy,
            habitId = habit.id,
            uuid = session.uuid,
        )
        return writes.adopt(row, zoneOf(session.zone))
    }

    private fun zoneOf(id: String): ZoneId = try {
        ZoneId.of(id)
    } catch (_: DateTimeException) {
        zone()
    }
}
