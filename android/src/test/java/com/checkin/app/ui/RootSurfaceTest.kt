package com.checkin.app.ui

import com.checkin.app.launch.PresenceCheckSignal.Reason
import com.checkin.app.launch.PresenceCheckSignal.Request
import com.checkin.app.ui.welcome.FirstRun.Step
import org.junit.Assert.assertEquals
import org.junit.Test

/** The order the full-screen surfaces outrank each other in, each case with everything below it asked for too. */
class RootSurfaceTest {

    private val gate = Request(Reason.CHECK_IN, habitId = "habit")
    private val picker = Request(Reason.CHECK_IN)

    private fun surface(
        step: Step = Step.NONE,
        resolvingTaps: Int = 0,
        request: Request = Request.NONE,
        widgetPageDue: Boolean = false,
        celebrating: Boolean = false,
    ) = rootSurface(step, resolvingTaps, request, widgetPageDue, celebrating)

    /** [step] with every lower surface asked for at once. */
    private fun outranking(step: Step) = surface(step = step, resolvingTaps = 1, request = gate, widgetPageDue = true)

    @Test
    fun `every first-run surface outranks a gate, a tap and the widget page`() {
        assertEquals(RootSurface.WELCOME, outranking(Step.WELCOME))
        assertEquals(RootSurface.BLANK, outranking(Step.PENDING))
        assertEquals(RootSurface.JOIN_ACCOUNT, outranking(Step.JOIN_ACCOUNT))
        assertEquals(RootSurface.NAME_HABIT, outranking(Step.NAME_HABIT))
    }

    @Test
    fun `a tap still resolving is blank over the picker, the gate, the widget page and the app`() {
        assertEquals(RootSurface.BLANK, surface(resolvingTaps = 1, request = picker))
        assertEquals(RootSurface.BLANK, surface(resolvingTaps = 2, request = gate, widgetPageDue = true))
        assertEquals(RootSurface.BLANK, surface(resolvingTaps = 1))
    }

    @Test
    fun `a check-in with no habit yet is the picker, and the gate once it has one`() {
        assertEquals(RootSurface.HABIT_PICKER, surface(request = picker, widgetPageDue = true))
        assertEquals(RootSurface.GATE, surface(request = gate, widgetPageDue = true))
    }

    @Test
    fun `every check-out reason is the gate, though it names no habit`() {
        Reason.entries.filter { it != Reason.NONE && it != Reason.CHECK_IN }.forEach { reason ->
            assertEquals(RootSurface.GATE, surface(request = Request(reason)))
        }
    }

    @Test
    fun `the gate still stands under a celebration`() {
        assertEquals(RootSurface.GATE, surface(request = gate, celebrating = true))
    }

    @Test
    fun `the widget page waits for the celebration to close`() {
        assertEquals(RootSurface.APP, surface(widgetPageDue = true, celebrating = true))
        assertEquals(RootSurface.WIDGET_PAGE, surface(widgetPageDue = true))
    }

    @Test
    fun `the app is what is left, the notification ask included`() {
        assertEquals(RootSurface.APP, surface())
        assertEquals(RootSurface.APP, surface(step = Step.ASK_NOTIFICATIONS))
    }
}
