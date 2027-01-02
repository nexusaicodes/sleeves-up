package com.checkin.app.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.checkin.app.CheckInApplication

/**
 * A notification's Dismiss button ([NotificationAction.Dismiss]): takes the notification whose id the
 * intent carries out of the tray and does nothing else. No record, no ledger and no alarm changes, so
 * the session reminder's next post is the one already armed.
 *
 * Unexported: only the app's own PendingIntents send this, and the action is frozen, since a tray
 * entry posted by an earlier version carries it across an update.
 */
class NotificationDismissReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_DISMISS) return
        val id = intent.getIntExtra(EXTRA_NOTIFICATION_ID, NO_ID)
        if (id == NO_ID) return
        val app = context.applicationContext as? CheckInApplication ?: return
        app.container.notifier.cancel(id)
    }

    companion object {
        const val ACTION_DISMISS = "com.checkin.app.NOTIFICATION_DISMISS"
        const val EXTRA_NOTIFICATION_ID = "notification_id"
        private const val NO_ID = -1
    }
}
