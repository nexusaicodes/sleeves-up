package com.checkin.app.ui.welcome

/**
 * Which one-time first-run step the app still owes the user, in the order it owes them, and what
 * ending the welcome settles.
 *
 * **The `when` order is the rule**, and it lives here rather than in the composition because a
 * Composable cannot be unit-tested on this suite. The welcome comes first so the introduction lands
 * before the permission dialog rather than behind it — the ordering is the reason the welcome
 * exists, and left to which branch is written first it would be a rule no test can see. Naming a
 * habit comes between the two, so neither a fresh install (the tour names nothing) nor one updated
 * onto habits ever reaches the app with a habit it cannot name. On iOS the same step is owed whenever no
 * habit is active, after the last one is archived; Android's app stays open then. Joining an account, begun
 * from the naming page's sign-in, outranks naming: the account's record arrives before anything else opens.
 */
object FirstRun {

    /**
     * The step still owed. [WELCOME], [JOIN_ACCOUNT] and [NAME_HABIT] render screens of their own;
     * [PENDING] renders a blank surface for the instant before the databases have answered.
     */
    enum class Step { WELCOME, PENDING, JOIN_ACCOUNT, NAME_HABIT, ASK_NOTIFICATIONS, NONE }

    /**
     * What the habit setup page does: [NAME_SEED] names the unnamed habit a fresh or migrated install
     * holds; [START_OVER] creates a habit, or restores an archived one, when none is active, and is iOS's
     * alone.
     */
    enum class Setup { NAME_SEED, START_OVER }

    /** How the welcome ended. */
    enum class Exit { FINISHED, SKIPPED }

    /**
     * [habitOwed] is null until the database has answered, and otherwise whether the setup page is owed:
     * any [setupKind] on iOS, an unnamed habit alone on Android. It is a fact about the record, read from
     * the habits table rather than from `prompt_prefs`, so an install that passed the tour on an earlier
     * build is still asked exactly once, and a restore that brings the prefs back without the record cannot
     * mark the question answered.
     *
     * [joiningAccount] is whether a sign-in begun from the naming page is still under way, read from
     * sync's own database (null until it answers; false in a build without sync). Once set, the join
     * stays owed across launches until the account's record has arrived or the user backs out
     * before the download.
     */
    fun step(seenWelcome: Boolean, habitOwed: Boolean?, askedNotifications: Boolean, joiningAccount: Boolean?): Step =
        when {
            // Ahead of the notifications test, so an install updated from a build without the welcome —
            // already carrying `notifications_asked` while `welcome_seen` defaults false — sees the
            // welcome once rather than never. Reading that flag as "an update, skip it" instead couples
            // the two: anything that came to set it earlier would disable the welcome for everyone,
            // with nothing failing.
            !seenWelcome -> Step.WELCOME
            joiningAccount == null -> Step.PENDING
            // Ahead of naming: the habit being named is the one the account's record replaces, and the
            // app opens only once that record is here.
            joiningAccount -> Step.JOIN_ACCOUNT
            // Never guessed: drawing the app and then replacing it with the naming step would flash a
            // Check In button with no habit to name, and guessing "named" would let the gate open first.
            habitOwed == null -> Step.PENDING
            // Ahead of the dialog for the welcome's reason, and of the app because the Check In button
            // names the habit. The tour names nothing, so every fresh install comes here next.
            habitOwed -> Step.NAME_HABIT
            !askedNotifications -> Step.ASK_NOTIFICATIONS
            else -> Step.NONE
        }

    /**
     * Which setup page the record owes, or null when it owes none. [unnamed] is whether an active
     * habit has no name; [activeCount] is how many habits are active. A record with an unnamed habit
     * always has one active, so the two never both hold.
     */
    fun setupKind(unnamed: Boolean, activeCount: Int): Setup? = when {
        unnamed -> Setup.NAME_SEED
        activeCount == 0 -> Setup.START_OVER
        else -> null
    }

    /**
     * Whether ending the welcome this way releases the launch-time notification request.
     *
     * Only a welcome read through does. The tour is what gives that dialog a reason, so a skip that
     * fired it anyway would raise it in one tap with nothing about the app said. A skip costs the
     * user no notifications: the presence gate still asks at the first check-in, beside the camera.
     */
    fun asksNotificationsAfter(exit: Exit): Boolean = exit == Exit.FINISHED

    /**
     * Whether the widget page is owed: once, after the first check-out the user makes on any habit,
     * when a shorter way in is worth something because they have just used the long one. A session
     * closed at the day boundary is no check-out of theirs and does not count. With a widget already
     * placed there is nothing to tell. The tour does not carry the page, so a fresh install meets it
     * only here, and the callers ask only once the first-run steps are done.
     */
    fun widgetPageOwed(seenWidgetPage: Boolean, checkedOut: Boolean, widgetPlaced: Boolean) =
        !seenWidgetPage && !widgetPlaced && checkedOut
}
