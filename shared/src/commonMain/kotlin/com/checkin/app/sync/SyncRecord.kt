package com.checkin.app.sync

import kotlinx.serialization.Serializable

/**
 * The record as it travels between devices: every session and habit, named by uuid, never by a row
 * id, which is only one install's numbering. It travels as [SyncCodec]'s JSON over https, readable
 * by the server, which stores it as sent and never interprets it (docs/sync-api.md).
 *
 * A record is a set of facts that [SyncMerge.merge] joins in any order, so a whole record and a
 * batch of a few changed rows are the same type.
 */
@Serializable
data class SyncRecord(val sessions: List<SyncSession> = emptyList(), val habits: List<SyncHabit> = emptyList())

/**
 * One session. Everything but the close is fixed at check-in, on the one device that checked in.
 *
 * [closedBy] is `ClosedBy.storedValue`, a plain string rather than the enum, so a value written by a
 * newer app survives a round trip through an older one instead of failing to decode.
 */
@Serializable
data class SyncSession(
    val uuid: String,
    val habitUuid: String,
    val startedAt: Long,
    /** The check-in day in [zone], `yyyy-MM-dd`, as `sessions.date_key`. */
    val dateKey: String,
    /** The IANA id of the zone the session was checked in under, which fixes its midnight on every device. */
    val zone: String,
    /**
     * The id of the device that checked in. That device may close the session offline and its
     * close outranks any other device's; every other device closes it only through the server.
     */
    val startedOn: String,
    val stoppedAt: Long? = null,
    val closedBy: String? = null,
    /** The id of the device that closed it, or null for a close [SyncMerge] derived (the same on every device). */
    val closedOn: String? = null,
) {
    val isOpen: Boolean get() = stoppedAt == null
}

/**
 * One habit, with the settings that travel with it. Unlike a session, a habit is edited, so the
 * whole row carries when and where it was last changed, and the latest edit wins.
 */
@Serializable
data class SyncHabit(
    val uuid: String,
    val name: String?,
    val archived: Boolean,
    val createdAt: Long,
    /** Minute of the day the first reminder is due, as `ReminderSettings.reminderMinute`. */
    val reminderMinute: Int,
    val snoozeMinutes: Int,
    val editedAt: Long,
    /** The editing device's id, which breaks a tie between two edits stamped the same instant. */
    val editedBy: String,
)
