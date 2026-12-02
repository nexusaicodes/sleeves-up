package com.checkin.app.notify.nudge

import com.checkin.app.util.MILLIS_PER_MINUTE
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Everything the reminder rules may read about **one habit's day**, gathered by the caller from the
 * reminder ledger and the record. Passing a plain value — rather than letting the rules reach into a
 * database or a clock — is what keeps [NudgeDay] pure and both apps' readings of it identical.
 *
 * Every field is undefaulted: a builder that forgot [lastRingAtMs] would read every pass as the day's
 * first ring, and one that forgot [reminderMinute] would derive the band of the default time while the
 * alarm was armed from the stored one.
 */
data class NudgeFacts(
    val nowMillis: Long,
    /** The habit's reminder minute of the day, already clamped to [NudgeSchedule.minuteRange]. */
    val reminderMinute: Int,
    /** The habit's snooze length, already read through [NudgeConfig.snoozeMinutes]. */
    val snoozeMinutes: Int,
    /**
     * This habit has a session dated today, open or closed. It is about today's record, never about
     * whether a session is open now: a session left open from an earlier day is one whose day-boundary
     * close was lost, and letting it silence the reminder would silence the one thing that surfaces it.
     */
    val hasCheckedInToday: Boolean,
    /** A [NudgeResponse.SKIP] is recorded for this habit today. */
    val skippedToday: Boolean,
    /** One of today's rings was refused by the platform (on iOS, which cannot tell, always false). */
    val refusedToday: Boolean,
    /** This habit's latest ring today, posted or refused; null when nothing has rung today. */
    val lastRingAtMs: Long?,
    /** This habit's latest [NudgeResponse.SNOOZE] today: Snooze, a swipe or Clear, a tap or Check In. */
    val lastSnoozeAtMs: Long?,
    /** Another habit's session is open **and dated today**; one left open from an earlier day holds nothing. */
    val heldByOtherSession: Boolean,
    /** The latest `stopped_at` among today's sessions of any habit, from which a held ladder resumes. */
    val lastCheckOutTodayMs: Long?,
) {
    val snoozeMs: Long get() = snoozeMinutes * MILLIS_PER_MINUTE
}

/**
 * Where one habit's reminder stands today, derived afresh from [NudgeFacts] every time it is asked —
 * nothing stores a state, so a process death, a reboot or an update changes nothing.
 *
 * The day is a ladder: a first ring at the habit's minute, then another one snooze length after the
 * later of the last ring and the last snooze, until a check-in, Skip today, a refused ring or midnight.
 * Spacing runs from the instant a ring actually happened, not the instant it was armed for, so an
 * inexact alarm that delivered late spaces the next ring from when the user heard it and the ladder
 * never bursts to catch up.
 */
sealed interface NudgeDay {
    /** Checked in today, by any route. */
    data object Done : NudgeDay

    /** Skip today was chosen; silent until tomorrow's band. */
    data object Skipped : NudgeDay

    /** A ring today was refused, which ends the day's ladder. */
    data object Refused : NudgeDay

    /** Rung today, and another habit's session from today is open; the first ring is never held. */
    data object Held : NudgeDay

    /** The next ring would land at or after midnight. */
    data object Over : NudgeDay

    /** Nothing rung yet and the band opens at [opensAt]. */
    data class BeforeBand(val opensAt: Long) : NudgeDay

    /** The band is open and nothing has rung yet. */
    data object FirstDue : NudgeDay

    /** Rung today; the next ring is due once now reaches [nextAt]. */
    data class Ringing(val nextAt: Long) : NudgeDay

    /** Which ring of the day is due. Never persisted: [FIRST] picks the day's wording and [AGAIN] reuses it. */
    enum class Ring { FIRST, AGAIN }

    companion object {
        /**
         * The habit's state at `facts.nowMillis`. The checks run in precedence order and the first match
         * wins, so a check-in outranks a skip, a skip outranks a refusal, and nothing that happened
         * later in the day can reopen a ladder one of them closed.
         */
        fun of(facts: NudgeFacts, zone: TimeZone): NudgeDay {
            val today = Instant.fromEpochMilliseconds(facts.nowMillis).toLocalDateTime(zone).date
            val band = NudgeSchedule.bandOn(today, zone, facts.reminderMinute)
            return when {
                facts.hasCheckedInToday -> Done
                facts.skippedToday -> Skipped
                facts.refusedToday -> Refused
                facts.lastRingAtMs == null && facts.nowMillis < band.first -> BeforeBand(band.first)
                facts.lastRingAtMs == null -> FirstDue
                facts.heldByOtherSession -> Held
                else -> {
                    val anchor = maxOf(
                        facts.lastRingAtMs,
                        facts.lastSnoozeAtMs ?: Long.MIN_VALUE,
                        facts.lastCheckOutTodayMs ?: Long.MIN_VALUE,
                    )
                    val next = maxOf(band.first, anchor + facts.snoozeMs)
                    if (next in band) Ringing(next) else Over
                }
            }
        }
    }
}
