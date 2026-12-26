package com.checkin.app.record

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The record's enums, each value stored and sent as its frozen [key], lowercase `snake_case`. A
 * key is never renamed once shipped: a change set names it, and a renamed one would read as a value
 * no build knows. A new value comes with a record schema version and new validation triggers
 * ([RecordSchema]).
 *
 * Each is `@Serializable` by its key, so decoding a change set refuses an unknown value instead of
 * guessing one.
 */
interface RecordEnum {
    val key: String
}

/** Finds the value whose [RecordEnum.key] is [key], or null. */
inline fun <reified E> recordEnumOf(key: String?): E? where E : Enum<E>, E : RecordEnum =
    enumValues<E>().firstOrNull { it.key == key }

@Serializable
enum class HabitStatus(override val key: String) : RecordEnum {
    @SerialName("active")
    ACTIVE("active"),

    @SerialName("archived")
    ARCHIVED("archived"),
}

/** Where a check-in began. `widget` covers every door outside the app: widget, tile, Control Center. */
@Serializable
enum class StartSource(override val key: String) : RecordEnum {
    @SerialName("in_app")
    IN_APP("in_app"),

    @SerialName("widget")
    WIDGET("widget"),

    /** A habit reminder's tap or its Check In opened the gate that checked in. */
    @SerialName("nudge")
    NUDGE("nudge"),
}

/** Why a session ended. */
@Serializable
enum class EndReason(override val key: String) : RecordEnum {
    /** The user passed the gate and checked out, on any device. */
    @SerialName("checked_out")
    CHECKED_OUT("checked_out"),

    /** The session reached its own midnight, in its zone, still open. */
    @SerialName("day_boundary")
    DAY_BOUNDARY("day_boundary"),

    /** Two offline check-ins met in a merge, which closed the earlier at the later one's start. */
    @SerialName("handover")
    HANDOVER("handover"),
    ;

    /** The order two closes of one session are ranked in: a check-out first, a handover last. */
    val rank: Int get() = ordinal
}

/** Which control ended a session that was checked out. */
@Serializable
enum class EndSource(override val key: String) : RecordEnum {
    @SerialName("in_app")
    IN_APP("in_app"),

    @SerialName("widget")
    WIDGET("widget"),

    @SerialName("timer_notification")
    TIMER_NOTIFICATION("timer_notification"),

    @SerialName("session_reminder")
    SESSION_REMINDER("session_reminder"),
}

/** What happened to a nudge, on the device that recorded it. */
@Serializable
enum class NudgeEventKind(override val key: String) : RecordEnum {
    /** The ring reached the tray. */
    @SerialName("shown")
    SHOWN("shown"),

    /** The system refused the post; ends the habit's ladder for the day. */
    @SerialName("refused")
    REFUSED("refused"),

    @SerialName("snoozed")
    SNOOZED("snoozed"),

    /** Skip today; ends the habit's ladder for the day. */
    @SerialName("skipped")
    SKIPPED("skipped"),

    /** The ring or its Check In opened the gate; the ladder reads it as a snooze. */
    @SerialName("tapped")
    TAPPED("tapped"),
}
