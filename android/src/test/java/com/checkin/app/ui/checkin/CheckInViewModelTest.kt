package com.checkin.app.ui.checkin

import com.checkin.app.data.repository.HabitEdit
import com.checkin.app.notify.StringResolver
import com.checkin.app.platform.SettingsStore
import com.checkin.app.session.SessionActions
import com.checkin.app.session.SessionLifecycle
import com.checkin.app.testing.FakeCheckInSessionDao
import com.checkin.app.testing.FakeHabitDao
import com.checkin.app.testing.FakeNotifier
import com.checkin.app.testing.FakePostedNudges
import com.checkin.app.testing.FakeServiceController
import com.checkin.app.testing.FakeSessionAlarms
import com.checkin.app.testing.FakeSessionSync
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.MainDispatcherRule
import com.checkin.app.testing.SEED_HABIT_ID
import com.checkin.app.testing.testCheckInRepository
import com.checkin.app.testing.testHabitRepository
import com.checkin.app.testing.testSettings
import com.checkin.app.ui.checkin.CheckInViewModel
import com.checkin.app.ui.checkin.CheckOutSignal
import com.checkin.app.ui.checkin.raiseCheckOutCelebration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class CheckInViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private fun buildViewModel(
        dao: FakeCheckInSessionDao,
        service: FakeServiceController,
        time: FakeTimeSource,
        nudges: FakePostedNudges = FakePostedNudges(),
        alarms: FakeSessionAlarms = FakeSessionAlarms(),
        habitDao: FakeHabitDao = FakeHabitDao(),
        appState: SettingsStore = testSettings(),
        onRearm: () -> Unit = {},
    ): CheckInViewModel {
        val repo = testCheckInRepository(dao, time)
        val habits = testHabitRepository(habitDao, dao, time, settings = appState)
        // The real runner over fakes rather than a stand-in: the check-in writer owns the session's
        // alarm lifetime, and a stub would let the two drift without a test noticing.
        val reminder = SessionLifecycle(
            repository = repo,
            notifier = FakeNotifier(),
            strings = StringResolver { "copy-$it" },
            alarms = alarms,
            timeSource = time,
        )
        // The real SessionActions on the test dispatcher, so advanceUntilIdle drives its launches.
        val actions = SessionActions(
            repository = repo,
            serviceController = service,
            lifecycle = reminder,
            postedNudges = nudges,
            rearmHabitReminders = onRearm,
            scope = CoroutineScope(Dispatchers.Main),
            onCheckedOut = { raiseCheckOutCelebration(repo, habits, it, time.nowMillis()) },
            sync = FakeSessionSync(),
        )
        return CheckInViewModel(repo, habits, time, actions)
    }

    /**
     * Arming is the check-in writer's job (`SessionActions`), not the service's. `startTimer` can be
     * refused — a restricted standby bucket, an OEM that declines the foreground start — and a
     * session that lost its day-boundary close runs until the user notices, writing a multi-day
     * duration onto a row the app gives no way to edit.
     */
    @Test
    fun `check-in arms both session alarms even when the service start is refused`() = runTest {
        val dao = FakeCheckInSessionDao()
        val service = FakeServiceController().apply { startAllowed = false }
        val alarms = FakeSessionAlarms()
        val viewModel = buildViewModel(
            dao,
            service,
            FakeTimeSource(1000L, LocalDate.of(2026, 6, 15)),
            alarms = alarms,
        )

        backgroundScope.launch { viewModel.uiState.collect {} }
        viewModel.requestCheckIn()
        viewModel.onAuthSuccess()
        advanceUntilIdle()

        assertEquals(1, alarms.reminders.size)
        assertEquals(1, alarms.dayBoundaries.size)
    }

    /**
     * `ServiceController.stop()` is a caught no-op when the service has already been killed, so
     * leaving the cancel to it would strand both alarms over a closed session.
     */
    @Test
    fun `check-out cancels the session alarms itself`() = runTest {
        val dao = FakeCheckInSessionDao()
        val alarms = FakeSessionAlarms()
        val viewModel = buildViewModel(
            dao,
            FakeServiceController(),
            FakeTimeSource(1000L, LocalDate.of(2026, 6, 15)),
            alarms = alarms,
        )

        backgroundScope.launch { viewModel.uiState.collect {} }
        viewModel.requestCheckIn()
        viewModel.onAuthSuccess()
        advanceUntilIdle()
        viewModel.requestCheckOut()
        viewModel.onAuthSuccess()
        advanceUntilIdle()

        // Both instants cleared: check-in armed them, so only the check-out's cancel can have.
        assertEquals(0L, alarms.nextReminderAt)
        assertEquals(0L, alarms.dayBoundaryAt)
    }

    /**
     * The in-app button is one of two check-out writers, and it has to raise the celebration itself.
     * `MainActivity.onRootGatePassed` is the other; wiring only one leaves a check-out made from the
     * notification silently unacknowledged.
     */
    @Test
    fun `checking out from the screen raises the celebration`() = runTest {
        CheckOutSignal.clear()
        try {
            val dao = FakeCheckInSessionDao()
            val viewModel = buildViewModel(
                dao,
                FakeServiceController(),
                FakeTimeSource(0L, LocalDate.of(2026, 6, 15)),
            )

            backgroundScope.launch { viewModel.uiState.collect {} }
            viewModel.requestCheckIn()
            viewModel.onAuthSuccess()
            advanceUntilIdle()
            // Nothing to celebrate while the session is still open.
            assertNull(CheckOutSignal.completed.value)

            viewModel.requestCheckOut()
            viewModel.onAuthSuccess()
            advanceUntilIdle()

            assertNotNull(CheckOutSignal.completed.value)
            assertEquals(1, CheckOutSignal.completed.value?.daySessionCount)
        } finally {
            CheckOutSignal.clear()
        }
    }

    /**
     * The first check-in starts the record by being written, not by seeding anything beside it —
     * `hasEverTracked` reads the sessions table, so the inserted row is the whole of what marks
     * tracking as begun.
     */
    @Test
    fun `the first check-in inserts a session, starts the timer, and starts the record`() = runTest {
        val dao = FakeCheckInSessionDao()
        val service = FakeServiceController()
        val viewModel = buildViewModel(dao, service, FakeTimeSource(1000L, LocalDate.of(2026, 6, 15)))

        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.hasEverTracked)

        viewModel.requestCheckIn()
        viewModel.onAuthSuccess()
        advanceUntilIdle()

        assertEquals(1, dao.sessions.size)
        assertEquals(listOf(dao.sessions.single().id), service.started)
        assertTrue(viewModel.uiState.value.isRunning)
        assertTrue(viewModel.uiState.value.hasEverTracked)
    }

    /**
     * Every check-in retires the posted nudges, not just the one a notification tap opened. Nothing
     * the app posts is `autoCancel`, so a nudge left in the tray sends the user back through the
     * full presence gate only to reach a session that is already open. The re-arm is what holds every
     * other habit's re-rings on the commonest check-in route.
     */
    @Test
    fun `an in-app check-in retires any posted nudge and re-arms habit reminders`() = runTest {
        val dao = FakeCheckInSessionDao()
        val nudges = FakePostedNudges()
        var rearms = 0
        val viewModel = buildViewModel(
            dao,
            FakeServiceController(),
            FakeTimeSource(1000L, LocalDate.of(2026, 6, 15)),
            nudges,
            onRearm = { rearms++ },
        )

        backgroundScope.launch { viewModel.uiState.collect {} }
        viewModel.requestCheckIn()
        viewModel.onAuthSuccess()
        advanceUntilIdle()

        assertEquals(listOf(SEED_HABIT_ID), nudges.retired)
        assertEquals(1, rearms)
    }

    /** The button names the habit it writes to, and the check-in lands on that habit. */
    @Test
    fun `a check-in is filed under the selected habit and names it`() = runTest {
        val dao = FakeCheckInSessionDao()
        val habitDao = FakeHabitDao()
        val appState = testSettings()
        val time = FakeTimeSource(1000L, LocalDate.of(2026, 6, 15))
        val gym = testHabitRepository(habitDao, dao, time, settings = appState).create("Gym") as HabitEdit.Saved
        appState.setSelectedHabitId(gym.habit.id)
        val nudges = FakePostedNudges()
        val viewModel =
            buildViewModel(dao, FakeServiceController(), time, nudges, habitDao = habitDao, appState = appState)

        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        assertEquals("Gym", viewModel.uiState.value.habitName)

        viewModel.requestCheckIn()
        viewModel.onAuthSuccess()
        advanceUntilIdle()

        assertEquals(listOf(gym.habit.id), dao.sessions.map { it.habitId })
        assertEquals(listOf(gym.habit.id), nudges.retired)
    }

    /** One habit's day is not another's: switching shows the new habit's sessions alone. */
    @Test
    fun `switching habits shows only the new habit's sessions`() = runTest {
        val dao = FakeCheckInSessionDao()
        dao.seedCompleted("2026-06-15", startedAt = 100L, durationMs = 60_000L, habitId = SEED_HABIT_ID)
        val habitDao = FakeHabitDao()
        val appState = testSettings()
        val time = FakeTimeSource(1000L, LocalDate.of(2026, 6, 15))
        val writing = testHabitRepository(habitDao, dao, time, settings = appState).create("Writing") as HabitEdit.Saved
        val viewModel = buildViewModel(dao, FakeServiceController(), time, habitDao = habitDao, appState = appState)
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.todaySessions.size)

        appState.setSelectedHabitId(writing.habit.id)
        advanceUntilIdle()

        assertEquals(writing.habit.id, viewModel.uiState.value.habitId)
        assertTrue(viewModel.uiState.value.todaySessions.isEmpty())
        assertFalse(viewModel.uiState.value.hasEverTracked)
    }

    /**
     * The initial state cannot answer "has this user tracked before" — it is a DB read away. So it
     * must not answer it wrongly either: it stays `loading`, and the screen holds the gauge's slot
     * rather than rendering the first-run welcome at a user with months of history.
     */
    @Test
    fun `an existing user is never reported as a first run, only as not yet loaded`() = runTest {
        val dao = FakeCheckInSessionDao()
        dao.seedCompleted("2026-06-01", startedAt = 0L, durationMs = 3_600_000L)
        val viewModel = buildViewModel(dao, FakeServiceController(), FakeTimeSource(0L, LocalDate.of(2026, 6, 15)))

        assertTrue(viewModel.uiState.value.loading)

        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.loading)
        assertTrue(viewModel.uiState.value.hasEverTracked)
    }

    @Test
    fun `day rollover advances today's date key without a resume`() = runTest {
        val dao = FakeCheckInSessionDao()
        val service = FakeServiceController()
        val time = FakeTimeSource(1000L, LocalDate.of(2026, 6, 15))
        val viewModel = buildViewModel(dao, service, time)
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        assertEquals("2026-06-15", viewModel.uiState.value.todayDateKey)

        time.day.value = LocalDate.of(2026, 6, 16)
        advanceUntilIdle()

        assertEquals("2026-06-16", viewModel.uiState.value.todayDateKey)
    }

    @Test
    fun `a session open from a prior day keeps the screen running while today's list stays empty`() = runTest {
        val dao = FakeCheckInSessionDao()
        // Checked in yesterday, never checked out; the clock has since rolled to 06-15.
        val open = dao.seedOpen("2026-06-14", startedAt = 500L)
        val viewModel =
            buildViewModel(dao, FakeServiceController(), FakeTimeSource(1000L, LocalDate.of(2026, 6, 15)))
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        // isRunning follows the ticker (the prior-day open row), guarding a double check-in, while
        // today's list stays empty — the interval belongs wholly to the day it began on.
        val state = viewModel.uiState.value
        assertTrue(state.isRunning)
        assertEquals(open.startedAt, state.currentSessionStartTime)
        assertEquals("2026-06-15", state.todayDateKey)
        assertTrue(state.todaySessions.isEmpty())
    }

    @Test
    fun `check-out closes the session and stops the timer`() = runTest {
        val dao = FakeCheckInSessionDao()
        val service = FakeServiceController()
        val viewModel = buildViewModel(dao, service, FakeTimeSource(1000L, LocalDate.of(2026, 6, 15)))
        backgroundScope.launch { viewModel.uiState.collect {} }

        viewModel.requestCheckIn()
        viewModel.onAuthSuccess()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isRunning)

        viewModel.requestCheckOut()
        viewModel.onAuthSuccess()
        advanceUntilIdle()

        assertEquals(1, service.stopCount)
        assertFalse(viewModel.uiState.value.isRunning)
        assertNotNull(dao.sessions.first().stoppedAt)
    }

    /** Nothing to check in to, so no gate either: one open as the habit goes must not wait for the next. */
    @Test
    fun `archiving the last habit leaves nothing to check in to and drops an open gate`() = runTest {
        val dao = FakeCheckInSessionDao()
        val habitDao = FakeHabitDao()
        val time = FakeTimeSource(1000L, LocalDate.of(2026, 6, 15))
        val viewModel = buildViewModel(dao, FakeServiceController(), time, habitDao = habitDao)
        backgroundScope.launch { viewModel.uiState.collect {} }
        viewModel.requestCheckIn()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.showPresenceGate)

        habitDao.edit(SEED_HABIT_ID) { it.copy(archived = true) }
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.noActiveHabit)
        assertFalse(viewModel.uiState.value.showPresenceGate)
        viewModel.onAuthSuccess()
        advanceUntilIdle()
        assertNull(dao.open())

        habitDao.edit(SEED_HABIT_ID) { it.copy(archived = false) }
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.noActiveHabit)
        assertFalse(viewModel.uiState.value.showPresenceGate)
    }

    /** Another device can archive the habit whose session is open here; that session still checks out. */
    @Test
    fun `an open session of an archived habit can still be checked out of`() = runTest {
        val dao = FakeCheckInSessionDao()
        dao.seedOpen("2026-06-15")
        val habitDao = FakeHabitDao()
        habitDao.edit(SEED_HABIT_ID) { it.copy(archived = true) }
        val time = FakeTimeSource(1000L, LocalDate.of(2026, 6, 15))
        val viewModel = buildViewModel(dao, FakeServiceController(), time, habitDao = habitDao)
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isRunning)
        assertFalse(viewModel.uiState.value.noActiveHabit)

        viewModel.requestCheckOut()
        viewModel.onAuthSuccess()
        advanceUntilIdle()

        assertNull(dao.open())
        assertTrue(viewModel.uiState.value.noActiveHabit)
    }
}
