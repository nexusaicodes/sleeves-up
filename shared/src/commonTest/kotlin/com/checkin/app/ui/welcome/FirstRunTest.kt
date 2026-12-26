package com.checkin.app.ui.welcome

import com.checkin.app.ui.welcome.FirstRun
import com.checkin.app.ui.welcome.FirstRun.Step
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The order is the feature, and the defect it fixes is a system permission dialog arriving as the
 * first thing a fresh install puts on screen, asking for notifications from an app nothing has yet
 * described. A rule left as "the welcome branch happens to be written above the one holding the
 * permission composable" is a rule no test can see and any edit can undo, so it is stated here.
 */
class FirstRunTest {

    @Test
    fun `a fresh install is owed the welcome before anything else`() {
        assertEquals(
            Step.WELCOME,
            FirstRun.step(
                seenWelcome = false,
                habitOwed = true,
                askedNotifications = false,
                joiningAccount = false,
            ),
        )
    }

    @Test
    fun `the welcome hands off to the notification request`() {
        assertEquals(
            Step.ASK_NOTIFICATIONS,
            FirstRun.step(
                seenWelcome = true,
                habitOwed = false,
                askedNotifications = false,
                joiningAccount = false,
            ),
        )
    }

    @Test
    fun `nothing is owed once both have been done`() {
        assertEquals(
            Step.NONE,
            FirstRun.step(
                seenWelcome = true,
                habitOwed = false,
                askedNotifications = true,
                joiningAccount = false,
            ),
        )
    }

    /**
     * The naming step outranks the dialog, and the app, because the Check In button names the habit.
     * Its reachable case is an install updated onto habits: the tour long since seen, notifications
     * long since asked, and the record it carried still unnamed.
     */
    @Test
    fun `an unnamed habit is named before the notification request and the app`() {
        assertEquals(
            Step.NAME_HABIT,
            FirstRun.step(
                seenWelcome = true,
                habitOwed = true,
                askedNotifications = false,
                joiningAccount = false,
            ),
        )
        assertEquals(
            Step.NAME_HABIT,
            FirstRun.step(seenWelcome = true, habitOwed = true, askedNotifications = true, joiningAccount = false),
        )
    }

    /** The welcome still comes first: it is where a fresh install names its habit to begin with. */
    @Test
    fun `the welcome outranks naming`() {
        assertEquals(
            Step.WELCOME,
            FirstRun.step(
                seenWelcome = false,
                habitOwed = true,
                askedNotifications = true,
                joiningAccount = false,
            ),
        )
    }

    /** Never guessed before the habits table answers, in either direction. */
    @Test
    fun `an unanswered naming question holds everything after the welcome`() {
        assertEquals(
            Step.PENDING,
            FirstRun.step(
                seenWelcome = true,
                habitOwed = null,
                askedNotifications = false,
                joiningAccount = false,
            ),
        )
        assertEquals(
            Step.PENDING,
            FirstRun.step(seenWelcome = true, habitOwed = null, askedNotifications = true, joiningAccount = false),
        )
    }

    /** A sign-in begun from the naming page holds the app, and naming, until the record arrives. */
    @Test
    fun `joining an account outranks naming and the app`() {
        assertEquals(
            Step.JOIN_ACCOUNT,
            FirstRun.step(seenWelcome = true, habitOwed = true, askedNotifications = false, joiningAccount = true),
        )
        assertEquals(
            Step.JOIN_ACCOUNT,
            FirstRun.step(seenWelcome = true, habitOwed = false, askedNotifications = true, joiningAccount = true),
        )
    }

    /** Before sync's database answers, nothing is drawn: not naming, and not the app. */
    @Test
    fun `an unanswered join question holds everything after the welcome`() {
        assertEquals(
            Step.PENDING,
            FirstRun.step(seenWelcome = true, habitOwed = true, askedNotifications = true, joiningAccount = null),
        )
    }

    /** An account with no record yet leaves the habit unnamed, so naming is still owed after the join. */
    @Test
    fun `naming is still owed after a join that brought no names`() {
        assertEquals(
            Step.NAME_HABIT,
            FirstRun.step(
                seenWelcome = true,
                habitOwed = true,
                askedNotifications = false,
                joiningAccount = false,
            ),
        )
    }

    @Test
    fun `the welcome outranks joining`() {
        assertEquals(
            Step.WELCOME,
            FirstRun.step(
                seenWelcome = false,
                habitOwed = true,
                askedNotifications = false,
                joiningAccount = true,
            ),
        )
    }

    /**
     * The fourth cell, reachable only by updating onto this build: `notifications_asked` is already
     * true there while `welcome_seen` defaults false. Reading that as "an update, so skip it" would
     * couple the two flags, and anything that later set `notifications_asked` earlier would silently
     * disable the welcome for everyone.
     */
    @Test
    fun `an install updated onto this build still sees the welcome`() {
        assertEquals(
            Step.WELCOME,
            FirstRun.step(
                seenWelcome = false,
                habitOwed = false,
                askedNotifications = true,
                joiningAccount = false,
            ),
        )
    }

    /** Walked rather than asserted cell by cell: what must hold is that it only ever moves forward. */
    @Test
    fun `the sequence never returns to the welcome`() {
        var seenWelcome = false
        var needsName = true
        var askedNotifications = false
        val walked = mutableListOf<Step>()

        repeat(4) {
            val step = FirstRun.step(seenWelcome, needsName, askedNotifications, joiningAccount = false)
            walked += step
            when (step) {
                Step.WELCOME -> seenWelcome = true
                Step.NAME_HABIT -> needsName = false
                Step.ASK_NOTIFICATIONS -> askedNotifications = true
                Step.PENDING, Step.JOIN_ACCOUNT, Step.NONE -> Unit
            }
        }

        assertEquals(listOf(Step.WELCOME, Step.NAME_HABIT, Step.ASK_NOTIFICATIONS, Step.NONE), walked)
        assertEquals(Step.NONE, FirstRun.step(seenWelcome, needsName, askedNotifications, joiningAccount = false))
    }

    /**
     * The last page is what gives the permission dialog a reason, so a skip must not release it —
     * one tap on page 1 would otherwise reproduce the defect in full, dialog first and nothing said.
     */
    @Test
    fun `a skipped welcome does not release the notification request`() {
        assertFalse(FirstRun.asksNotificationsAfter(FirstRun.Exit.SKIPPED))
    }

    @Test
    fun `a welcome read through releases the notification request`() {
        assertTrue(FirstRun.asksNotificationsAfter(FirstRun.Exit.FINISHED))
    }

    @Test
    fun `the widget page waits for the first check-out`() {
        assertFalse(FirstRun.widgetPageOwed(seenWidgetPage = false, checkedOut = false, widgetPlaced = false))
        assertTrue(FirstRun.widgetPageOwed(seenWidgetPage = false, checkedOut = true, widgetPlaced = false))
    }

    @Test
    fun `the widget page is shown once and not to whoever has a widget placed`() {
        assertFalse(FirstRun.widgetPageOwed(seenWidgetPage = true, checkedOut = true, widgetPlaced = false))
        assertFalse(FirstRun.widgetPageOwed(seenWidgetPage = false, checkedOut = true, widgetPlaced = true))
    }

    @Test
    fun `an unnamed habit owes the naming page`() {
        assertEquals(FirstRun.Setup.NAME_SEED, FirstRun.setupKind(unnamed = true, activeCount = 1))
    }

    @Test
    fun `no active habit owes the setup page to start over`() {
        assertEquals(FirstRun.Setup.START_OVER, FirstRun.setupKind(unnamed = false, activeCount = 0))
    }

    @Test
    fun `named active habits owe no setup page`() {
        assertNull(FirstRun.setupKind(unnamed = false, activeCount = 2))
    }

    /** Starting over is the naming step: ahead of the dialog, behind the welcome and an account join. */
    @Test
    fun `starting over ranks where naming does`() {
        val owed = FirstRun.setupKind(unnamed = false, activeCount = 0) != null
        assertEquals(Step.NAME_HABIT, FirstRun.step(true, owed, askedNotifications = false, joiningAccount = false))
        assertEquals(Step.WELCOME, FirstRun.step(false, owed, askedNotifications = false, joiningAccount = false))
        assertEquals(Step.JOIN_ACCOUNT, FirstRun.step(true, owed, askedNotifications = false, joiningAccount = true))
    }
}
