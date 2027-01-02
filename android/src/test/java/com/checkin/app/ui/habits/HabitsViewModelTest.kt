package com.checkin.app.ui.habits

import com.checkin.app.data.ArchiveResult
import com.checkin.app.data.HabitDraft
import com.checkin.app.data.NameProblem
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.repository.HabitEdit
import com.checkin.app.testing.FakeCheckInSessionDao
import com.checkin.app.testing.FakeHabitDao
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.MainDispatcherRule
import com.checkin.app.testing.SEED_HABIT_ID
import com.checkin.app.testing.create
import com.checkin.app.testing.open
import com.checkin.app.testing.testCheckInRepository
import com.checkin.app.testing.testHabitRepository
import com.checkin.app.testing.testSettings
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
import java.time.ZoneId

/** The habit screens' writes: what each stores, what it reports back, and when it reports it. */
@OptIn(ExperimentalCoroutinesApi::class)
class HabitsViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private val time = FakeTimeSource(5_000L, LocalDate.of(2026, 6, 15))
    private val sessionDao = FakeCheckInSessionDao()
    private val habitDao = FakeHabitDao()
    private val appState = testSettings()
    private var uuids = 0
    private val habits = testHabitRepository(habitDao, sessionDao, time, settings = appState) { "uuid-${++uuids}" }
    private val sessions = testCheckInRepository(sessionDao, time)
    private val reminders = Reminders(habitDao)
    private var rearms = 0

    private fun viewModel() = HabitsViewModel(habits, sessions, time) { rearms++ }

    @Test
    fun `a new habit stores its time, re-arms, reports success and is not selected`() = runTest {
        var result: HabitSaveProblem? = HabitSaveProblem.Name(NameProblem.BLANK)

        viewModel().save(habitId = null, draft = HabitDraft("Gym", 7 * 60, 10)) { result = it.problem }
        advanceUntilIdle()

        val gym = habitDao.activeHabits().single { it.name == "Gym" }
        assertNull(result)
        assertEquals(7 * 60, reminders.reminderMinute(gym.id))
        assertEquals(1, rearms)
        assertEquals(SEED_HABIT_ID, appState.selectedHabitId())
    }

    @Test
    fun `a save reports the habit it stored whether new or renamed`() = runTest {
        val results = mutableListOf<HabitSaveResult>()
        val viewModel = viewModel()

        viewModel.save(habitId = null, draft = HabitDraft("Gym", 7 * 60, 10)) { results += it }
        advanceUntilIdle()
        val gym = habitDao.activeHabits().single { it.name == "Gym" }
        viewModel.save(habitId = SEED_HABIT_ID, draft = HabitDraft("Seed", 8 * 60, 10)) { results += it }
        advanceUntilIdle()

        assertEquals(listOf(HabitSaveResult.Saved(gym.id), HabitSaveResult.Saved(SEED_HABIT_ID)), results)
        assertEquals(SEED_HABIT_ID, appState.selectedHabitId())
    }

    @Test
    fun `a name the write refuses is reported and nothing is stored`() = runTest {
        habits.create("Gym")
        var result: HabitSaveProblem? = null

        viewModel().save(habitId = null, draft = HabitDraft("gym", 7 * 60, 10)) { result = it.problem }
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

        viewModel.save(habitId = "missing", draft = HabitDraft("Gym", 7 * 60, 10)) {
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
    fun `a rename re-arms, since past the minute it quiets the day`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.id, 8 * 60)
        reminders.setSnoozeMinutes(gym.id, 20)

        viewModel().save(habitId = gym.id, draft = HabitDraft("Gym club", 8 * 60, 20))
        advanceUntilIdle()

        assertEquals("Gym club", habitDao.habit(gym.id)?.name)
        assertEquals(1, rearms)
    }

    @Test
    fun `a save that changes nothing re-arms nothing`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        var result: HabitSaveResult? = null

        viewModel().save(habitId = gym.id, draft = gym.draft) { result = it }
        advanceUntilIdle()

        assertEquals(HabitSaveResult.Saved(gym.id), result)
        assertEquals(0, rearms)
    }

    /** The clock reads 12:00 where the device is and 08:00 UTC, so a minute read in UTC would pass for ahead. */
    @Test
    fun `a minute starts tomorrow once the device's own clock has reached it`() {
        val day = LocalDate.of(2026, 6, 15)
        val dubai = ZoneId.of("Asia/Dubai")
        val noon = day.atTime(12, 0).atZone(dubai).toInstant().toEpochMilli()
        val viewModel = HabitsViewModel(habits, sessions, FakeTimeSource(noon, day, dubai)) {}

        assertTrue(viewModel.startsTomorrow(10 * 60))
        assertTrue(viewModel.startsTomorrow(12 * 60))
        assertFalse(viewModel.startsTomorrow(12 * 60 + 1))
    }

    @Test
    fun `selecting calls back only once the selection is stored`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        var selectedWhenCalled: String? = null

        viewModel().select(gym.id) { selectedWhenCalled = appState.selectedHabitId() }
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
        sessions.checkOutAt(sessionDao.active()!!.id, 6_000L, ClosedBy.IN_APP)
        viewModel.archive(gym)
        advanceUntilIdle()
        viewModel.archive(habitDao.habit(SEED_HABIT_ID)!!)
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
        assertNull(running.archiveRefusal(SEED_HABIT_ID))

        sessions.checkOutAt(sessionDao.active()!!.id, 6_000L, ClosedBy.IN_APP)
        habits.archive(gym.id)
        advanceUntilIdle()
        val alone = viewModel.uiState.first { it.running == null && it.active.size == 1 }
        assertNull(alone.archiveRefusal(SEED_HABIT_ID))
    }

    /** Archiving the last habit owes no naming step: the app stays open, on that habit's record. */
    @Test
    fun `with no habit active the state keeps the archived habit shown`() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }

        habits.archive(SEED_HABIT_ID)
        advanceUntilIdle()

        val empty = viewModel.uiState.first { !it.loading && it.active.isEmpty() }
        assertTrue(empty.noneActive)
        assertEquals(SEED_HABIT_ID, empty.selected?.id)
        assertNull(empty.needingName)
        assertEquals(listOf(SEED_HABIT_ID), empty.archived.map { it.id })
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

        viewModel.restore(habitDao.habit(gym.id)!!)
        advanceUntilIdle()

        assertEquals(listOf<HabitsEvent>(HabitsEvent.RestoreRefused("Gym")), events)
        assertTrue(habitDao.habit(gym.id)!!.archived)
    }

    @Test
    fun `the state names the running habit and every active habit with its time and snooze length`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.id, 6 * 60)
        reminders.setSnoozeMinutes(gym.id, 30)
        sessions.open(gym.id)
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val state = viewModel.uiState.first { !it.loading }
        assertEquals(gym.id, state.running?.id)
        assertEquals(
            listOf(
                HabitEntry(habitDao.habit(SEED_HABIT_ID)!!, 10 * 60, 10),
                HabitEntry(habitDao.habit(gym.id)!!, 6 * 60, 30),
            ),
            state.active,
        )
    }

    @Test
    fun `a new habit stores its snooze length`() = runTest {
        viewModel().save(habitId = null, draft = HabitDraft("Gym", 7 * 60, 45))
        advanceUntilIdle()

        val gym = habitDao.activeHabits().single { it.name == "Gym" }
        assertEquals(45, reminders.snoozeMinutes(gym.id))
        assertEquals(1, rearms)
    }

    @Test
    fun `a changed snooze length re-arms once`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.id, 8 * 60)

        viewModel().save(habitId = gym.id, draft = HabitDraft("Gym", 8 * 60, 15))
        advanceUntilIdle()

        assertEquals(15, reminders.snoozeMinutes(gym.id))
        assertEquals(1, rearms)
    }

    @Test
    fun `a changed time and snooze length re-arm once not twice`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.id, 8 * 60)

        viewModel().save(habitId = gym.id, draft = HabitDraft("Gym", 9 * 60, 30))
        advanceUntilIdle()

        assertEquals(9 * 60, reminders.reminderMinute(gym.id))
        assertEquals(30, reminders.snoozeMinutes(gym.id))
        assertEquals(1, rearms)
    }

    /** The seed habit holds the default 10:00, which neither a new habit nor a rename may take. */
    @Test
    fun `a time another active habit holds is refused at the write and nothing is stored`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.id, 8 * 60)
        val seed = habitDao.habit(SEED_HABIT_ID)!!
        val results = mutableListOf<HabitSaveProblem?>()
        val viewModel = viewModel()

        viewModel.save(habitId = null, draft = HabitDraft("Run", 10 * 60, 10)) { results += it.problem }
        viewModel.save(habitId = gym.id, draft = HabitDraft("Gym club", 10 * 60, 30)) {
            results +=
                it.problem
        }
        advanceUntilIdle()

        assertEquals(listOf(HabitSaveProblem.TimeTaken(seed), HabitSaveProblem.TimeTaken(seed)), results)
        assertEquals(listOf("Seed", "Gym"), habitDao.activeHabits().map { it.name })
        assertEquals(8 * 60, reminders.reminderMinute(gym.id))
        assertEquals(10, reminders.snoozeMinutes(gym.id))
        assertEquals(0, rearms)
    }

    @Test
    fun `a habit keeping its own time is not refused for it`() = runTest {
        var result: HabitSaveProblem? = HabitSaveProblem.Name(NameProblem.BLANK)

        viewModel().save(habitId = SEED_HABIT_ID, draft = HabitDraft("Seed", 10 * 60, 10)) {
            result = it.problem
        }
        advanceUntilIdle()

        assertNull(result)
    }

    @Test
    fun `an archived habit's time is free`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.id, 7 * 60)
        habits.archive(gym.id)
        var result: HabitSaveProblem? = HabitSaveProblem.Name(NameProblem.BLANK)

        viewModel().save(habitId = null, draft = HabitDraft("Run", 7 * 60, 10)) { result = it.problem }
        advanceUntilIdle()

        assertNull(result)
        val run = habitDao.activeHabits().single { it.name == "Run" }
        assertEquals(7 * 60, reminders.reminderMinute(run.id))
    }

    @Test
    fun `the screen's clash check names the holder and skips the habit itself`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.id, 8 * 60)
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(gym.id, viewModel.timeClash(8 * 60, forId = null)?.id)
        assertNull(viewModel.timeClash(8 * 60, forId = gym.id))
        assertNull(viewModel.timeClash(8 * 60 + 1, forId = null))
    }

    @Test
    fun `the state offers the nearest free step to ten for a new habit`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.id, 10 * 60 + 15)
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        // The seed holds 10:00 and Gym 10:15, so the next step out is the earlier one.
        assertEquals(9 * 60 + 45, viewModel.uiState.first { !it.loading }.freeMinute)
    }

    @Test
    fun `restoring a habit onto a taken time moves it and says so`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.id, 8 * 60)
        habits.archive(gym.id)
        val run = (habits.create("Run") as HabitEdit.Saved).habit
        reminders.setReminderMinute(run.id, 8 * 60)
        val viewModel = viewModel()
        val events = mutableListOf<HabitsEvent>()
        // Unconfined, so each event lands as it is sent: advanceUntilIdle does not wait on background work.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.collect { events += it } }

        viewModel.restore(habitDao.habit(gym.id)!!)
        advanceUntilIdle()

        assertEquals(listOf<HabitsEvent>(HabitsEvent.RestoredTimeMoved("Gym", 8 * 60 + 15)), events)
        assertFalse(habitDao.habit(gym.id)!!.archived)
        assertEquals(8 * 60 + 15, reminders.reminderMinute(gym.id))
        assertEquals(8 * 60, reminders.reminderMinute(run.id))
        assertEquals(1, rearms)
    }

    @Test
    fun `a restore that fails puts its moved time back and says so`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.id, 8 * 60)
        habits.archive(gym.id)
        val run = (habits.create("Run") as HabitEdit.Saved).habit
        reminders.setReminderMinute(run.id, 8 * 60)
        habitDao.failWrites = true
        val viewModel = viewModel()
        val events = mutableListOf<HabitsEvent>()
        // Unconfined, so each event lands as it is sent: advanceUntilIdle does not wait on background work.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.collect { events += it } }

        viewModel.restore(habitDao.habit(gym.id)!!)
        advanceUntilIdle()

        assertEquals(listOf<HabitsEvent>(HabitsEvent.SaveFailed), events)
        assertTrue(habitDao.habit(gym.id)!!.archived)
        assertEquals(8 * 60, reminders.reminderMinute(gym.id))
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

        viewModel.restore(habitDao.habit(gym.id)!!.copy(id = "missing"))
        advanceUntilIdle()

        assertEquals(listOf<HabitsEvent>(HabitsEvent.SaveFailed), events)
        assertEquals(0, rearms)
    }

    @Test
    fun `restoring onto a free time keeps it and says the habit is back`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.id, 8 * 60)
        habits.archive(gym.id)
        val viewModel = viewModel()
        val events = mutableListOf<HabitsEvent>()
        // Unconfined, so each event lands as it is sent: advanceUntilIdle does not wait on background work.
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.collect { events += it } }

        viewModel.restore(habitDao.habit(gym.id)!!)
        advanceUntilIdle()

        assertEquals(listOf<HabitsEvent>(HabitsEvent.Restored("Gym")), events)
        assertFalse(habitDao.habit(gym.id)!!.archived)
        assertEquals(8 * 60, reminders.reminderMinute(gym.id))
    }

    @Test
    fun `a refused restore puts its time back`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(gym.id, 8 * 60)
        habits.archive(gym.id)
        val newGym = (habits.create("Gym") as HabitEdit.Saved).habit
        reminders.setReminderMinute(newGym.id, 8 * 60)

        viewModel().restore(habitDao.habit(gym.id)!!)
        advanceUntilIdle()

        assertTrue(habitDao.habit(gym.id)!!.archived)
        assertEquals(8 * 60, reminders.reminderMinute(gym.id))
        assertEquals(0, rearms)
    }

    /** Each habit's reminder columns, read and set straight on the table as a test's setup. */
    private class Reminders(private val dao: FakeHabitDao) {
        fun reminderMinute(id: String): Int = dao.habit(id)!!.reminderMinute

        fun snoozeMinutes(id: String): Int = dao.habit(id)!!.snoozeMinutes

        fun setReminderMinute(id: String, minute: Int) = dao.edit(id) { it.copy(reminderMinute = minute) }

        fun setSnoozeMinutes(id: String, minutes: Int) = dao.edit(id) { it.copy(snoozeMinutes = minutes) }
    }
}
