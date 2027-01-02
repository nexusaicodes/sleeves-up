package com.checkin.app.notify.nudge

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Decides whether one habit's reminder rings now, and when the single checkpoint alarm should next
 * fire across all of them.
 *
 * This object together with [NudgeDay] is the whole decision surface of the nudge layer, and both are
 * pure: no clock, no database, no Android. A change to the ladder's timing or precedence (the order
 * of checks, the anchor a re-ring counts from, the gap and its back-off) is a change in [NudgeDay.of]; what
 * rings now and what is armed across habits is a change here. Nowhere else decides, which is what
 * keeps the nudge layer from reaching into tracking logic.
 *
 * **Nothing here asks whether the user wants nudges at all** — that is the notification channel's
 * question, and each habit has its own channel. A pref beside it would be subordinate to it (a
 * blocked channel refuses the post whatever the pref says) and so could only ever agree or lie.
 *
 * There is likewise no do-not-disturb window: Android's per-channel settings already give the user
 * one, and an app-invented second policy would apply only to nudges while the session reminder and
 * the timer notification ignored it — a quiet window the app could not actually honour.
 *
 * There is likewise **no tracking-started gate**. These reminders — "you haven't checked in today" —
 * are for exactly the user who has not started yet, so requiring a first check-in would lock them
 * away from their audience. A user who finds them unwelcome turns the habit's channel off, which is
 * one long-press on the notification itself.
 *
 * **Nothing here caps rings or spaces habits apart.** Each habit's ladder is its own: no daily cap
 * across habits (a user with four habits asked for four reminders) and no gap between them, since no
 * two active habits share a reminder minute ([NudgeSchedule.clashFor]). On iOS a habit whose
 * reminders are switched off in the app is simply left out of what the caller passes.
 *
 * Two questions are asked of the same derivation: [ringNow] — what rings now — and [nextRingAt] —
 * when this habit's alarm should next fire. [nextRingAcross] is the minimum over every habit,
 * because the habits share one alarm.
 *
 * Only active habits are read: an archived habit is never read, which is all that "an archived
 * habit sends no nudges" means. There is no tracking-started gate either, since a "you haven't
 * checked in" reminder exists for the user who has not started.
 *
 * **Nudges default on**: the user who has not formed the habit is the one who never goes looking
 * for a switch. Nothing attributes a check-in to a reminder; if effectiveness ever needs measuring,
 * build the reader first.
 */
object NudgeEligibility {

    /**
     * The ring due now for this habit: [NudgeDay.Ring.FIRST] while the band is open and nothing has
     * rung, [NudgeDay.Ring.AGAIN] once a ringing ladder's next ring is reached, otherwise null. Per
     * habit, with nothing carried across habits: another habit's ring never holds this one back.
     */
    fun ringNow(facts: NudgeFacts, zone: TimeZone): NudgeDay.Ring? = when (val day = NudgeDay.of(facts, zone)) {
        NudgeDay.FirstDue -> NudgeDay.Ring.FIRST
        is NudgeDay.Ringing -> NudgeDay.Ring.AGAIN.takeIf { day.nextAt <= facts.nowMillis }
        else -> null
    }

    /**
     * When this habit's alarm should next fire; always after now.
     *
     * A band still ahead is its opening, and a ladder's next ring still ahead is that ring. A ring
     * already due — the first or a later one — is armed one snooze length out, whatever step its
     * ladder's back-off has reached: only an arm made off the back of something else lands on a due
     * ring (a process start, another habit's change, a pass that threw), the commonest is the user opening the app,
     * and ringing then would land over the screen they opened to check in from. It also bounds a pass
     * that throws every time to one wake per interval.
     *
     * An instant that leaves today's band, and every state with nothing left today (done, skipped,
     * refused, saved late, held or over), arms tomorrow's band opening instead. Held arms nothing today on
     * purpose: the other habit's check-out re-arms.
     */
    fun nextRingAt(facts: NudgeFacts, zone: TimeZone): Long {
        val today = Instant.fromEpochMilliseconds(facts.nowMillis).toLocalDateTime(zone).date
        val band = NudgeSchedule.bandOn(today, zone, facts.reminderMinute)
        val dueLater = facts.nowMillis + facts.snoozeMs
        val todays = when (val day = NudgeDay.of(facts, zone)) {
            is NudgeDay.BeforeBand -> day.opensAt
            NudgeDay.FirstDue -> dueLater
            is NudgeDay.Ringing -> if (day.nextAt > facts.nowMillis) day.nextAt else dueLater
            else -> null
        }
        return todays?.takeIf { it in band }
            ?: NudgeSchedule.bandOn(today.plus(1, DateTimeUnit.DAY), zone, facts.reminderMinute).first
    }

    /**
     * The instant the one checkpoint alarm is armed for: the soonest [nextRingAt] of any habit, or
     * null when there are no habits to remind. One alarm rather than one per habit, because a
     * `PendingIntent` per habit is a request code per habit, and the pass the alarm runs asks every
     * habit at once.
     */
    fun nextRingAcross(facts: List<NudgeFacts>, zone: TimeZone): Long? = facts.minOfOrNull { nextRingAt(it, zone) }
}
