package com.checkin.app.launch

import com.checkin.app.data.local.CheckInSessionDao
import com.checkin.app.data.local.SessionJoin
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.data.repository.HabitEdit
import com.checkin.app.launch.TapNotices
import com.checkin.app.launch.TapResolver
import com.checkin.app.testing.FakeCheckInSessionDao
import com.checkin.app.testing.FakeHabitDao
import com.checkin.app.testing.FakeNudgeResponses
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.SEED_HABIT_ID
import com.checkin.app.testing.open
import com.checkin.app.testing.testCheckInRepository
import com.checkin.app.testing.testHabitRepository
import com.checkin.app.testing.testSettings
import com.checkin.app.ui.presence.PresenceCheckSignal
import com.checkin.app.ui.presence.PresenceCheckSignal.Reason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.coroutines.EmptyCoroutineContext

/**
 * What a tap from outside the app does to the rows and the signal, in order. [TapRouting][com.checkin.app.launch.TapRouting]
 * is tested alone in `TapRoutingTest`; this pins what is done with its answer: the reads before the
 * reminder's snooze, the select before the raise, and that a failure raises and writes nothing.
 *
 * The signal is process-global, so every test clears it afterwards.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TapResolverTest {

    private val day = LocalDate.of(2026, 6, 15)
    private val time = FakeTimeSource(5_000L, day)
    private val sessionDao = FakeCheckInSessionDao()
    private val habitDao = FakeHabitDao()
    private val appState = testSettings()
    private var uuids = 0
    private val habits = testHabitRepository(habitDao, sessionDao, time, settings = appState) { "uuid-${++uuids}" }
    private val sessions = testCheckInRepository(sessionDao, time)
    private val responses = FakeNudgeResponses()
    private val notices = RecordingNotices()

    @After
    fun tearDown() {
        PresenceCheckSignal.clear()
        PresenceCheckSignal.resolvingTaps.value = 0
    }

    private fun resolver(scope: CoroutineScope, sessions: CheckInRepository = this.sessions) =
        TapResolver(habits, sessions, responses, time, scope, notices, EmptyCoroutineContext)

    private suspend fun create(name: String) = (habits.create(name) as HabitEdit.Saved).habit

    @Test
    fun `a nudge tap snoozes the reminder, selects its habit and raises its gate`() = runTest {
        val gym = create("Gym")

        resolver(this).nudgeTapped(gym.id)
        advanceUntilIdle()

        assertEquals(listOf(gym.id), responses.tapped)
        assertEquals(gym.id, appState.selectedHabitId())
        assertEquals(PresenceCheckSignal.Request(Reason.CHECK_IN, gym.id), PresenceCheckSignal.request.value)
    }

    @Test
    fun `a nudge whose habit no longer exists does nothing`() = runTest {
        resolver(this).nudgeTapped("orphaned-uuid")
        advanceUntilIdle()

        assertTrue(responses.tapped.isEmpty())
        assertEquals(Reason.NONE, PresenceCheckSignal.request.value.reason)
        assertTrue(notices.events.isEmpty())
    }

    @Test
    fun `a nudge for one habit while another runs says so and opens no gate`() = runTest {
        val gym = create("Gym")
        sessions.open(SEED_HABIT_ID)

        resolver(this).nudgeTapped(gym.id)
        advanceUntilIdle()

        // The reminder has still served its purpose, so the tap is recorded as a snooze and retires it.
        assertEquals(listOf(gym.id), responses.tapped)
        assertEquals(listOf("running:Seed"), notices.events)
        assertEquals(Reason.NONE, PresenceCheckSignal.request.value.reason)
    }

    @Test
    fun `a failed read leaves the nudge posted and raises nothing`() = runTest {
        val failing = testCheckInRepository(ThrowingActiveSessionDao(sessionDao), time)

        resolver(this, sessions = failing).nudgeTapped(SEED_HABIT_ID)
        advanceUntilIdle()

        assertTrue(responses.tapped.isEmpty())
        assertEquals(listOf("not-resolved"), notices.events)
        assertEquals(Reason.NONE, PresenceCheckSignal.request.value.reason)
        assertEquals(0, PresenceCheckSignal.resolvingTaps.value)
    }

    @Test
    fun `the root is held from the moment of the tap until it resolves`() = runTest {
        resolver(this).widgetTapped()

        assertEquals(1, PresenceCheckSignal.resolvingTaps.value)
        advanceUntilIdle()
        assertEquals(0, PresenceCheckSignal.resolvingTaps.value)
    }

    @Test
    fun `the widget opens the only habit's gate, the picker for several, and check-out over an open session`() =
        runTest {
            resolver(this).widgetTapped()
            advanceUntilIdle()
            assertEquals(PresenceCheckSignal.Request(Reason.CHECK_IN, SEED_HABIT_ID), PresenceCheckSignal.request.value)

            PresenceCheckSignal.clear()
            create("Gym")
            resolver(this).widgetTapped()
            advanceUntilIdle()
            assertTrue(PresenceCheckSignal.request.value.choosingHabit)

            PresenceCheckSignal.clear()
            sessions.open(SEED_HABIT_ID)
            resolver(this).widgetTapped()
            advanceUntilIdle()
            assertEquals(Reason.CHECK_OUT_FROM_WIDGET, PresenceCheckSignal.request.value.reason)
        }

    @Test
    fun `a pick replaces the picker with that habit's gate`() = runTest {
        val gym = create("Gym")
        PresenceCheckSignal.choose(time.nowMillis())

        resolver(this).habitPicked(gym.id)
        advanceUntilIdle()

        assertEquals(PresenceCheckSignal.Request(Reason.CHECK_IN, gym.id), PresenceCheckSignal.request.value)
        assertEquals(gym.id, appState.selectedHabitId())
    }

    @Test
    fun `a second pick while the first resolves is ignored`() = runTest {
        val gym = create("Gym")
        val resolver = resolver(this)

        resolver.habitPicked(gym.id)
        resolver.habitPicked(SEED_HABIT_ID)
        advanceUntilIdle()

        assertEquals(PresenceCheckSignal.Request(Reason.CHECK_IN, gym.id), PresenceCheckSignal.request.value)
    }

    @Test
    fun `a check-in whose habit cannot be selected reports it and raises nothing`() = runTest {
        // Routing reads "nothing open", then a session opens before the select lands.
        val racing = object : CheckInSessionDao by sessionDao {
            var reads = 0
            override suspend fun open(): SessionJoin? = if (reads++ == 0) null else sessionDao.open()
        }
        val gym = create("Gym")
        val racingHabits = testHabitRepository(habitDao, racing, time, settings = appState) { "uuid-${++uuids}" }
        sessions.open(SEED_HABIT_ID)

        TapResolver(
            racingHabits,
            testCheckInRepository(racing, time),
            responses,
            time,
            this,
            notices,
            EmptyCoroutineContext,
        )
            .nudgeTapped(gym.id)
        advanceUntilIdle()

        assertEquals(listOf("not-resolved"), notices.events)
        assertEquals(Reason.NONE, PresenceCheckSignal.request.value.reason)
        assertEquals(SEED_HABIT_ID, appState.selectedHabitId())
    }

    private class RecordingNotices : TapNotices {
        val events = mutableListOf<String>()
        override fun runningElsewhere(runningName: String?) {
            events += "running:$runningName"
        }
        override fun notResolved() {
            events += "not-resolved"
        }
    }

    private class ThrowingActiveSessionDao(delegate: CheckInSessionDao) : CheckInSessionDao by delegate {
        override suspend fun open(): SessionJoin? = error("database closed")
    }
}
