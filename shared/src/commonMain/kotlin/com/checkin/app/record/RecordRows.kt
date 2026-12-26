package com.checkin.app.record

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The record's synced rows, exactly as a change set carries them (api.md §6): keys are the record's
 * column names, `snake_case`, unchanged between the database and the wire. Every field is
 * undefaulted, so a null is written as `null`, never left out, and a decoder that meets a missing
 * column refuses the row.
 *
 * Formatted text columns stay `String` here, held to their spelling by [RecordValidation] on both
 * sides of the wire and by the validation triggers in the database; the typed readers beside them
 * are how code reads them.
 */
@Serializable
data class HabitRow(
    val id: String,
    /** Null means the habit is owed a name. */
    val name: String?,
    val status: HabitStatus,
    /** `HH:MM`, [RecordFormats.reminderTime]. */
    @SerialName("reminder_time") val reminderTime: String,
    /** An ISO 8601 duration, one of [RecordFormats.SNOOZE_DURATIONS]. */
    @SerialName("snooze_duration") val snoozeDuration: String,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("updated_at") val updatedAt: Long,
) {
    val isActive: Boolean get() = status == HabitStatus.ACTIVE

    /** The reminder's minute of the day; 0 for a value no writer produces. */
    val reminderMinute: Int get() = RecordFormats.parseReminderTime(reminderTime) ?: 0

    /** The snooze length in minutes; the default for a value no writer produces. */
    val snoozeMinutes: Int
        get() = RecordFormats.parseSnoozeDuration(snoozeDuration)
            ?: com.checkin.app.notify.nudge.NudgeConfig.DEFAULT_SNOOZE_MINUTES

    companion object {
        /** The order every device shares: `created_at`, then `id`. */
        val SHARED_ORDER: Comparator<HabitRow> = compareBy({ it.createdAt }, { it.id })
    }
}

@Serializable
data class SessionRow(
    val id: String,
    @SerialName("habit_id") val habitId: String,
    @SerialName("started_at") val startedAt: Long,
    /** Null while the session is open. */
    @SerialName("ended_at") val endedAt: Long?,
    /** The IANA zone the session was checked in under; it fixes the session's day and midnight. */
    @SerialName("time_zone") val timeZone: String,
) {
    val isOpen: Boolean get() = endedAt == null
}

/** How and where a session started and ended; one row per session, always written with it. */
@Serializable
data class SessionMetaRow(
    @SerialName("session_id") val sessionId: String,
    @SerialName("start_source") val startSource: StartSource?,
    @SerialName("start_device_id") val startDeviceId: String?,
    /** Null exactly while the session is open. */
    @SerialName("end_reason") val endReason: EndReason?,
    /** Set only with [EndReason.CHECKED_OUT]; null on a legacy close. */
    @SerialName("end_source") val endSource: EndSource?,
    /** Null for a close the merge derived. */
    @SerialName("end_device_id") val endDeviceId: String?,
) {
    companion object {
        fun opened(sessionId: String, source: StartSource?, deviceId: String?) =
            SessionMetaRow(sessionId, source, deviceId, endReason = null, endSource = null, endDeviceId = null)
    }
}

/** A session with its meta: the unit every merge, outbox split and snapshot keeps together. */
data class SessionWithMeta(val session: SessionRow, val meta: SessionMetaRow) {
    init {
        require(session.id == meta.sessionId) { "meta ${meta.sessionId} is not session ${session.id}'s" }
    }

    val id: String get() = session.id
}

/** A nudge's natural key: one habit's ring on one day. */
data class NudgeKey(val habitId: String, val day: String, val step: Int)

@Serializable
data class NudgeRow(
    @SerialName("habit_id") val habitId: String,
    /** `YYYY-MM-DD`, the ringing device's local date. */
    val day: String,
    val step: Int,
    @SerialName("due_at") val dueAt: Long,
) {
    val key: NudgeKey get() = NudgeKey(habitId, day, step)
}

@Serializable
data class NudgeEventRow(
    val id: String,
    @SerialName("habit_id") val habitId: String,
    val day: String,
    val step: Int,
    val kind: NudgeEventKind,
    @SerialName("device_id") val deviceId: String,
    /** Set on [NudgeEventKind.SHOWN] only. */
    @SerialName("title_key") val titleKey: String?,
    @SerialName("body_key") val bodyKey: String?,
    @SerialName("occurred_at") val occurredAt: Long,
) {
    val nudgeKey: NudgeKey get() = NudgeKey(habitId, day, step)
}

/**
 * One local transaction's rows, keyed by table: what an outbox entry's `change_set` holds, and,
 * whole, what a snapshot holds. A table the transaction did not touch is empty and left out of the
 * JSON.
 */
@Serializable
data class ChangeSet(
    val habits: List<HabitRow> = emptyList(),
    val sessions: List<SessionRow> = emptyList(),
    @SerialName("session_meta") val sessionMeta: List<SessionMetaRow> = emptyList(),
    val nudges: List<NudgeRow> = emptyList(),
    @SerialName("nudge_events") val nudgeEvents: List<NudgeEventRow> = emptyList(),
) {
    val isEmpty: Boolean
        get() = habits.isEmpty() &&
            sessions.isEmpty() &&
            sessionMeta.isEmpty() &&
            nudges.isEmpty() &&
            nudgeEvents.isEmpty()

    /** Each session with its meta, which every change set that holds one holds the other of. */
    val sessionsWithMeta: List<SessionWithMeta>
        get() {
            val meta = sessionMeta.associateBy { it.sessionId }
            return sessions.mapNotNull { s -> meta[s.id]?.let { SessionWithMeta(s, it) } }
        }

    operator fun plus(other: ChangeSet) = ChangeSet(
        habits + other.habits,
        sessions + other.sessions,
        sessionMeta + other.sessionMeta,
        nudges + other.nudges,
        nudgeEvents + other.nudgeEvents,
    )

    /**
     * The rows here that [earlier], the same record read before, lacks or holds otherwise. Rows that
     * apply together stay together: a session comes with its meta when either changed, and a nudge
     * with a new event of its own. A row only [earlier] holds is not a change.
     */
    fun since(earlier: ChangeSet): ChangeSet {
        val events = nudgeEvents - earlier.nudgeEvents.toSet()
        val answered = events.map { it.nudgeKey }.toSet()
        val heldNudges = earlier.nudges.toSet()
        return of(sessionsWithMeta - earlier.sessionsWithMeta.toSet()).copy(
            habits = habits - earlier.habits.toSet(),
            nudges = nudges.filter { it !in heldNudges || it.key in answered },
            nudgeEvents = events,
        )
    }

    companion object {
        fun of(sessions: List<SessionWithMeta>) =
            ChangeSet(sessions = sessions.map { it.session }, sessionMeta = sessions.map { it.meta })
    }
}
