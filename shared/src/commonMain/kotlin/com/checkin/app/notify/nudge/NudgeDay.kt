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
 * Every field is undefaulted: a builder that forgot [ringsTodayMs] would read every pass as the day's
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
     * When the user last saved the habit: its row's `updated_at`. It decides [NudgeDay.SavedLate], so
     * a write that is not the user's own must leave that column alone, or it silences a day.
     */
    val habitSavedAtMs: Long,
    /**
     * This habit has a session dated today, open or closed. It is about today's record, never about
     * whether a session is open now: a session left open from an earlier day is one whose day-boundary
     * close was lost, and letting it silence the reminder would silence the one thing that surfaces it.
     */
    val hasCheckedInToday: Boolean,
    /** A [NudgeResponse.SKIP] is recorded for this habit today. */
    val skippedToday: Boolean,
    /** This device's platform refused one of today's rings (on iOS, which cannot tell, always false). */
    val refusedToday: Boolean,
    /** Every ring of this habit today, posted on any device or refused on this one, ascending; empty when nothing has rung today. */
    val ringsTodayMs: List<Long>,
    /** This habit's latest [NudgeResponse.SNOOZE] today: Snooze, a tap or Check In. */
    val lastSnoozeAtMs: Long?,
    /** Another habit's session is open **and dated today**; one left open from an earlier day holds nothing. */
    val heldByOtherSession: Boolean,
    /** The latest `stopped_at` among today's sessions of any habit, from which a held ladder resumes. */
    val lastCheckOutTodayMs: Long?,
) {
    val snoozeMs: Long get() = snoozeMinutes * MILLIS_PER_MINUTE

    /** This habit's latest ring today; null when nothing has rung today. */
    val lastRingAtMs: Long? get() = ringsTodayMs.maxOrNull()

    /**
     * Today's rings since the last reset — a Snooze (a tap and Check In record one too) or any habit's
     * check-out today — which is what [NudgeConfig.gapMs] doubles the gap by. A swipe or Clear records
     * nothing, so it resets nothing.
     */
    val ringsSinceReset: Int
        get() {
            val reset = maxOf(lastSnoozeAtMs ?: Long.MIN_VALUE, lastCheckOutTodayMs ?: Long.MIN_VALUE)
            return ringsTodayMs.count { it > reset }
        }
}

/**
 * Where one habit's reminder stands today, derived afresh from [NudgeFacts] every time it is asked —
 * nothing stores a state, so a process death, a reboot or an update changes nothing.
 *
 * The day is a ladder: a first ring at the habit's minute, then another one gap after the latest of
 * the last ring, the last snooze and today's last check-out, until a check-in, Skip today, a refused
 * ring, a save of the habit past its minute or midnight. The gap is the snooze length after a reset
 * and doubles with each ring left alone, up to an hour ([NudgeConfig.gapMs]), so an ignored reminder
 * backs off instead of nagging.
 * Spacing runs from the instant a ring actually happened, not the instant it was armed for, so an
 * inexact alarm that delivered late spaces the next ring from when the user heard it and the ladder
 * never bursts to catch up.
 */
sealed interface NudgeDay {
    /** Checked in today, by any route. */
    data object Done : NudgeDay

    /** Skip today was chosen; silent until tomorrow's band. */
    data object Skipped : NudgeDay

    /** A ring today was refused on this device, which ends the day's ladder here. */
    data object Refused : NudgeDay

    /**
     * The habit was created, edited or restored today with its minute already past: nothing was
     * missed, so it is silent until tomorrow's band.
     */
    data object SavedLate : NudgeDay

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

    /**
     * Whether a reminder of the habit still showing comes down: the user has settled its day, by a
     * check-in, Skip today or a late save, on this device or another.
     */
    val clearsReminder: Boolean
        get() = when (this) {
            Done, Skipped, SavedLate -> true
            Refused, Held, Over, is BeforeBand, FirstDue, is Ringing -> false
        }

    /** Which ring of the day is due. Never persisted: [FIRST] picks the day's wording and [AGAIN] reuses it. */
    enum class Ring { FIRST, AGAIN }

    companion object {
        /**
         * The habit's state at `facts.nowMillis`. The checks run in precedence order and the first match
         * wins, so a check-in outranks a skip, a skip outranks a refusal, and nothing that happened
         * later in the day can reopen a ladder one of them closed. A late save closes it only while the
         * minute it was saved with stands: a new minute still ahead opens it again.
         */
        fun of(facts: NudgeFacts, zone: TimeZone): NudgeDay {
            val today = Instant.fromEpochMilliseconds(facts.nowMillis).toLocalDateTime(zone).date
            val band = NudgeSchedule.bandOn(today, zone, facts.reminderMinute)
            val lastRing = facts.lastRingAtMs
            return when {
                facts.hasCheckedInToday -> Done
                facts.skippedToday -> Skipped
                facts.refusedToday -> Refused
                NudgeSchedule.savedAfterOpening(facts.habitSavedAtMs, facts.nowMillis, zone, facts.reminderMinute) ->
                    SavedLate
                lastRing == null && facts.nowMillis < band.first -> BeforeBand(band.first)
                lastRing == null -> FirstDue
                facts.heldByOtherSession -> Held
                else -> {
                    val anchor = maxOf(
                        lastRing,
                        facts.lastSnoozeAtMs ?: Long.MIN_VALUE,
                        facts.lastCheckOutTodayMs ?: Long.MIN_VALUE,
                    )
                    val gap = NudgeConfig.gapMs(facts.snoozeMinutes, facts.ringsSinceReset)
                    val next = maxOf(band.first, anchor + gap)
                    if (next in band) Ringing(next) else Over
                }
            }
        }
    }
}
