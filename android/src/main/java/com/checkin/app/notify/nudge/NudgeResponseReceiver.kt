package com.checkin.app.notify.nudge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.checkin.app.CheckInApplication
import kotlinx.coroutines.launch

/**
 * Receives a habit reminder's background answers — Snooze and Skip today — and hands each to
 * `GuardedNudges.respond`, which records it in the reminder ledger, cancels the reminder and re-arms;
 * an earlier day's answer is only cancelled. Every intent carries the ring's day, so an answer to a
 * reminder still showing from before a zone or clock change is told apart and not recorded.
 *
 * A swipe or Clear all reaches nothing here: the reminder sets no delete intent, so dismissing it is
 * a ring left alone, and the ladder backs off.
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
                container.nudges.respond(answer.habitId, answer.response.eventKind, answer.day, answer.step)
            } finally {
                pending.finish()
            }
        }
    }

    /** What one broadcast answers: which habit, how, and the day of the ring. */
    private class Answer(val habitId: String, val response: NudgeResponse, val day: String, val step: Int?)

    /** The answer [intent] carries, or null for an unknown action or a missing extra. */
    private fun answerOf(intent: Intent): Answer? {
        val response = when (intent.action) {
            ACTION_SNOOZE -> NudgeResponse.SNOOZE
            ACTION_SKIP -> NudgeResponse.SKIP
            else -> null
        }
        val habitUuid = intent.getStringExtra(EXTRA_HABIT_UUID)
        val day = intent.getStringExtra(EXTRA_DAY)
        val step = intent.getIntExtra(EXTRA_STEP, -1).takeIf { it >= 0 }
        return if (response == null ||
            habitUuid == null ||
            day == null
        ) {
            null
        } else {
            Answer(habitUuid, response, day, step)
        }
    }

    companion object {
        /** Frozen once shipped: a posted reminder's Snooze names it. */
        const val ACTION_SNOOZE = "com.checkin.app.NUDGE_SNOOZE"

        /** Frozen once shipped: a posted reminder's Skip today names it. */
        const val ACTION_SKIP = "com.checkin.app.NUDGE_SKIP_TODAY"

        /** The id of the habit answered. Its value is frozen: a posted reminder's intents carry it. */
        const val EXTRA_HABIT_UUID = "habit_uuid"

        /** The `yyyy-MM-dd` the answered ring rang on. */
        const val EXTRA_DAY = "nudge_day"

        /** The step of the ring answered; absent on a ring posted before steps were recorded. */
        const val EXTRA_STEP = "nudge_step"

        /** The action a [response] is sent under. */
        fun actionFor(response: NudgeResponse): String = when (response) {
            NudgeResponse.SNOOZE -> ACTION_SNOOZE
            NudgeResponse.SKIP -> ACTION_SKIP
        }
    }
}
