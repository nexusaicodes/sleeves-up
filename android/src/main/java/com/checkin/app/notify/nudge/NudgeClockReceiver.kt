package com.checkin.app.notify.nudge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.checkin.app.CheckInApplication
import kotlinx.coroutines.launch

/**
 * Re-arms the habit-reminder alarm when the device's time zone or clock changes: the alarm is set for an
 * instant, and a reminder is a local time of day.
 *
 * It re-arms and never rings: a reminder the change has made due comes one snooze length on, as after
 * any other re-arm ([NudgeDispatcher.rearm]).
 *
 * The system server sends both broadcasts to manifest receivers of an app in the background, exported
 * or not (`AlarmManagerService`, `ActivityManager.checkComponentPermission`).
 */
class NudgeClockReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (action != Intent.ACTION_TIMEZONE_CHANGED && action != Intent.ACTION_TIME_CHANGED) return
        val app = context.applicationContext as? CheckInApplication ?: return
        val container = app.container

        val pending = goAsync()
        container.applicationScope.launch {
            try {
                container.nudges.rearmNow()
            } finally {
                pending.finish()
            }
        }
    }
}
