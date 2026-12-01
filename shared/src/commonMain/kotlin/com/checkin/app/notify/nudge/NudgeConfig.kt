package com.checkin.app.notify.nudge

import com.checkin.app.util.MILLIS_PER_MINUTE

/**
 * How often a habit reminder may ring. Its own file because this is what anyone tuning reminder
 * cadence is looking for, and the three files they would try first — [NudgeEligibility], which reads
 * these values but does not own them, [NudgeSchedule], which owns the bands, and the Android app's
 * `NudgeCatalog`, which owns the copy — are all dead ends.
 *
 * The ladder rules ([NudgeDay]) take only the snooze length from here: one interval for a snooze, a
 * swipe or Clear, and a ring left alone alike. The gap and the due-now delay belong to the once-a-day rules.
 *
 * Under the once-a-day rules frequency is bounded two ways and the band is **not** one of them: this
 * object holds the gap, and [NudgeSnapshot.spentToday] is the other — one nudge per habit per day.
 * **There is no daily cap across habits**, deliberately: a user with four habits asked for four
 * reminders, and a cap would decide on their behalf which habits go unmentioned.
 */
object NudgeConfig {
    /**
     * The snooze lengths a habit may choose, in minutes, ascending. It is the interval between rings
     * whatever ended the last one — a snooze, a swipe or Clear, or no answer at all.
     *
     * None is under ten because Android's alarm quotas cannot hold one: an allow-while-idle alarm
     * fires at most about seven times an hour in Doze, shared with the session reminders, and far
     * less often in the lower standby buckets. The alarm is inexact besides, so copy that names the
     * interval says "about every" so many minutes.
     */
    val SNOOZE_MINUTES: List<Int> = listOf(10, 15, 20, 30, 45)

    /** A habit's snooze length before one has been chosen for it. */
    const val DEFAULT_SNOOZE_MINUTES = 10

    /** The snooze length a [stored] value stands for: a value that is not a choice reads as the default. */
    fun snoozeMinutes(stored: Int): Int = if (stored in SNOOZE_MINUTES) stored else DEFAULT_SNOOZE_MINUTES

    /**
     * The once-a-day rules' minimum spacing between two nudges, **whichever habits they belong to**,
     * read by [NudgeEligibility]'s once-a-day rules and by [NudgePlan.plan].
     *
     * Global rather than per habit, because per habit it would bound nothing: each habit sends once
     * a day anyway. What it stops is two habits with the same time — or one whose inexact alarm
     * slipped into another's — arriving back to back as a pair of high-importance messages, which
     * reads as the app malfunctioning rather than as two reminders.
     *
     * It defers a nudge rather than cancelling it: the nudge is not marked sent, and the alarm is
     * armed for the instant the gap clears while the band is still open. That is what keeps the rule
     * from silently costing a habit its reminder, and why [NudgeSchedule]'s latest choosable time
     * leaves room for it before midnight.
     */
    const val MIN_GAP_MS = 90L * MILLIS_PER_MINUTE

    /**
     * How long the once-a-day alarm waits when the nudge it is armed for is already due, read by
     * [NudgeEligibility]'s once-a-day rules and by [NudgePlan.plan].
     *
     * Only an arm made off the back of something else lands on a due nudge: a process start, a new
     * reminder time, a pass that threw. The commonest of those is the user opening the app, and firing
     * then posts "you haven't checked in" seconds later over the screen they opened to check in from.
     * Half an hour gives them the chance to, and the pass that fires then asks again. It is also
     * what keeps a pass that throws every time from re-arming itself at the alarm's minimum
     * futurity, a wake every few seconds for the rest of the band.
     */
    const val DUE_NOW_DELAY_MS = 30L * MILLIS_PER_MINUTE
}
