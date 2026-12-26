package com.checkin.app.data.local

import com.checkin.app.record.RecordDays
import com.checkin.app.record.SessionWithMeta

/**
 * A session as the app reads it: its `sessions` row and its `session_meta` together ([row]), with the
 * values the record no longer stores worked out from them (docs/target/app-data.md §6).
 *
 * - [dateKey]: the day the session started, in the zone it started in (`time_zone`), ISO. Never
 *   stored, so a session's day cannot disagree with its start.
 * - [duration]: the end minus the start, never below zero; null while open.
 * - [closedBy]: what ended it, in the frozen export values ([ClosedBy]), from `end_reason` and
 *   `end_source`; null while open.
 *
 * The id is the session's UUIDv7, the same on every device. Sessions are immutable: the only writes
 * to a closed one are a merge's restamp of its close.
 */
data class CheckInSession(val row: SessionWithMeta) {
    val id: String get() = row.id
    val habitId: String get() = row.session.habitId
    val startedAt: Long get() = row.session.startedAt
    val stoppedAt: Long? get() = row.session.endedAt
    val timeZone: String get() = row.session.timeZone
    val isOpen: Boolean get() = row.session.isOpen
    val dateKey: String get() = RecordDays.dayOf(row.session).toString()
    val duration: Long? get() = RecordDays.durationOf(row.session)
    val closedBy: ClosedBy? get() = RecordDays.closedBy(row.meta)

    companion object {
        fun of(join: SessionJoin) = CheckInSession(join.row())
    }
}
