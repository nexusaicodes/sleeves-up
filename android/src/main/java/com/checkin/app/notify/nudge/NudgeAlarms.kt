package com.checkin.app.notify.nudge

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import kotlinx.datetime.toKotlinTimeZone
import java.time.ZoneId

/**
 * The single wake-up that carries every habit's reminder rings: one alarm, set for the instant
 * [NudgeEligibility.nextRingAcross] names — the soonest any habit's first ring or re-ring is due.
 *
 * **This exists because a periodic worker could not do the job.** [NudgeWorker] asks its question at
 * whatever moment it happens to run, and an app the user is not opening drops through Android's
 * standby buckets until that is roughly once a day — at a *consistent* hour, since a deferred
 * periodic job settles into one. A nudge whose trigger is "is it past the chosen time" then never
 * fires again, and the failure is self-reinforcing: the user this feature exists for is precisely the one
 * whose worker has stopped running. A time-of-day trigger needs a time-of-day primitive.
 *
 * Inexact, for the reasons set out on [com.checkin.app.session.SessionAlarms]. An allow-while-idle
 * alarm may land up to three quarters of its futurity late, capped at an hour, and fires at most
 * about seven times an hour in Doze: an inexact one set through a `PendingIntent` takes the pre-S
 * compat quota whatever the target SDK (`AlarmManagerService`, `lowerQuota = !exact`), not the 72
 * an hour an exact one gets. That compat flag is not exempt from the standby buckets, which allow
 * fewer still unless charging (working 10, frequent 2, rare 1 an hour, restricted 1 a day). That is
 * why no snooze length is under ten minutes and why copy naming the interval never promises it. The
 * ladder spaces each ring from when the last one actually rang, so a late delivery never makes the
 * next ones burst.
 *
 * **Deliberately stateless, unlike [com.checkin.app.session.SessionAlarms].** That seam persists its
 * armed instants because they are derived from a session and cannot be recomputed without it. The
 * next ring is derivable from now, the chosen times, the record and the day's rings and responses,
 * so there is nothing to store and nothing to reconcile against `AlarmManager` (which cannot be asked
 * what is still set).
 *
 * **This seam only sets an instant; [NudgeDispatcher] decides it.** The alarm is one `PendingIntent`,
 * so whatever arms last wins, and a caller arming a plain band opening would replace a re-ring or a
 * snoozed ring, or skip a band that is open but unrung. Arming sites therefore go through
 * [NudgeDispatcher] — via `GuardedNudges.runPass` and `GuardedNudges.rearmNow`, which fall back
 * to [armFallback] when the dispatcher cannot be built — never through [arm] directly.
 */
interface NudgeAlarms {
    /** Arms the checkpoint alarm for [atMs], replacing whatever was set. A past instant fires at once. */
    fun arm(atMs: Long)
}

/**
 * What to arm when the habits or the day's rings cannot be read: [NudgeSchedule.fallbackAfter] over
 * the earliest band any habit could have — one shortest snooze length on while it is open, else its
 * next opening. [earliestMinute] is the earliest reminder minute as last read from the habits (held
 * in memory by `HabitFollower`), so this needs no database read; waking early costs one pass, which
 * re-arms from the real state if it can read it, where waking late costs a reminder.
 */
fun NudgeAlarms.armFallback(nowMs: Long, zone: ZoneId, earliestMinute: Int) =
    arm(NudgeSchedule.fallbackAfter(nowMs, zone.toKotlinTimeZone(), earliestMinute))

class AndroidNudgeAlarms(private val context: Context) : NudgeAlarms {

    private val alarmManager: AlarmManager?
        get() = context.getSystemService(AlarmManager::class.java)

    // RTC_WAKEUP, not ELAPSED_REALTIME: a checkpoint is a local wall-clock time.
    override fun arm(atMs: Long) {
        alarmManager?.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pendingIntent())
    }

    /**
     * One PendingIntent, rebuilt identically each time so arming replaces rather than accumulates.
     * The request code sits clear of every other sender's band — the whole allocation is listed in
     * [com.checkin.app.notify.NotificationIds] — because all of them share one process-wide
     * namespace and equality ignores extras, so a collision would make one silently overwrite
     * another.
     */
    private fun pendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE_CHECKPOINT,
        Intent(context, NudgeAlarmReceiver::class.java).setAction(NudgeAlarmReceiver.ACTION_CHECKPOINT),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private companion object {
        const val REQUEST_CODE_CHECKPOINT = 20_010
    }
}
