package com.checkin.app.notify.nudge

import com.checkin.app.util.MILLIS_PER_MINUTE

/**
 * How often a habit reminder may ring. Its own file because this is what anyone tuning reminder
 * cadence is looking for, and the three files they would try first — [NudgeEligibility], which reads
 * the snooze length through [NudgeFacts] but does not own it, [NudgeSchedule], which owns the bands,
 * and the Android app's `NudgeCatalog`, which owns the copy — are all dead ends.
 *
 * The ladder rules ([NudgeDay]) take the gap between rings from here: the snooze length after a
 * Snooze, a tap or a check-out, doubling with each ring left alone since then up to [MAX_GAP_MINUTES]
 * ([gapMs]). A swipe or Clear is a ring left alone. **There is no daily cap across habits**, deliberately:
 * a user with four habits asked for four reminders, and a cap would decide on their behalf which
 * habits go unmentioned. Nor is there a gap between habits: no two active habits share a reminder
 * minute ([NudgeSchedule.clashFor]). A ring already due when an alarm is armed or a plan is made
 * comes one snooze length later, whatever step its ladder's back-off has reached, so nothing here
 * sets a delay of its own.
 */
object NudgeConfig {
    /**
     * The snooze lengths a habit may choose, in minutes, ascending. It is the gap before the next ring
     * after a Snooze, a tap or a check-out, and the first step of the doubling ([gapMs]) when rings are
     * left alone.
     *
     * None is under ten because Android's alarm quotas cannot hold one: an inexact allow-while-idle
     * alarm fires at most about seven times an hour in Doze (the pre-S compat quota, which inexact
     * ones keep whatever the target SDK), shared with the session reminders, and far less often in
     * the lower standby buckets. The alarm is inexact besides, so copy that names the
     * interval says "after" so many minutes and never promises an exact one.
     */
    val SNOOZE_MINUTES: List<Int> = listOf(10, 15, 20, 30, 45)

    /** A habit's snooze length before one has been chosen for it. */
    const val DEFAULT_SNOOZE_MINUTES = 10

    /** The snooze length a [stored] value stands for: a value that is not a choice reads as the default. */
    fun snoozeMinutes(stored: Int): Int = if (stored in SNOOZE_MINUTES) stored else DEFAULT_SNOOZE_MINUTES

    /** The longest gap between two rings of a ladder, however many were left alone. */
    const val MAX_GAP_MINUTES = 60

    /**
     * The gap after a ring, in milliseconds, when [ringsSinceReset] rings have gone unanswered since the
     * last reset (a Snooze, a tap or any check-out today), that ring included: [snoozeMinutes] for none
     * or one, then doubling with each further ring, up to [MAX_GAP_MINUTES]. With a 10-minute snooze
     * the gaps run 10, 20, 40, 60, 60…
     */
    fun gapMs(snoozeMinutes: Int, ringsSinceReset: Int): Long {
        var minutes = snoozeMinutes
        var step = 1
        while (step < ringsSinceReset && minutes < MAX_GAP_MINUTES) {
            minutes *= 2
            step++
        }
        return minOf(minutes, MAX_GAP_MINUTES) * MILLIS_PER_MINUTE
    }
}
