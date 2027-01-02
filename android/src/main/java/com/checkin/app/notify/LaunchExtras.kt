package com.checkin.app.notify

import android.content.Context
import android.content.Intent

/**
 * The extras a notification or the home-screen widget sets on its tap intent to tell
 * [com.checkin.app.MainActivity] what the user was answering: a boolean per action, each of which opens
 * the presence gate, and the habit a nudge was about. None is ever read by a service. Why this sits in
 * `notify/` rather than `nudge/`: see the tree map in [Notifier].
 *
 * `MainActivity.handlePresenceIntent` consumes whichever is set and clears it, so an Activity
 * recreation cannot replay a tap the user has already answered. It reads them only from an intent
 * started through [TAP_ENTRY], which no other app can start.
 *
 * A nudge tap carries a `checkin://nudge/<uuid>` data URI beside the habit's uuid: `PendingIntent`
 * equality ignores extras, so the URI is what keeps each habit's tap distinct under the one request
 * code.
 */
object LaunchExtras {

    /**
     * The unexported activity alias every tap intent targets. `MainActivity` itself is exported as the
     * launcher, so extras arriving there directly could come from any app. Frozen: a posted
     * notification or a placed widget holds a PendingIntent naming it.
     */
    const val TAP_ENTRY = "com.checkin.app.TapEntry"

    /** An explicit intent to [TAP_ENTRY], for a tap's extras to ride on. */
    fun tapIntent(context: Context): Intent = Intent().setClassName(context, TAP_ENTRY)

    /**
     * Set by the ongoing timer notification's Check Out action. Checks the active session out once
     * the gate passes — check-out is never un-gated — and records it as
     * [ClosedBy.TIMER_NOTIFICATION][com.checkin.app.data.local.ClosedBy.TIMER_NOTIFICATION].
     */
    const val CHECK_OUT_FROM_TIMER = "check_out_from_timer"

    /**
     * Set by the session reminder's Check Out action. Same effect as [CHECK_OUT_FROM_TIMER], and a
     * separate key only so the export can tell the two apart: the reminder exists to catch a session
     * the user has stopped noticing, so a check-out from it means something the timer's does not.
     */
    const val CHECK_OUT_FROM_REMINDER = "check_out_from_reminder"

    // Never reuse "check_out" for a new extra: older builds posted it, and an extra rides an
    // already-posted notification's PendingIntent across an update.

    /**
     * Set by a habit reminder's tap and its Check In action, which share one PendingIntent. Opens a
     * session for [HABIT_UUID]'s habit once the gate passes, and counts as a snooze. Its value is
     * frozen: an already-posted reminder carries it across an update.
     */
    const val NUDGE_TAP = "check_in"

    /**
     * Which habit a reminder tap is about, by uuid. Always present beside [NUDGE_TAP]; a tap without
     * it does nothing, since an update empties the tray of any reminder an older build posted.
     */
    const val HABIT_UUID = "habit_uuid"

    /**
     * Set by the home-screen widget's button and the Quick Settings tile, and the only thing either
     * carries: what the tap opens — the open session's check-out, the gate for the one habit, or the
     * picker — is decided from the rows at the tap, never from what the surface was showing. Both are
     * the same door, so a check-out through either is recorded as
     * [ClosedBy.WIDGET][com.checkin.app.data.local.ClosedBy.WIDGET].
     */
    const val WIDGET_TAP = "widget_tap"

    /** [tapIntent] carrying [WIDGET_TAP]: what the widget's button and the tile start. */
    fun widgetTapIntent(context: Context): Intent = tapIntent(context).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(WIDGET_TAP, true)
    }
}
