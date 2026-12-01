package com.checkin.app.notify.nudge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.checkin.app.CheckInApplication
import kotlinx.coroutines.launch

/**
 * Receives a habit reminder's background answers — Snooze, Skip today, and its delete intent, which
 * is the Snooze PendingIntent itself — and hands each to `GuardedNudges.respond`, which records it
 * in the reminder ledger, cancels the reminder and re-arms; an earlier day's answer is only cancelled.
 *
 * Per AOSP's `NotificationManagerService`, the delete intent is sent on a swipe (`REASON_CANCEL`), on
 * Clear all (`REASON_CANCEL_ALL`) and when `setTimeoutAfter` removes the reminder at midnight
 * (`REASON_TIMEOUT`); the app's own cancel and a deleted channel send none. The timeout's lands in
 * the new day, which is why every intent carries the ring's day and the dispatcher records no stale one.
 *
 * Writes scheduler state only — never the `_app` record — and never starts an activity: Snooze and
 * Skip today need no gate, and Check In is the reminder's tap intent, not a broadcast. Not exported,
 * since only the app's own PendingIntents send it. **Its class path and both actions are frozen**: a
 * posted reminder's PendingIntents name them across an update.
 */
class NudgeResponseReceiver : BroadcastReceiver() {

    /**
     * Mirrors [NudgeAlarmReceiver]: through `GuardedNudges`, which never throws, so a failed write
     * cannot take the process down, and `finish` in the `finally`, so the broadcast is released
     * whatever happened.
     */
    override fun onReceive(context: Context, intent: Intent?) {
        val answer = intent?.let(::answerOf) ?: return
        val app = context.applicationContext as? CheckInApplication ?: return
        val container = app.container

        // A DB read, a DB write, a cancel and an arm — past what onReceive may block for.
        val pending = goAsync()
        container.applicationScope.launch {
            try {
                container.nudges.respond(answer.habitUuid, answer.response, answer.day)
            } finally {
                pending.finish()
            }
        }
    }

    /** What one broadcast answers: which habit, how, and the day of the ring. */
    private class Answer(val habitUuid: String, val response: NudgeResponse, val day: String)

    /** The answer [intent] carries, or null for an unknown action or a missing extra. */
    private fun answerOf(intent: Intent): Answer? {
        val response = when (intent.action) {
            ACTION_SNOOZE -> NudgeResponse.SNOOZE
            ACTION_SKIP -> NudgeResponse.SKIP
            else -> null
        }
        val habitUuid = intent.getStringExtra(EXTRA_HABIT_UUID)
        val day = intent.getStringExtra(EXTRA_DAY)
        return if (response == null || habitUuid == null || day == null) null else Answer(habitUuid, response, day)
    }

    companion object {
        /** Frozen once shipped: a posted reminder's Snooze and delete intent name it. */
        const val ACTION_SNOOZE = "com.checkin.app.NUDGE_SNOOZE"

        /** Frozen once shipped: a posted reminder's Skip today names it. */
        const val ACTION_SKIP = "com.checkin.app.NUDGE_SKIP_TODAY"

        /** The uuid of the habit answered. */
        const val EXTRA_HABIT_UUID = "habit_uuid"

        /** The `yyyy-MM-dd` the answered ring rang on. */
        const val EXTRA_DAY = "nudge_day"

        /** The action a [response] is sent under. */
        fun actionFor(response: NudgeResponse): String = when (response) {
            NudgeResponse.SNOOZE -> ACTION_SNOOZE
            NudgeResponse.SKIP -> ACTION_SKIP
        }
    }
}
