package com.checkin.app.notify

import com.checkin.app.notify.nudge.NudgeResponse

/** A button on a notification, by what pressing it does. */
sealed interface NotificationAction {
    val iconRes: Int
    val label: String

    /** Opens the Activity with [launchExtra] set; the timer's and the session reminder's Check Out. */
    data class Launch(override val iconRes: Int, override val label: String, val launchExtra: String) :
        NotificationAction

    /**
     * Fires the notification's own tap intent, so pressing it is a tap in every respect: a habit
     * reminder's Check In, which opens the gate for its habit and counts as a snooze, as a tap does.
     */
    data class SameAsTap(override val iconRes: Int, override val label: String) : NotificationAction

    /**
     * Answers a habit reminder in the background, opening nothing: Snooze or Skip today. Needs
     * [NotificationSpec.launchHabitUuid] and [NotificationSpec.responseDay], which say what it answers.
     */
    data class Respond(override val iconRes: Int, override val label: String, val response: NudgeResponse) :
        NotificationAction

    /**
     * Takes the notification out of the tray and does nothing else, through
     * [NotificationDismissReceiver]: the session reminder's Dismiss. No icon, since the platform's
     * notification templates draw an action as its label alone.
     */
    data class Dismiss(override val label: String) : NotificationAction {
        override val iconRes: Int = 0
    }
}

/** A notification to post. Presentation only — the decision to send lives in the caller's rules. */
data class NotificationSpec(
    val id: Int,
    val channelId: String,
    val title: String,
    val body: String,
    /** Extra flipped to true on the launch intent, so the Activity knows what the tap meant. */
    val launchExtra: String? = null,
    /**
     * The habit a tap is about, carried as [LaunchExtras.HABIT_UUID] and as the intent's data URI.
     * Set by a nudge alone: the timer and the session reminder are about the one open session, which
     * the Activity reads off the database.
     */
    val launchHabitUuid: String? = null,
    val actions: List<NotificationAction> = emptyList(),
    /**
     * A live status line rather than a message. From Android 14 the user can swipe one away even
     * though it is posted `ongoing` — on 13 it stays undismissible — and nothing re-posts it
     * afterwards, which would override a decision made with full information.
     */
    val ongoing: Boolean = false,
    val silent: Boolean = false,
    /**
     * Epoch-millis origin for a platform-rendered elapsed counter, or null for static [body] text.
     *
     * The system draws the ticking clock itself from a single post, and keeps counting through deep
     * sleep. Do not advance it by re-posting on a timer instead: that costs a main-thread binder call
     * per second (tens of thousands over a long session), gives each one a chance to throw, and still
     * freezes in deep sleep, because a coroutine `delay` is scheduled on uptime and uptime stops when
     * the CPU does. The origin is the DB row's `started_at`, the same instant the on-screen ticker
     * counts from, so the two agree rather than drifting by the check-in→service-start latency (see
     * [com.checkin.app.service.CheckInService.timerSpec]).
     */
    val chronometerBase: Long? = null,
    /**
     * Millis from the post until the platform removes the notification; a habit reminder's runs to
     * local midnight, after which it asks for a check-in on a day that is over. No notification sets a
     * delete intent, so a removal, by timeout or by hand, records nothing.
     */
    val timeoutAfterMs: Long? = null,
    /**
     * The `yyyy-MM-dd` a habit reminder rang on, carried by its responses and part of their intents'
     * identity, so an answer to an earlier day's ring is told apart and not recorded.
     */
    val responseDay: String? = null,
    /** The ring's step that day, carried by its responses, so an answer names its `nudges` row. */
    val responseStep: Int? = null,
    /** A `NotificationCompat.CATEGORY_*`, which Do Not Disturb's exceptions read; null sets none. */
    val category: String? = null,
)
