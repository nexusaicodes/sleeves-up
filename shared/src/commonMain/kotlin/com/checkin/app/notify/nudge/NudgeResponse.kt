package com.checkin.app.notify.nudge

import com.checkin.app.record.NudgeEventKind

/**
 * The user's answer to a habit reminder's ring, as a reminder ledger stores it, read only for
 * today. It is scheduler state, never part of the record: History, Reports, the CSV and the
 * calendar never see it. The [key]s are persisted, so frozen once shipped.
 */
enum class NudgeResponse(val key: String) {
    /** What Snooze, a tap or Check In records; a dismissal records nothing. */
    SNOOZE("snooze"),

    /** Skip today. */
    SKIP("skip"),
    ;

    companion object {
        /** The response a stored [key] records, or null for one nothing owns. */
        fun fromKey(key: String): NudgeResponse? = entries.firstOrNull { it.key == key }
    }
}

/** The event an answer records on its ring (`nudge_events.kind`). */
val NudgeResponse.eventKind: NudgeEventKind
    get() = when (this) {
        NudgeResponse.SNOOZE -> NudgeEventKind.SNOOZED
        NudgeResponse.SKIP -> NudgeEventKind.SKIPPED
    }
