package com.checkin.app.notify

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.checkin.app.R
import com.checkin.app.notify.nudge.NudgeResponse
import com.checkin.app.notify.nudge.NudgeResponseReceiver

/**
 * Turns a [NotificationSpec] into a platform [Notification] — the one place that decides how any of
 * the app's notifications look.
 *
 * Split from [Notifier] because a foreground service must hand `startForeground` an already-built
 * notification rather than ask for one to be posted, and that call has to succeed whether or not
 * POST_NOTIFICATIONS is granted, so it cannot go through the guarded path. Building and posting are
 * therefore two steps.
 */
class NotificationFactory(private val context: Context) {

    fun build(spec: NotificationSpec): Notification {
        val builder = NotificationCompat.Builder(context, spec.channelId)
            // The brand mark is the small icon for every notification the app sends, never platform
            // stock. Status-bar icons keep only their alpha, so this one is white-on-transparent.
            .setSmallIcon(R.drawable.ic_stat_check_in)
            // Brass-fill for the icon chip and the action text, so neither takes the device's dynamic
            // accent. One value in both themes; the system adjusts it for its own shade.
            .setColor(ContextCompat.getColor(context, R.color.notification_accent))
            .setContentTitle(spec.title)
            .setContentText(spec.body)
            .setContentIntent(contentIntent(spec))
            .setOngoing(spec.ongoing)
            .setSilent(spec.silent)
            // Always false, so the app decides when a notification leaves the tray. Whoever handles
            // a tap or an answer cancels it explicitly — `PostedNudges.retire` for a habit reminder's
            // tap, `NudgeResponseReceiver` for its Snooze and Skip today, `NotificationDismissReceiver`
            // for a Dismiss, the service for the session reminder's check-out — which keeps that
            // cancel in one place per notification instead of splitting it between the platform and
            // the handler.
            .setAutoCancel(false)

        // An ongoing notification is a live status line, not a message: expanding it would only
        // repeat the same short text behind a chevron. Everything else carries a sentence that can
        // outrun one line.
        if (!spec.ongoing) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(spec.body))
        }

        // Hands the ticking to the platform. `setUsesChronometer` is meaningless without a `when`,
        // and `setShowWhen` is explicit because an ongoing notification does not show one by default.
        spec.chronometerBase?.let { base ->
            builder.setWhen(base)
                .setShowWhen(true)
                .setUsesChronometer(true)
        }

        spec.actions.forEachIndexed { index, action ->
            val intent = when (action) {
                is NotificationAction.Launch -> launchIntent(actionRequestCode(spec.id, index), action.launchExtra)
                is NotificationAction.SameAsTap -> contentIntent(spec)
                is NotificationAction.Respond -> responseIntent(action.response, spec)
                is NotificationAction.Dismiss -> dismissIntent(actionRequestCode(spec.id, index), spec.id)
            }
            builder.addAction(action.iconRes, action.label, intent)
        }

        spec.timeoutAfterMs?.takeIf { it > 0 }?.let(builder::setTimeoutAfter)
        spec.category?.let(builder::setCategory)
        // Never `setOnlyAlertOnce`: a habit reminder's re-ring replaces it in place under the same id
        // and must alert again. Never a full-screen intent or `CATEGORY_ALARM` either: a reminder is
        // an ordinary notification on an inexact schedule, not a system alarm.

        return builder.build()
    }

    /**
     * A habit's nudge taps all share [NUDGE_TAP_REQUEST_CODE] and differ by data URI, which
     * `PendingIntent` equality does compare — so each habit's notification keeps its own target
     * without a request code per habit. Everything else keys its code off its notification id.
     */
    private fun contentIntent(spec: NotificationSpec): PendingIntent = spec.launchHabitUuid?.let { uuid ->
        launchIntent(NUDGE_TAP_REQUEST_CODE, spec.launchExtra, uuid)
    } ?: launchIntent(contentRequestCode(spec.id), spec.launchExtra)

    /**
     * [PendingIntent] equality ignores extras, so two intents that differ only by what they carry
     * collide under `FLAG_UPDATE_CURRENT` and the second silently rewrites the first — a "Check Out"
     * action would end up behind the notification's own body tap. Distinct request codes, or for a
     * nudge distinct data, are what keeps them apart.
     */
    private fun launchIntent(requestCode: Int, launchExtra: String?, habitUuid: String? = null): PendingIntent {
        val intent = LaunchExtras.tapIntent(context).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            launchExtra?.let { putExtra(it, true) }
            habitUuid?.let {
                putExtra(LaunchExtras.HABIT_UUID, it)
                data = "$NUDGE_TAP_URI_PREFIX$it".toUri()
            }
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * A broadcast to [NudgeResponseReceiver] answering [spec]'s habit reminder with [response]. Every
     * habit's Snooze shares [NUDGE_SNOOZE_REQUEST_CODE] and every Skip today [NUDGE_SKIP_REQUEST_CODE];
     * the intent identifier `<uuid>/<yyyy-MM-dd>` tells habits and days apart, since `PendingIntent`
     * equality compares it. No data URI: an explicit intent carrying data would not match the
     * receiver's data-less filter under strict intent matching. The day in the identity also keeps
     * `FLAG_UPDATE_CURRENT` from handing yesterday's tray entry today's extras.
     */
    private fun responseIntent(response: NudgeResponse, spec: NotificationSpec): PendingIntent {
        val uuid = requireNotNull(spec.launchHabitUuid) { "a response needs the habit it answers" }
        val day = requireNotNull(spec.responseDay) { "a response needs the day it answers" }
        val intent = Intent(context, NudgeResponseReceiver::class.java)
            .setAction(NudgeResponseReceiver.actionFor(response))
            .setIdentifier("$uuid/$day")
            .putExtra(NudgeResponseReceiver.EXTRA_HABIT_UUID, uuid)
            .putExtra(NudgeResponseReceiver.EXTRA_DAY, day)
            .apply { spec.responseStep?.let { putExtra(NudgeResponseReceiver.EXTRA_STEP, it) } }
        return PendingIntent.getBroadcast(
            context,
            responseRequestCode(response),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * A broadcast to [NotificationDismissReceiver] taking notification [notificationId] down. Its code
     * comes from the action band like a [NotificationAction.Launch]'s; a broadcast and an activity
     * `PendingIntent` never match each other, so the two kinds cannot rewrite one another's target.
     */
    private fun dismissIntent(requestCode: Int, notificationId: Int): PendingIntent {
        val intent = Intent(context, NotificationDismissReceiver::class.java)
            .setAction(NotificationDismissReceiver.ACTION_DISMISS)
            .putExtra(NotificationDismissReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun responseRequestCode(response: NudgeResponse): Int = when (response) {
        NudgeResponse.SNOOZE -> NUDGE_SNOOZE_REQUEST_CODE
        NudgeResponse.SKIP -> NUDGE_SKIP_REQUEST_CODE
    }

    private fun contentRequestCode(notificationId: Int): Int = CONTENT_REQUEST_BASE + notificationId

    private fun actionRequestCode(notificationId: Int, index: Int): Int =
        ACTION_REQUEST_BASE + notificationId * MAX_ACTIONS + index

    private companion object {
        /**
         * Content codes are offset off zero rather than being the notification id itself: request
         * codes are a namespace shared with *previously installed* versions of the app, whose
         * notifications survive an update, and earlier releases used the low numbers that are also
         * notification ids here. Since [PendingIntent] equality ignores extras, posting under a bare
         * id rewrites one of those still-posted notifications' tap target to the wrong screen.
         */
        const val CONTENT_REQUEST_BASE = 1_000

        /**
         * Clear of the content codes, with room for [MAX_ACTIONS] per notification. Both bands, and
         * the two the alarms use, are listed together in [NotificationIds].
         */
        const val ACTION_REQUEST_BASE = 10_000

        /**
         * Actions per notification the request-code scheme has room for. Android shows three. A habit
         * reminder never takes a [NotificationAction.Launch]: its ids in the 100_000s times this land
         * past every band, in codes [NotificationIds] does not allocate.
         */
        const val MAX_ACTIONS = 8

        /**
         * Every habit's reminder tap, and its Check In action, which is the same PendingIntent; listed
         * with the other bands in [NotificationIds].
         */
        const val NUDGE_TAP_REQUEST_CODE = 30_000

        /** Every habit's Snooze, told apart by intent identifier. */
        const val NUDGE_SNOOZE_REQUEST_CODE = 30_001

        /** Every habit's Skip today, told apart by intent identifier. */
        const val NUDGE_SKIP_REQUEST_CODE = 30_002

        /** The scheme exists only to make each habit's tap intent distinct; nothing resolves it. */
        const val NUDGE_TAP_URI_PREFIX = "checkin://nudge/"
    }
}
