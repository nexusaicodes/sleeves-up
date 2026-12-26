package com.checkin.app.ui.habits

import com.checkin.app.data.ArchiveResult
import com.checkin.app.data.NameProblem
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.local.Habit
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.data.repository.HabitEdit
import com.checkin.app.data.repository.HabitRepository
import com.checkin.app.testing.FakeAppStateDao
import com.checkin.app.testing.FakeCheckInSessionDao
import com.checkin.app.testing.FakeHabitDao
import com.checkin.app.testing.FakeReminderSettings
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.MainDispatcherRule
import com.checkin.app.testing.open
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

/** The habit screens' writes: what each stores, what it reports back, and when it reports it. */
@OptIn(ExperimentalCoroutinesApi::class)
class HabitsViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val time = FakeTimeSource(5_000L, LocalDate.of(2026, 6, 15))
    private val sessionDao = FakeCheckInSessionDao()
    private val habitDao = FakeHabitDao()
    private val appState = FakeAppStateDao()
    private var uuids = 0
    private val habits = HabitRepository(habitDao, appState, sessionDao, time) { "uuid-${++uuids}" }
    private val sessions = CheckInRepository(sessionDao, time)
    private val reminders = FakeReminderSettings()
    private var rearms = 0

    private fun viewModel() = HabitsViewModel(habits, sessions, reminders) { rearms++ }

    @Test
    fun `a new habit stores its time, re-arms, reports success and is not selected`() = runTest {
        var result: HabitSaveProblem? = HabitSaveProblem.Name(NameProblem.BLANK)

        viewModel().save(habitId = null, name = "Gym", minute = 7 * 60, snoozeMinutes = 10) { result = it.problem }
        advanceUntilIdle()

        val gym = habitDao.activeHabits().single { it.name == "Gym" }
        assertNull(result)
        assertEquals(7 * 60, reminders.reminderMinute(gym.uuid))
        assertEquals(1, rearms)
        assertEquals(Habit.SEED_ID, appState.selected.value)
    }

    @Test
    fun `a save reports the habit it stored whether new or renamed`() = runTest {
        val results = mutableListOf<HabitSaveResult>()
        val viewModel = viewModel()

        viewModel.save(habitId = null, name = "Gym", minute = 7 * 60, snoozeMinutes = 10) { results += it }
        advanceUntilIdle()
        val gym = habitDao.activeHabits().single { it.name == "Gym" }
        viewModel.save(habitId = Habit.SEED_ID, name = "Seed", minute = 8 * 60, snoozeMinutes = 10) { results += it }
        advanceUntilIdle()

        assertEquals(listOf(HabitSaveResult.Saved(gym.id), HabitSaveResult.Saved(Habit.SEED_ID)), results)
        assertEquals(Habit.SEED_ID, appState.selected.value)
    }

    @Test
    fun `a name the write refuses is reported and nothing is stored`() = runTest {
        habits.create("Gym")
        var result: HabitSaveProblem? = null

        viewModel().save(habitId = null, name = "gym", minute = 7 * 60, snoozeMinutes = 10) { result = it.problem }
        advanceUntilIdle()

        assertEquals(HabitSaveProblem.Name(NameProblem.DUPLICATE), result)
        assertEquals(2, habitDao.activeHabits().size)
        assertEquals(0, rearms)
    }

    @Test
    fun `renaming a habit that is gone reports a failed save and nothing wrong with the name`() = runTest {
        var called = false
        var result: HabitSaveResult? = null
        val viewModel = viewModel()
        val events = mutableListOf<HabitsEvent>()
        // Unconfined, so each event lands as it is sent: advanceUntilIdle does not wait on background work.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.collect { events += it } }

        viewModel.save(habitId = 999L, name = "Gym", minute = 7 * 60, snoozeMinutes = 10) {
            called = true
            result = it
        }
        advanceUntilIdle()

        assertTrue(called)
        assertEquals(HabitSaveResult.Missing, result)
        assertNull(result?.problem)
        assertEquals(listOf<HabitsEvent>(HabitsEvent.SaveFailed), events)
        assertEquals(0, rearms)
    }

    @Test
    fun `an unchanged time and snooze length re-arm nothing`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.uuid, 8 * 60)
        reminders.setSnoozeMinutes(gym.uuid, 20)

        viewModel().save(habitId = gym.id, name = "Gym club", minute = 8 * 60, snoozeMinutes = 20)
        advanceUntilIdle()

        assertEquals("Gym club", habitDao.byId(gym.id)?.name)
        assertEquals(0, rearms)
    }

    @Test
    fun `selecting calls back only once the selection is stored`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        var selectedWhenCalled: Long? = null

        viewModel().select(gym.id) { selectedWhenCalled = appState.selected.value }
        advanceUntilIdle()

        assertEquals(gym.id, selectedWhenCalled)
    }

    @Test
    fun `archiving reports what happened, including each refusal`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        val viewModel = viewModel()
        val events = mutableListOf<HabitsEvent>()
        // Unconfined, so each event lands as it is sent: advanceUntilIdle does not wait on background work.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.collect { events += it } }

        sessions.open(gym.id)
        viewModel.archive(gym)
        advanceUntilIdle()
        sessions.checkOutAt(sessionDao.getActiveSession()!!.id, 6_000L, ClosedBy.IN_APP)
        viewModel.archive(gym)
        advanceUntilIdle()
        viewModel.archive(habitDao.byId(Habit.SEED_ID)!!)
        advanceUntilIdle()

        assertEquals(
            listOf(
                HabitsEvent.ArchiveRefused(ArchiveResult.RUNNING, "Gym"),
                HabitsEvent.Archived("Gym"),
                HabitsEvent.Archived("Seed"),
            ),
            events,
        )
    }

    @Test
    fun `the state says which habits the editor may archive and why the others may not`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }

        sessions.open(gym.id)
        advanceUntilIdle()
        val running = viewModel.uiState.first { !it.loading && it.running != null }
        assertEquals(ArchiveResult.RUNNING, running.archiveRefusal(gym.id))
        assertNull(running.archiveRefusal(Habit.SEED_ID))

        sessions.checkOutAt(sessionDao.getActiveSession()!!.id, 6_000L, ClosedBy.IN_APP)
        habits.archive(gym.id)
        advanceUntilIdle()
        val alone = viewModel.uiState.first { it.running == null && it.active.size == 1 }
        assertNull(alone.archiveRefusal(Habit.SEED_ID))
    }

    /** First run ranks off this state, so with nothing active it must still finish loading. */
    @Test
    fun `with no habit active the state loads with no selection`() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }

        habits.archive(Habit.SEED_ID)
        advanceUntilIdle()

        val empty = viewModel.uiState.first { !it.loading && it.active.isEmpty() }
        assertNull(empty.selected)
        assertNull(empty.needingName)
        assertEquals(listOf(Habit.SEED_ID), empty.archived.map { it.id })
    }

    @Test
    fun `restoring a habit whose name is taken again is refused`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        habits.archive(gym.id)
        habits.create("Gym")
        val viewModel = viewModel()
        val events = mutableListOf<HabitsEvent>()
        // Unconfined, so each event lands as it is sent: advanceUntilIdle does not wait on background work.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.collect { events += it } }

        viewModel.restore(habitDao.byId(gym.id)!!)
        advanceUntilIdle()

        assertEquals(listOf<HabitsEvent>(HabitsEvent.RestoreRefused("Gym")), events)
        assertTrue(habitDao.byId(gym.id)!!.archived)
    }

    @Test
    fun `the state names the running habit and every active habit with its time and snooze length`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.uuid, 6 * 60)
        reminders.setSnoozeMinutes(gym.uuid, 30)
        sessions.open(gym.id)
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val state = viewModel.uiState.first { !it.loading }
        assertEquals(gym.id, state.running?.id)
        assertEquals(
            listOf(
                HabitEntry(habitDao.byId(Habit.SEED_ID)!!, 10 * 60, 10),
                HabitEntry(gym, 6 * 60, 30),
            ),
            state.active,
        )
    }

    @Test
    fun `a new habit stores its snooze length`() = runTest {
        viewModel().save(habitId = null, name = "Gym", minute = 7 * 60, snoozeMinutes = 45)
        advanceUntilIdle()

        val gym = habitDao.activeHabits().single { it.name == "Gym" }
        assertEquals(45, reminders.snoozeMinutes(gym.uuid))
        assertEquals(1, rearms)
    }

    @Test
    fun `a changed snooze length re-arms once`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.uuid, 8 * 60)

        viewModel().save(habitId = gym.id, name = "Gym", minute = 8 * 60, snoozeMinutes = 15)
        advanceUntilIdle()

        assertEquals(15, reminders.snoozeMinutes(gym.uuid))
        assertEquals(1, rearms)
    }

    @Test
    fun `a changed time and snooze length re-arm once not twice`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.uuid, 8 * 60)

        viewModel().save(habitId = gym.id, name = "Gym", minute = 9 * 60, snoozeMinutes = 30)
        advanceUntilIdle()

        assertEquals(9 * 60, reminders.reminderMinute(gym.uuid))
        assertEquals(30, reminders.snoozeMinutes(gym.uuid))
        assertEquals(1, rearms)
    }

    /** The seed habit holds the default 10:00, which neither a new habit nor a rename may take. */
    @Test
    fun `a time another active habit holds is refused at the write and nothing is stored`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.uuid, 8 * 60)
        val seed = habitDao.byId(Habit.SEED_ID)!!
        val results = mutableListOf<HabitSaveProblem?>()
        val viewModel = viewModel()

        viewModel.save(habitId = null, name = "Run", minute = 10 * 60, snoozeMinutes = 10) { results += it.problem }
        viewModel.save(habitId = gym.id, name = "Gym club", minute = 10 * 60, snoozeMinutes = 30) {
            results +=
                it.problem
        }
        advanceUntilIdle()

        assertEquals(listOf(HabitSaveProblem.TimeTaken(seed), HabitSaveProblem.TimeTaken(seed)), results)
        assertEquals(listOf("Seed", "Gym"), habitDao.activeHabits().map { it.name })
        assertEquals(8 * 60, reminders.reminderMinute(gym.uuid))
        assertEquals(10, reminders.snoozeMinutes(gym.uuid))
        assertEquals(0, rearms)
    }

    @Test
    fun `a habit keeping its own time is not refused for it`() = runTest {
        var result: HabitSaveProblem? = HabitSaveProblem.Name(NameProblem.BLANK)

        viewModel().save(habitId = Habit.SEED_ID, name = "Seed", minute = 10 * 60, snoozeMinutes = 10) {
            result =
                it.problem
        }
        advanceUntilIdle()

        assertNull(result)
    }

    @Test
    fun `an archived habit's time is free`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.uuid, 7 * 60)
        habits.archive(gym.id)
        var result: HabitSaveProblem? = HabitSaveProblem.Name(NameProblem.BLANK)

        viewModel().save(habitId = null, name = "Run", minute = 7 * 60, snoozeMinutes = 10) { result = it.problem }
        advanceUntilIdle()

        assertNull(result)
        val run = habitDao.activeHabits().single { it.name == "Run" }
        assertEquals(7 * 60, reminders.reminderMinute(run.uuid))
    }

    @Test
    fun `the screen's clash check names the holder and skips the habit itself`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.uuid, 8 * 60)
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(gym.id, viewModel.timeClash(8 * 60, forUuid = null)?.id)
        assertNull(viewModel.timeClash(8 * 60, forUuid = gym.uuid))
        assertNull(viewModel.timeClash(8 * 60 + 1, forUuid = null))
    }

    @Test
    fun `the state offers the nearest free step to ten for a new habit`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.uuid, 10 * 60 + 15)
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        // The seed holds 10:00 and Gym 10:15, so the next step out is the earlier one.
        assertEquals(9 * 60 + 45, viewModel.uiState.first { !it.loading }.freeMinute)
    }

    @Test
    fun `restoring a habit onto a taken time moves it and says so`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.uuid, 8 * 60)
        habits.archive(gym.id)
        val run = (habits.create("Run") as HabitEdit.Saved).habit
        reminders.setReminderMinute(run.uuid, 8 * 60)
        val viewModel = viewModel()
        val events = mutableListOf<HabitsEvent>()
        // Unconfined, so each event lands as it is sent: advanceUntilIdle does not wait on background work.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.collect { events += it } }

        viewModel.restore(habitDao.byId(gym.id)!!)
        advanceUntilIdle()

        assertEquals(listOf<HabitsEvent>(HabitsEvent.RestoredTimeMoved("Gym", 8 * 60 + 15)), events)
        assertFalse(habitDao.byId(gym.id)!!.archived)
        assertEquals(8 * 60 + 15, reminders.reminderMinute(gym.uuid))
        assertEquals(8 * 60, reminders.reminderMinute(run.uuid))
        assertEquals(1, rearms)
    }

    @Test
    fun `a restore that fails puts its moved time back and says so`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.uuid, 8 * 60)
        habits.archive(gym.id)
        val run = (habits.create("Run") as HabitEdit.Saved).habit
        reminders.setReminderMinute(run.uuid, 8 * 60)
        habitDao.failArchiveWrites = true
        val viewModel = viewModel()
        val events = mutableListOf<HabitsEvent>()
        // Unconfined, so each event lands as it is sent: advanceUntilIdle does not wait on background work.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.collect { events += it } }

        viewModel.restore(habitDao.byId(gym.id)!!)
        advanceUntilIdle()

        assertEquals(listOf<HabitsEvent>(HabitsEvent.SaveFailed), events)
        assertTrue(habitDao.byId(gym.id)!!.archived)
        assertEquals(8 * 60, reminders.reminderMinute(gym.uuid))
        assertEquals(0, rearms)
    }

    @Test
    fun `restoring a habit that is gone reports a failed save`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        habits.archive(gym.id)
        val viewModel = viewModel()
        val events = mutableListOf<HabitsEvent>()
        // Unconfined, so each event lands as it is sent: advanceUntilIdle does not wait on background work.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.collect { events += it } }

        viewModel.restore(habitDao.byId(gym.id)!!.copy(id = 999L))
        advanceUntilIdle()

        assertEquals(listOf<HabitsEvent>(HabitsEvent.SaveFailed), events)
        assertEquals(0, rearms)
    }

    @Test
    fun `restoring onto a free time keeps it and says nothing`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.uuid, 8 * 60)
        habits.archive(gym.id)
        val viewModel = viewModel()
        val events = mutableListOf<HabitsEvent>()
        // Unconfined, so each event lands as it is sent: advanceUntilIdle does not wait on background work.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.collect { events += it } }

        viewModel.restore(habitDao.byId(gym.id)!!)
        advanceUntilIdle()

        assertEquals(emptyList<HabitsEvent>(), events)
        assertFalse(habitDao.byId(gym.id)!!.archived)
        assertEquals(8 * 60, reminders.reminderMinute(gym.uuid))
    }

    @Test
    fun `a refused restore puts its time back`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.uuid, 8 * 60)
        habits.archive(gym.id)
        val newGym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(newGym.uuid, 8 * 60)

        viewModel().restore(habitDao.byId(gym.id)!!)
        advanceUntilIdle()

        assertTrue(habitDao.byId(gym.id)!!.archived)
        assertEquals(8 * 60, reminders.reminderMinute(gym.uuid))
        assertEquals(0, rearms)
    }
}
