package com.checkin.app.data.repository

import com.checkin.app.data.ArchiveResult
import com.checkin.app.data.HabitRules
import com.checkin.app.data.HabitWrites
import com.checkin.app.data.NameProblem
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.CheckInSessionDao
import com.checkin.app.data.local.Habit
import com.checkin.app.data.local.HabitDao
import com.checkin.app.data.local.HabitEntity
import com.checkin.app.notify.nudge.NudgeConfig
import com.checkin.app.notify.nudge.NudgeSchedule
import com.checkin.app.notify.nudge.ReminderSlot
import com.checkin.app.platform.SettingsStore
import com.checkin.app.record.ChangeSet
import com.checkin.app.time.SystemTimeSource
import com.checkin.app.time.TimeSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

/** What a habit write did. */
sealed interface HabitEdit {
    /** Written; [movedToMinute] is set when a restore moved its reminder off a taken minute. */
    data class Saved(val habit: Habit, val movedToMinute: Int? = null) : HabitEdit
    data class Rejected(val problem: NameProblem) : HabitEdit

    /** Another active habit, [by], holds the reminder minute asked for; nothing was written. */
    data class TimeTaken(val by: Habit) : HabitEdit

    /** The habit is not in the record: nothing to write. */
    data object Missing : HabitEdit
}

/**
 * The one gateway to `habits` and to the stored selection. Every write is one transaction through
 * [RecordWriter] (and one outbox entry while sync is on), and checks its rules against what it reads
 * inside that transaction: the name rules ([HabitRules]), the archive rules ([HabitWrites]) and **no
 * two active habits on one reminder minute** ([NudgeSchedule]). Every write is the whole row with
 * `updated_at` = now, the unit the merge compares.
 *
 * The selection lives in `settings` ([SettingsStore]), outside the record: a hint, with what is shown
 * derived from it, the open session and the active habits ([HabitRules.effectiveSelection]).
 */
@Suppress("TooManyFunctions")
class HabitRepository(
    private val habitDao: HabitDao,
    private val sessionDao: CheckInSessionDao,
    private val settings: SettingsStore,
    private val writer: RecordWriter,
    private val newId: () -> String,
    private val timeSource: TimeSource = SystemTimeSource,
) {

    fun activeHabitsFlow(): Flow<List<Habit>> = habitDao.activeFlow().map { it.map(Habit::of) }

    fun archivedHabitsFlow(): Flow<List<Habit>> = habitDao.archivedFlow().map { it.map(Habit::of) }

    fun allHabitsFlow(): Flow<List<Habit>> = habitDao.allFlow().map { it.map(Habit::of) }

    suspend fun activeHabits(): List<Habit> = habitDao.active().map(Habit::of)

    suspend fun allHabits(): List<Habit> = habitDao.all().map(Habit::of)

    suspend fun byId(id: String): Habit? = habitDao.byId(id)?.let(Habit::of)

    /**
     * The habit every tab shows: the open session's while one runs, else the stored selection while
     * it names an active habit, else the first active one. Never empty, since an active habit always
     * exists (archiving the last is refused).
     */
    fun selectedHabitFlow(
        activeSession: Flow<CheckInSession?> = sessionDao.openFlow().map { it?.let(CheckInSession::of) },
        activeHabits: Flow<List<Habit>> = activeHabitsFlow(),
    ): Flow<Habit> = selectionFlow(activeSession, activeHabits).filterNotNull().distinctUntilChanged()

    /** [selectedHabitFlow] before its null is filtered: null only while no habit is active. */
    fun selectionFlow(
        activeSession: Flow<CheckInSession?> = sessionDao.openFlow().map { it?.let(CheckInSession::of) },
        activeHabits: Flow<List<Habit>> = activeHabitsFlow(),
    ): Flow<Habit?> = combine(settings.selectedHabitIdFlow(), activeSession, activeHabits) { stored, active, habits ->
        HabitRules.effectiveSelection(stored, active?.habitId, habits)
    }.distinctUntilChanged()

    /** [selectedHabitFlow]'s id alone: what a screen's queries rebuild on. */
    fun selectedHabitIdFlow(): Flow<String> = selectedHabitFlow().map { it.id }.distinctUntilChanged()

    /** Stores [habitId] as the selection; false when an open session of another habit locks it. */
    suspend fun select(habitId: String): Boolean {
        if (!HabitWrites.canSelect(byId(habitId), sessionDao.open()?.session?.habitId)) return false
        settings.setSelectedHabitId(habitId)
        return true
    }

    /**
     * A new habit named [name], ringing at [minute] (null: the first free minute from the default)
     * with [snoozeMinutes]. It takes the selection only when the stored one names no active habit.
     */
    suspend fun create(
        name: String,
        minute: Int? = null,
        snoozeMinutes: Int = NudgeConfig.DEFAULT_SNOOZE_MINUTES,
    ): HabitEdit = writer.write { changes ->
        val active = activeHabits()
        HabitRules.nameProblem(name, active)?.let { return@write HabitEdit.Rejected(it) }
        val minute = minute ?: NudgeSchedule.freeMinute(NudgeSchedule.DEFAULT_MINUTE, slotsOf(active))
        clash(minute, active, forId = null)?.let { return@write HabitEdit.TimeTaken(it) }
        val now = timeSource.nowMillis()
        val habit = Habit(
            id = newId(),
            name = HabitRules.normalise(name),
            createdAt = now,
            updatedAt = now,
            reminderMinute = NudgeSchedule.clampMinute(minute),
            snoozeMinutes = snoozeMinutes,
        )
        habitDao.insert(HabitEntity.of(habit.row()))
        changes.add(ChangeSet(habits = listOf(habit.row())))
        if (HabitWrites.takesSelection(settings.selectedHabitId(), active)) settings.setSelectedHabitId(habit.id)
        HabitEdit.Saved(habit)
    }

    /** Renames [habitId] and sets its reminder; the name and minute are checked before either is written. */
    suspend fun edit(habitId: String, name: String, minute: Int, snoozeMinutes: Int): HabitEdit =
        writer.write { changes ->
            val habit = byId(habitId) ?: return@write HabitEdit.Missing
            val active = activeHabits()
            HabitRules.nameProblem(name, active, forId = habitId)?.let { return@write HabitEdit.Rejected(it) }
            if (!habit.archived) clash(minute, active, forId = habitId)?.let { return@write HabitEdit.TimeTaken(it) }
            val edited = habit.copy(
                name = HabitRules.normalise(name),
                reminderMinute = NudgeSchedule.clampMinute(minute),
                snoozeMinutes = snoozeMinutes,
            )
            HabitEdit.Saved(put(edited, changes))
        }

    /** Names [habitId] (first run's naming step); its reminder is left as it is. */
    suspend fun rename(habitId: String, name: String): HabitEdit = writer.write { changes ->
        val habit = byId(habitId) ?: return@write HabitEdit.Missing
        HabitRules.nameProblem(name, activeHabits(), forId = habitId)?.let { return@write HabitEdit.Rejected(it) }
        HabitEdit.Saved(put(habit.copy(name = HabitRules.normalise(name)), changes))
    }

    /** Archives [habitId] unless it is running or the last active one; moves a selection it held. */
    suspend fun archive(habitId: String): ArchiveResult = writer.write { changes ->
        HabitWrites.archiveRefusal(habitId, sessionDao.open()?.session?.habitId)?.let { return@write it }
        val habit = byId(habitId) ?: return@write ArchiveResult.ARCHIVED
        val active = activeHabits()
        put(habit.copy(archived = true), changes)
        HabitWrites.selectionAfterArchive(
            habitId,
            settings.selectedHabitId(),
            active,
        )?.let(settings::setSelectedHabitId)
        ArchiveResult.ARCHIVED
    }

    /**
     * Brings [habitId] back. When another active habit took its reminder minute meanwhile, the
     * restored habit moves to the nearest free minute in the same write ([HabitEdit.Saved.movedToMinute]),
     * so the habit the user did not touch keeps its time.
     */
    suspend fun restore(habitId: String): HabitEdit = writer.write { changes ->
        val habit = byId(habitId) ?: return@write HabitEdit.Missing
        val active = activeHabits()
        HabitWrites.restoreProblem(habit, active)?.let { return@write HabitEdit.Rejected(it) }
        val slots = slotsOf(active)
        val moved = NudgeSchedule.clashFor(habit.reminderMinute, slots, habitId)
            ?.let { NudgeSchedule.freeMinute(habit.reminderMinute, slots, habitId) }
        val restored = put(habit.copy(archived = false, reminderMinute = moved ?: habit.reminderMinute), changes)
        if (HabitWrites.takesSelection(settings.selectedHabitId(), active)) settings.setSelectedHabitId(habitId)
        HabitEdit.Saved(restored, movedToMinute = moved)
    }

    private suspend fun put(habit: Habit, changes: RecordWriter.Changes): Habit {
        val written = habit.copy(updatedAt = timeSource.nowMillis())
        habitDao.update(HabitEntity.of(written.row()))
        changes.add(ChangeSet(habits = listOf(written.row())))
        return written
    }

    private fun clash(minute: Int, active: List<Habit>, forId: String?): Habit? =
        NudgeSchedule.clashFor(minute, slotsOf(active), forId)?.let { holder ->
            active.first { it.id == holder.habitUuid }
        }

    private fun slotsOf(active: List<Habit>) = active.map { ReminderSlot(it.id, it.reminderMinute) }
}
