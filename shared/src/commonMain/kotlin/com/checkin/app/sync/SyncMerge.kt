package com.checkin.app.sync

import com.checkin.app.data.local.ClosedBy
import com.checkin.app.session.SessionRules
import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.TimeZone

/**
 * How two devices' records become one. Every device runs the same rules on the same facts and so
 * reaches the same record, whatever order the facts arrived in and however often one arrives twice.
 *
 * - **Sessions are joined by uuid.** A closed session beats the open one, since a close never
 *   reopens. Two closes of one session mean two devices closed it while apart; the winner is, in
 *   order: a gated check-out over [ClosedBy.DAY_BOUNDARY] over [HANDOVER]; then the close made on
 *   the device that checked in ([SyncSession.startedOn], which may close offline and so holds the
 *   veto); then the earlier stop. The losing device restamps its row ([LocalChange.RestampClose]).
 * - **Habits are joined by uuid**, the later edit winning whole ([SyncHabit.editedAt], then
 *   [SyncHabit.editedBy]).
 * - **Then at most one session stays open.** Two can meet only when a check-in was made with the
 *   server unreachable. Each earlier open session hands over to the next: it closes at the next one's
 *   start as [HANDOVER], or at its own midnight as [ClosedBy.DAY_BOUNDARY] if that came
 *   first. Sessions already closed are kept as written, even where they overlap.
 *
 * What a merge does not settle: two merged habits may now share a name or a reminder minute.
 * Reminder minutes are separated by the platform's existing clash rule after applying a merge.
 */
object SyncMerge {

    /**
     * The `closed_by` of a session closed because a later check-in began on another device while it
     * was open. Not a [ClosedBy] value: no record holds a merge yet, so nothing stores or exports it.
     */
    const val HANDOVER = "handover"

    fun merge(local: SyncRecord, incoming: SyncRecord): SyncRecord {
        val sessions = (local.sessions + incoming.sessions)
            .groupBy { it.uuid }
            .values
            .map { copies -> copies.reduce(::joinSession) }
        val habits = (local.habits + incoming.habits)
            .groupBy { it.uuid }
            .values
            .map { copies -> copies.reduce(::joinHabit) }
        return SyncRecord(
            sessions = handOver(sessions).sortedWith(compareBy({ it.startedAt }, { it.uuid })),
            habits = habits.sortedWith(compareBy({ it.createdAt }, { it.uuid })),
        )
    }

    /**
     * What this device must write so its record says what [merged] says, given that it holds
     * [local]. Only these four writes exist: a session is never deleted, and an open one never edited
     * except to close it.
     */
    fun changesFor(local: SyncRecord, merged: SyncRecord): List<LocalChange> {
        val localSessions = local.sessions.associateBy { it.uuid }
        val localHabits = local.habits.associateBy { it.uuid }
        val sessionChanges = merged.sessions.mapNotNull { session ->
            val held = localSessions[session.uuid]
            val stop = session.stoppedAt
            val by = session.closedBy
            when {
                held == null -> LocalChange.InsertSession(session)
                held == session || stop == null || by == null -> null
                held.isOpen -> LocalChange.CloseSession(session.uuid, stop, by, session.closedOn)
                else -> LocalChange.RestampClose(session.uuid, stop, by, session.closedOn)
            }
        }
        val habitChanges = merged.habits
            .filter { localHabits[it.uuid] != it }
            .map { LocalChange.PutHabit(it) }
        return habitChanges + sessionChanges
    }

    internal fun joinSession(a: SyncSession, b: SyncSession): SyncSession = when {
        a == b -> a
        a.isOpen != b.isOpen -> if (a.isOpen) b else a
        else -> minOf(a, b, sessionPreference)
    }

    internal fun joinHabit(a: SyncHabit, b: SyncHabit): SyncHabit = maxOf(a, b, habitRecency)

    /** Earliest first is preferred; every field takes part, so no two different copies tie. */
    private val sessionPreference = compareBy<SyncSession>(
        { closeRank(it.closedBy) },
        { it.closedOn != it.startedOn },
        { it.stoppedAt },
        { it.closedBy },
        { it.startedAt },
        { it.habitUuid },
        { it.dateKey },
        { it.zone },
        { it.startedOn },
        { it.closedOn },
    )

    /** A gated check-out, then the day boundary nobody chose, then a handover these rules derived. */
    private fun closeRank(closedBy: String?): Int = when (closedBy) {
        HANDOVER -> 2
        ClosedBy.DAY_BOUNDARY.storedValue -> 1
        else -> 0
    }

    /** Latest last; every field takes part, so no two different copies tie. */
    private val habitRecency = compareBy<SyncHabit>(
        { it.editedAt },
        { it.editedBy },
        { it.name },
        { it.archived },
        { it.reminderMinute },
        { it.snoozeMinutes },
        { it.createdAt },
    )

    private fun handOver(sessions: List<SyncSession>): List<SyncSession> {
        val open = sessions.filter { it.isOpen }.sortedWith(compareBy({ it.startedAt }, { it.uuid }))
        if (open.size < 2) return sessions
        val closes = open.zipWithNext { earlier, next -> earlier.uuid to closeBefore(earlier, next) }.toMap()
        return sessions.map { closes[it.uuid] ?: it }
    }

    private fun closeBefore(earlier: SyncSession, next: SyncSession): SyncSession {
        val boundary = SessionRules.dayBoundaryFor(earlier.dateKey, earlier.startedAt, zoneOf(earlier.zone))
        val byMidnight = boundary < next.startedAt
        return earlier.copy(
            stoppedAt = (if (byMidnight) boundary else next.startedAt).coerceAtLeast(earlier.startedAt),
            closedBy = if (byMidnight) ClosedBy.DAY_BOUNDARY.storedValue else HANDOVER,
            closedOn = null,
        )
    }

    /** A zone id no device should have written falls back to UTC rather than stopping the merge. */
    internal fun zoneOf(id: String): TimeZone = try {
        TimeZone.of(id)
    } catch (_: IllegalTimeZoneException) {
        TimeZone.UTC
    }

    sealed interface LocalChange {
        /** A session this device has never held, open or closed. */
        data class InsertSession(val session: SyncSession) : LocalChange

        /** This device's open session, closed elsewhere or handed over. */
        data class CloseSession(val uuid: String, val stoppedAt: Long, val closedBy: String, val closedOn: String?) :
            LocalChange

        /**
         * A session this device closed one way that the merge closed another: both devices closed it
         * while apart. The only change to a closed row.
         */
        data class RestampClose(val uuid: String, val stoppedAt: Long, val closedBy: String, val closedOn: String?) :
            LocalChange

        /** A habit this device lacks or holds an older edit of. */
        data class PutHabit(val habit: SyncHabit) : LocalChange
    }
}
