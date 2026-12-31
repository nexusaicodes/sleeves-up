package com.checkin.app.data.repository

import com.checkin.app.data.ArchiveResult
import com.checkin.app.data.HabitDraft
import com.checkin.app.data.NameProblem
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.local.Habit
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.data.repository.HabitEdit
import com.checkin.app.data.repository.HabitRepository
import com.checkin.app.testing.FakeCheckInSessionDao
import com.checkin.app.testing.FakeHabitDao
import com.checkin.app.testing.FakeTimeSource
import com.checkin.app.testing.SEED_HABIT_ID
import com.checkin.app.testing.create
import com.checkin.app.testing.open
import com.checkin.app.testing.testCheckInRepository
import com.checkin.app.testing.testHabitRepository
import com.checkin.app.testing.testSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class HabitRepositoryTest {

    private val sessions = FakeCheckInSessionDao()
    private val habitDao = FakeHabitDao()
    private val appState = testSettings()
    private var uuids = 0
    private val habits =
        testHabitRepository(habitDao, sessions, FakeTimeSource(5_000L, DAY), settings = appState) { "uuid-${++uuids}" }
    private val checkIns = testCheckInRepository(sessions, FakeTimeSource(5_000L, DAY))

    @Test
    fun `a new habit gets its own uuid and a channel built from it`() = runTest {
        val gym = (habits.create("  Gym  ") as HabitEdit.Saved).habit

        assertEquals("Gym", gym.name)
        assertEquals("uuid-1", gym.id)
        assertEquals(Habit.CHANNEL_PREFIX + "uuid-1", gym.channelId)
        assertEquals(FakeTimeSource(5_000L, DAY).nowMillis(), gym.createdAt)
    }

    @Test
    fun `a name another active habit has is refused at the write`() = runTest {
        habits.create("Gym")

        assertEquals(HabitEdit.Rejected(NameProblem.DUPLICATE), habits.create("gym"))
        assertEquals(HabitEdit.Rejected(NameProblem.BLANK), habits.edit(SEED_HABIT_ID, HabitDraft("   ", 600)))
        assertEquals(2, habitDao.habits.size)
    }

    /** An unknown id is not a name problem: nothing is wrong with the name, there is just no habit. */
    @Test
    fun `editing or restoring an unknown habit writes nothing and says so`() = runTest {
        assertEquals(HabitEdit.Missing, habits.edit("missing", HabitDraft("Gym", 600)))
        assertEquals(HabitEdit.Missing, habits.restore("missing"))
        assertEquals(1, habitDao.habits.size)
    }

    @Test
    fun `selecting stores the choice`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit

        assertTrue(habits.select(gym.id))
        assertEquals(gym.id, habits.selectedHabitIdFlow().first())
    }

    /** The switcher lock, enforced in the repository too, since a nudge tap selects as well. */
    @Test
    fun `nothing else can be selected while a session is open`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        checkIns.open(SEED_HABIT_ID)

        assertFalse(habits.select(gym.id))
        assertEquals(SEED_HABIT_ID, appState.selectedHabitId())
    }

    /** While a session runs, every screen is about its habit, whatever the stored choice says. */
    @Test
    fun `the open session's habit is the one shown`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        appState.setSelectedHabitId(SEED_HABIT_ID)
        checkIns.open(gym.id)

        assertEquals(gym.id, habits.selectedHabitIdFlow().first())
    }

    @Test
    fun `a stored selection no longer active falls back to the first active habit`() = runTest {
        appState.setSelectedHabitId("gone")

        assertEquals(SEED_HABIT_ID, habits.selectedHabitIdFlow().first())
    }

    /**
     * Every ViewModel rebuilds its whole graph of Room flows off this, so a write to `sessions` that
     * leaves the selection where it was must not emit — the dropped-invalidation window `dayTrigger`
     * is deduped to close.
     */
    @Test
    fun `the selection does not re-emit when a write leaves it unchanged`() = runTest(UnconfinedTestDispatcher()) {
        val emitted = mutableListOf<String>()
        val job = launch { habits.selectedHabitIdFlow().toList(emitted) }

        val session = checkIns.open(SEED_HABIT_ID)
        checkIns.checkOutAt(session.id, 5_000L, ClosedBy.IN_APP)
        habits.create("Gym")

        assertEquals(listOf(SEED_HABIT_ID), emitted)
        job.cancel()
    }

    @Test
    fun `the habit with the open session cannot be archived`() = runTest {
        habits.create("Gym")
        checkIns.open(SEED_HABIT_ID)

        assertEquals(ArchiveResult.RUNNING, habits.archive(SEED_HABIT_ID))
        assertFalse(habitDao.habit(SEED_HABIT_ID)!!.archived)
    }

    @Test
    fun `the last active habit can be archived`() = runTest {
        assertEquals(ArchiveResult.ARCHIVED, habits.archive(SEED_HABIT_ID))
        assertTrue(habitDao.habit(SEED_HABIT_ID)!!.archived)
    }

    /** A habit restored after starting over does not take the screen from the one made since. */
    @Test
    fun `restoring the old habit after starting over keeps the new one shown`() = runTest {
        habits.archive(SEED_HABIT_ID)
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        habits.restore(SEED_HABIT_ID)

        assertEquals(gym.id, habits.selectedHabitIdFlow().first())
    }

    /** The record of the last habit archived stays on screen, so nothing re-emits until another is made. */
    @Test
    fun `the last habit archived stays shown until the next habit is made`() = runTest(UnconfinedTestDispatcher()) {
        val emitted = mutableListOf<String?>()
        val job = launch { habits.selectedHabitIdFlow().toList(emitted) }

        habits.archive(SEED_HABIT_ID)
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit

        assertEquals(listOf(SEED_HABIT_ID, gym.id), emitted)
        job.cancel()
    }

    @Test
    fun `archiving the selected habit moves the selection to one still active`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        habits.select(gym.id)

        assertEquals(ArchiveResult.ARCHIVED, habits.archive(gym.id))
        assertEquals(SEED_HABIT_ID, appState.selectedHabitId())
        assertFalse(habits.select(gym.id))
    }

    @Test
    fun `archiving another habit leaves the selection alone`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        val writing = (habits.create("Writing") as HabitEdit.Saved).habit
        habits.select(writing.id)

        habits.archive(gym.id)

        assertEquals(writing.id, appState.selectedHabitId())
    }

    /** Archiving hides a record; it never touches one. */
    @Test
    fun `archiving keeps the habit's sessions`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        sessions.seedCompleted("2026-06-10", startedAt = 1_000L, durationMs = 60_000L, habitId = gym.id)

        habits.archive(gym.id)

        assertEquals(1, sessions.sessions.count { it.habitId == gym.id })
    }

    @Test
    fun `restoring into a name another active habit has taken is refused`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        habits.archive(gym.id)
        habits.create("Gym")

        assertEquals(HabitEdit.Rejected(NameProblem.DUPLICATE), habits.restore(gym.id))
        assertTrue(habitDao.habit(gym.id)!!.archived)
    }

    @Test
    fun `restoring brings a habit back with its channel id unchanged`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        habits.archive(gym.id)

        val restored = (habits.restore(gym.id) as HabitEdit.Saved).habit

        assertFalse(restored.archived)
        assertEquals(gym.channelId, habitDao.habit(gym.id)!!.channelId)
    }

    private companion object {
        val DAY: LocalDate = LocalDate.of(2026, 6, 15)
    }

    /** `updated_at` decides whether today's reminders ring, so only a real change may move it. */
    @Test
    fun `an edit that changes nothing leaves the row as it was`() = runTest {
        val gym = (habits.create("Gym") as HabitEdit.Saved).habit
        val laterTime = FakeTimeSource(9_000L, DAY)
        val later = testHabitRepository(habitDao, sessions, laterTime, settings = appState) { "x" }

        assertEquals(HabitEdit.Saved(gym), later.edit(gym.id, gym.draft.copy(name = " Gym ")))
        assertEquals(gym.updatedAt, habitDao.habit(gym.id)!!.updatedAt)

        later.edit(gym.id, gym.draft.copy(snoozeMinutes = 20))
        assertEquals(laterTime.nowMillis(), habitDao.habit(gym.id)!!.updatedAt)
    }
}
