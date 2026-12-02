package com.checkin.app.notify.nudge

/**
 * How often a habit reminder may ring. Its own file because this is what anyone tuning reminder
 * cadence is looking for, and the three files they would try first — [NudgeEligibility], which reads
 * the snooze length through [NudgeFacts] but does not own it, [NudgeSchedule], which owns the bands,
 * and the Android app's `NudgeCatalog`, which owns the copy — are all dead ends.
 *
 * The ladder rules ([NudgeDay]) take only the snooze length from here: one interval for a snooze, a
 * swipe or Clear, and a ring left alone alike. **There is no daily cap across habits**, deliberately:
 * a user with four habits asked for four reminders, and a cap would decide on their behalf which
 * habits go unmentioned. Nor is there a gap between habits: no two active habits share a reminder
 * minute ([NudgeSchedule.clashFor]). A ring already due when an alarm is armed or a plan is made
 * comes one snooze length later, the same interval again, so nothing here sets a delay of its own.
 */
object NudgeConfig {
    /**
     * The snooze lengths a habit may choose, in minutes, ascending. It is the interval between rings
     * whatever ended the last one — a snooze, a swipe or Clear, or no answer at all.
     *
     * None is under ten because Android's alarm quotas cannot hold one: an inexact allow-while-idle
     * alarm fires at most about seven times an hour in Doze (the pre-S compat quota, which inexact
     * ones keep whatever the target SDK), shared with the session reminders, and far less often in
     * the lower standby buckets. The alarm is inexact besides, so copy that names the
     * interval says "about every" so many minutes.
     */
    val SNOOZE_MINUTES: List<Int> = listOf(10, 15, 20, 30, 45)

    /** A habit's snooze length before one has been chosen for it. */
    const val DEFAULT_SNOOZE_MINUTES = 10

    /** The snooze length a [stored] value stands for: a value that is not a choice reads as the default. */
    fun snoozeMinutes(stored: Int): Int = if (stored in SNOOZE_MINUTES) stored else DEFAULT_SNOOZE_MINUTES
}
