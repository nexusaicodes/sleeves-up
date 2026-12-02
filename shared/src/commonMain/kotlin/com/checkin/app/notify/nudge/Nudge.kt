package com.checkin.app.notify.nudge

/**
 * The kinds of nudge the app can send, **per habit**. One today: a habit that has no session yet
 * today rings around the time chosen for it, and again every snooze length until its day is settled
 * (see [NudgeDay]); every ring of the day is posted under the same notification id, replacing the
 * last. Names are persisted in the send ledger, where they mark a row as a ring, so renaming a
 * constant makes its history read as no ring at all.
 *
 * [slot] places the nudge inside its habit's block of notification ids (the Android app's
 * `notificationIdFor`, over `NotificationIds.habitNudge`); it must be a fixed number, never this
 * enum's ordinal, so reordering the enum cannot move an id a posted notification already holds.
 */
enum class Nudge(val slot: Int) {
    /** The habit has no session today: the day's first ring and every re-ring after it. */
    NOT_CHECKED_IN(0),
    ;

    companion object {
        /** The nudge a ledger [key] records, or null for a row no current nudge owns. */
        fun fromStoredKey(key: String): Nudge? = entries.firstOrNull { it.name == key }
    }
}
