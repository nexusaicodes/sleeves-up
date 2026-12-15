package com.checkin.app.notify.nudge

import com.checkin.app.data.local.Habit
import com.checkin.app.notify.nudge.GuardedNudges
import com.checkin.app.notify.nudge.NudgeSchedule
import com.checkin.app.testing.FakeNudgeAlarms
import com.checkin.app.testing.FakeReminderSettings
import com.checkin.app.testing.FakeTimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Every entry point runs on the application scope, which has no exception handler: a throw kills the
 * process, and a failure that arms nothing ends the checkpoint alarm's chain for good.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GuardedNudgesTest {

    private val time = FakeTimeSource(1_000L, LocalDate.of(2026, 6, 15))
    private val settings = FakeReminderSettings()
    private val fallbackAt = NudgeSchedule.fallbackAfter(1_000L, TimeZone.UTC, settings.earliestMinute())

    private fun coordinator(
        alarms: FakeNudgeAlarms,
        scope: CoroutineScope,
        runOnce: suspend () -> Unit = {},
        rearm: suspend () -> Unit = {},
        recordResponse: suspend (String, NudgeResponse, String?) -> Unit = { _, _, _ -> },
        retireNow: (Long) -> Unit = {},
        firstRunPending: Boolean = false,
    ) = GuardedNudges(
        runOnce = runOnce,
        rearm = rearm,
        recordResponse = recordResponse,
        retireNow = retireNow,
        alarms = alarms,
        reminderSettings = settings,
        timeSource = time,
        scope = scope,
        firstRunPending = { firstRunPending },
    )

    private val gym = Habit(id = 2L, uuid = "gym-uuid", name = "Gym", createdAt = 0L, channelId = "c2")

    @Test
    fun `a pass that reaches the dispatcher arms nothing of its own`() = runTest(UnconfinedTestDispatcher()) {
        val alarms = FakeNudgeAlarms()
        var passes = 0

        coordinator(alarms, backgroundScope, runOnce = { passes++ }).runPass()

        assertEquals(1, passes)
        assertTrue(alarms.armed.isEmpty())
    }

    @Test
    fun `a dispatcher that cannot be built arms the fallback band`() = runTest(UnconfinedTestDispatcher()) {
        val alarms = FakeNudgeAlarms()

        coordinator(alarms, backgroundScope, runOnce = { error("database will not open") }).runPass()

        assertEquals(listOf(fallbackAt), alarms.armed)
    }

    @Test
    fun `a failed re-arm arms the fallback band too`() = runTest(UnconfinedTestDispatcher()) {
        val alarms = FakeNudgeAlarms()

        coordinator(alarms, backgroundScope, rearm = { error("database will not open") }).rearmNow()

        assertEquals(listOf(fallbackAt), alarms.armed)
    }

    @Test
    fun `a fallback that cannot be armed throws nothing`() = runTest(UnconfinedTestDispatcher()) {
        val alarms = FakeNudgeAlarms(throwOnArm = true)

        coordinator(alarms, backgroundScope, runOnce = { error("database will not open") }).runPass()

        assertEquals(listOf(fallbackAt), alarms.armed)
    }

    @Test(expected = CancellationException::class)
    fun `cancellation is not mistaken for a failure`() = runTest(UnconfinedTestDispatcher()) {
        val alarms = FakeNudgeAlarms()

        coordinator(alarms, backgroundScope, runOnce = { throw CancellationException("stopped") }).runPass()
    }

    @Test
    fun `the launched re-arm runs on the given scope and stays inside it`() = runTest(UnconfinedTestDispatcher()) {
        val alarms = FakeNudgeAlarms()

        coordinator(alarms, backgroundScope, rearm = { error("database will not open") }).launchRearm()

        assertEquals(listOf(fallbackAt), alarms.armed)
    }

    @Test
    fun `before first run ends no pass runs and nothing is armed`() = runTest(UnconfinedTestDispatcher()) {
        val alarms = FakeNudgeAlarms()
        var calls = 0
        val pending = coordinator(
            alarms,
            backgroundScope,
            runOnce = { calls++ },
            rearm = { calls++ },
            firstRunPending = true,
        )

        pending.runPass()
        pending.rearmNow()
        pending.launchRearm()
        pending.armFallback()

        assertEquals(0, calls)
        assertTrue(alarms.armed.isEmpty())
    }

    @Test
    fun `the gate is read at each call, so first run's end lets the next re-arm through`() =
        runTest(UnconfinedTestDispatcher()) {
            val alarms = FakeNudgeAlarms()
            var pending = true
            var rearms = 0
            val coordinator = GuardedNudges(
                runOnce = {},
                rearm = { rearms++ },
                recordResponse = { _, _, _ -> },
                retireNow = {},
                alarms = alarms,
                reminderSettings = settings,
                timeSource = time,
                scope = backgroundScope,
                firstRunPending = { pending },
            )

            coordinator.rearmNow()
            pending = false
            coordinator.rearmNow()

            assertEquals(1, rearms)
        }

    private fun withCatchUp(order: MutableList<String>, catchUp: suspend () -> Unit, scope: CoroutineScope) =
        GuardedNudges(
            runOnce = { order += "pass" },
            rearm = {},
            recordResponse = { _, _, _ -> },
            retireNow = {},
            alarms = FakeNudgeAlarms(),
            reminderSettings = settings,
            timeSource = time,
            scope = scope,
            firstRunPending = { false },
            catchUp = catchUp,
        )

    @Test
    fun `a pass catches up before it decides`() = runTest(UnconfinedTestDispatcher()) {
        val order = mutableListOf<String>()

        withCatchUp(order, { order += "catch up" }, backgroundScope).runPass()

        assertEquals(listOf("catch up", "pass"), order)
    }

    @Test
    fun `a catch-up that throws still lets the pass run`() = runTest(UnconfinedTestDispatcher()) {
        val order = mutableListOf<String>()

        withCatchUp(order, { error("unreachable") }, backgroundScope).runPass()

        assertEquals(listOf("pass"), order)
    }

    /**
     * The deferred recorder is named apart from the member that calls it; were they one name, the
     * member would call itself until the stack ran out, which `guarded` does not catch.
     */
    @Test
    fun `respond calls the injected recorder exactly once`() = runTest(UnconfinedTestDispatcher()) {
        val calls = mutableListOf<Triple<String, NudgeResponse, String?>>()

        coordinator(FakeNudgeAlarms(), backgroundScope, recordResponse = { u, r, d -> calls += Triple(u, r, d) })
            .respond("gym-uuid", NudgeResponse.SKIP, "2026-06-15")

        assertEquals(listOf(Triple("gym-uuid", NudgeResponse.SKIP, "2026-06-15")), calls)
    }

    /** A tap is about today, so it carries no day; the retire comes first, so the reminder is gone before the gate. */
    @Test
    fun `tapped retires at once and records a snooze`() = runTest(UnconfinedTestDispatcher()) {
        val events = mutableListOf<String>()

        coordinator(
            FakeNudgeAlarms(),
            backgroundScope,
            recordResponse = { u, r, d -> events += "record:$u:${r.key}:$d" },
            retireNow = { events += "retire:$it" },
        ).tapped(gym)

        assertEquals(listOf("retire:2", "record:gym-uuid:snooze:null"), events)
    }

    @Test
    fun `a response that cannot be recorded throws nothing, still retires and leaves the alarm alone`() =
        runTest(UnconfinedTestDispatcher()) {
            val alarms = FakeNudgeAlarms()
            val retired = mutableListOf<Long>()

            coordinator(
                alarms,
                backgroundScope,
                recordResponse = { _, _, _ -> error("disk full") },
                retireNow = { retired += it },
            ).tapped(gym)

            assertEquals(listOf(2L), retired)
            // The alarm already armed was derived from a good read; the fallback would know less.
            assertTrue(alarms.armed.isEmpty())
        }

    @Test(expected = CancellationException::class)
    fun `cancellation propagates from a response`() = runTest(UnconfinedTestDispatcher()) {
        coordinator(FakeNudgeAlarms(), backgroundScope, recordResponse = { _, _, _ ->
            throw CancellationException("stopped")
        })
            .respond("gym-uuid", NudgeResponse.SNOOZE, null)
    }

    @Test
    fun `nothing responds while first run is pending`() = runTest(UnconfinedTestDispatcher()) {
        val alarms = FakeNudgeAlarms()
        var records = 0
        val pending = coordinator(
            alarms,
            backgroundScope,
            recordResponse = { _, _, _ -> records++ },
            firstRunPending = true,
        )

        pending.respond("gym-uuid", NudgeResponse.SNOOZE, null)
        pending.tapped(gym)

        assertEquals(0, records)
        assertTrue(alarms.armed.isEmpty())
    }
}
