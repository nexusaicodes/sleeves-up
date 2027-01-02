package com.checkin.app.ui

import com.checkin.app.launch.PresenceCheckSignal
import com.checkin.app.ui.welcome.FirstRun

/** What occupies the whole window; [rootSurface] picks one, [AppRoot] draws it. */
internal enum class RootSurface {
    WELCOME,

    /** Nothing drawn, for the instant before what belongs here is known. */
    BLANK,
    JOIN_ACCOUNT,
    NAME_HABIT,
    HABIT_PICKER,
    GATE,
    WIDGET_PAGE,
    APP,
}

/**
 * The surface that outranks the rest, [RootSurface]'s order top to bottom.
 *
 * **The welcome outranks the gate**, because an introduction the app owes is worth more than the
 * few seconds it delays an action, and the reverse ordering delivers the tour *after* the user
 * has already checked in — an introduction to an app they have just used. The reachable case is an
 * install updated from a build without the welcome: it owes the tour while its alarms are armed and
 * its notifications live, so a nudge tap can raise the gate with the tour still owed. The request
 * survives the read (its 10-minute fuse only retires in
 * [MainActivity.onStart][com.checkin.app.MainActivity.onStart]), so the check-in follows immediately.
 *
 * **The naming step outranks the gate for the same reason**: an install updated onto habits owes a
 * name for the record it carried, and a nudge already in its tray can raise the gate before the
 * user has opened the app since. A gate passed first would check in to a habit the Check In screen
 * then cannot name.
 *
 * [resolvingTaps] is how many taps (a nudge, the widget, a pick) are still deciding what they open,
 * and [celebrating] whether a check-out is being celebrated.
 */
internal fun rootSurface(
    step: FirstRun.Step,
    resolvingTaps: Int,
    request: PresenceCheckSignal.Request,
    widgetPageDue: Boolean,
    celebrating: Boolean,
): RootSurface = when {
    step == FirstRun.Step.WELCOME -> RootSurface.WELCOME

    // Until the habits table has answered: blank, rather than the app drawn and then replaced by the
    // naming step, or the gate opened ahead of it.
    step == FirstRun.Step.PENDING -> RootSurface.BLANK
    step == FirstRun.Step.JOIN_ACCOUNT -> RootSurface.JOIN_ACCOUNT
    step == FirstRun.Step.NAME_HABIT -> RootSurface.NAME_HABIT

    // Blank for the PENDING step's reason: a nav host drawn and then replaced could be tapped in
    // between.
    resolvingTaps > 0 -> RootSurface.BLANK

    // A check-in whose habit is still the user's to say: the picker stands where the gate will, and a
    // pick replaces it with the gate for that habit.
    request.choosingHabit -> RootSurface.HABIT_PICKER
    request.reason != PresenceCheckSignal.Reason.NONE -> RootSurface.GATE

    // Below the gate, which answers a tap the user just made, and never under the celebration: the
    // first check-out's celebration makes the page due, and the page follows once it closes.
    widgetPageDue && !celebrating -> RootSurface.WIDGET_PAGE
    else -> RootSurface.APP
}
