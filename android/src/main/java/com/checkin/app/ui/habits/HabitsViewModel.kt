package com.checkin.app.ui.habits

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.checkin.app.CheckInApplication
import com.checkin.app.data.ArchiveResult
import com.checkin.app.data.HabitRules
import com.checkin.app.data.HabitWrites
import com.checkin.app.data.NameProblem
import com.checkin.app.data.local.Habit
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.data.repository.HabitEdit
import com.checkin.app.data.repository.HabitRepository
import com.checkin.app.notify.nudge.NudgeSchedule
import com.checkin.app.notify.nudge.ReminderSlot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** An active habit with the time its first reminder is due and how long it waits between rings. */
data class HabitEntry(val habit: Habit, val reminderMinute: Int, val snoozeMinutes: Int)

data class HabitsUiState(
    val loading: Boolean = true,
    /** Oldest first — creation order, which ranks nothing. */
    val active: List<HabitEntry> = emptyList(),
    val archived: List<Habit> = emptyList(),
    /** The habit every screen is showing, an archived one while [noneActive]; null only while [loading]. */
    val selected: Habit? = null,
    /** The habit with the open session, which locks the switcher to it; null when none is open. */
    val running: Habit? = null,
    /**
     * Whether [needingName] has never held a session: a fresh install's seed, which first run may
     * swap for an account's habits by signing in.
     */
    val needingNameIsFresh: Boolean = false,
) {
    /** Every habit is archived: Check-In offers a way to one, and the other tabs keep showing [selected]. */
    val noneActive: Boolean get() = !loading && active.isEmpty()

    /** The first active habit still owed a name — what the first-run naming step asks about. */
    val needingName: HabitEntry? get() = active.firstOrNull { it.habit.name == null }

    /** Every active habit's reminder minute, which no other active habit may take. */
    val slots: List<ReminderSlot> get() = active.map { ReminderSlot(it.habit.id, it.reminderMinute) }

    /** The time a new habit opens on: the nearest free step to the default, so it never starts out taken. */
    val freeMinute: Int get() = NudgeSchedule.freeMinute(NudgeSchedule.DEFAULT_MINUTE, slots)

    /**
     * Why [habitId] cannot be archived as last listed — it holds the open session — or null when it
     * can. The repository asks again at the write.
     */
    fun archiveRefusal(habitId: String): ArchiveResult? = HabitWrites.archiveRefusal(habitId, running?.id)
}

/** Why a save stored nothing. */
sealed interface HabitSaveProblem {
    /** The repository refused the name. */
    data class Name(val problem: NameProblem) : HabitSaveProblem

    /** Another active habit, [by], already has the chosen reminder minute. */
    data class TimeTaken(val by: Habit) : HabitSaveProblem
}

/** What [HabitsViewModel.save] came to. */
sealed interface HabitSaveResult {
    /** The habit [habitId] was stored, new or renamed. */
    data class Saved(val habitId: String) : HabitSaveResult

    /** Nothing was stored, for [problem]. */
    data class Refused(override val problem: HabitSaveProblem) : HabitSaveResult

    /** The habit to rename no longer exists; nothing was stored and nothing is wrong with the form. */
    data object Missing : HabitSaveResult

    /** What the form shows: a refusal's problem, or nothing. */
    val problem: HabitSaveProblem? get() = null
}

/** What a write did that the screen should say. A channel, not state, so a rotation cannot replay one. */
sealed interface HabitsEvent {
    data class Archived(val name: String?) : HabitsEvent
    data class ArchiveRefused(val result: ArchiveResult, val name: String?) : HabitsEvent
    data class RestoreRefused(val name: String?) : HabitsEvent

    /** A habit came back with its reminder moved to [minute], since another active habit had its old one. */
    data class RestoredTimeMoved(val name: String?, val minute: Int) : HabitsEvent

    /**
     * A write failed, or the habit it was for no longer exists; nothing was written, and whatever it
     * had moved was put back.
     */
    data object SaveFailed : HabitsEvent
}

/**
 * The habits and their reminder settings, for everything that lists or edits them: the switcher and
 * its sheet, the Habits and Archived screens, the editor sheet, and the naming step. **One instance, scoped to
 * the activity**, so a write started on a screen outlives the pop that follows it, and [events] are
 * shown by the nav scaffold's snackbar host whichever screen is up when they land.
 *
 * Every habit write goes through [HabitRepository], which checks the name ([HabitRules]) and the
 * reminder minute inside the write's own transaction. The same rules are asked here first, from the
 * last emitted list, so the editor can say what is wrong before anything is written. **No two active
 * habits share a reminder minute**: [timeClash] answers the screens, and the write asks again of
 * what it reads. A restore that would land on a taken minute moves the restored habit in the same
 * write ([restore]); the merge's clash rule repairs whatever arrives from another device.
 */
class HabitsViewModel(
    private val habits: HabitRepository,
    repository: CheckInRepository,
    /** Launches the nudge re-arm off the main thread, after a reminder setting was written. */
    private val rearmNudges: () -> Unit,
) : ViewModel() {

    private val eventChannel = Channel<HabitsEvent>(Channel.BUFFERED)
    val events: Flow<HabitsEvent> = eventChannel.receiveAsFlow()

    private val activeHabits = habits.activeHabitsFlow()
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)
    private val activeSession = repository.activeSessionFlow()
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)

    // The first unnamed habit, and whether it has never held a session.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val unnamedIsFresh: Flow<Boolean> = activeHabits
        .map { active -> active.firstOrNull { it.name == null }?.id }
        .distinctUntilChanged()
        .flatMapLatest { id ->
            id?.let { repository.trackingStartFlow(it).map { start -> start == null } }
                ?: flowOf(false)
        }

    val uiState: StateFlow<HabitsUiState> = combine(
        combine(activeHabits, unnamedIsFresh, ::Pair),
        habits.archivedHabitsFlow(),
        habits.selectedHabitFlow(activeSession = activeSession),
        activeSession,
    ) { (active, fresh), archived, selected, open ->
        HabitsUiState(
            loading = false,
            active = active.map {
                HabitEntry(it, it.reminderMinute, it.snoozeMinutes)
            },
            archived = archived,
            selected = selected,
            // Archived too: another device may have archived the habit whose session is open here.
            running = open?.let { session -> (active + archived).firstOrNull { it.id == session.habitId } },
            needingNameIsFresh = fresh,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HabitsUiState())

    /** What is wrong with [name] for habit [forId] (null for a new one), or null when it may be saved. */
    fun nameProblem(name: String, forId: String?): NameProblem? =
        HabitRules.nameProblem(name, uiState.value.active.map { it.habit }, forId)

    /**
     * The active habit other than [forId] (null for a new habit) whose reminder is at [minute], or
     * null when the minute is free. Read from the last emitted list, so the write asks again.
     */
    fun timeClash(minute: Int, forId: String?): Habit? {
        val state = uiState.value
        val holder = NudgeSchedule.clashFor(minute, state.slots, forId) ?: return null
        return state.active.firstOrNull { it.habit.id == holder.habitUuid }?.habit
    }

    /**
     * Creates a habit when [habitId] is null, otherwise renames it, and stores [minute] and
     * [snoozeMinutes] as its reminder settings, then calls [onResult] with [HabitSaveResult.Saved] and
     * the habit's id — or [HabitSaveResult.Refused] with why it stored nothing:
     * [HabitSaveProblem.TimeTaken] when another active habit holds [minute], asked of freshly read habits
     * and times before any write, or [HabitSaveProblem.Name] when the repository refuses the name. A
     * habit that no longer exists stores nothing, sends [HabitsEvent.SaveFailed] and reports
     * [HabitSaveResult.Missing]. Saving selects nothing: a caller that shows the habit it added selects
     * it with [select], from the id it is given.
     *
     * The result comes back because [nameProblem] and [timeClash] read the last emitted list, which a
     * write elsewhere can have overtaken: the caller keeps its fields until the write has landed.
     */
    fun save(
        habitId: String?,
        name: String,
        minute: Int,
        snoozeMinutes: Int,
        onResult: (HabitSaveResult) -> Unit = {},
    ) {
        viewModelScope.launch {
            // Name and minute are checked again inside the write's transaction, against what it reads.
            val before = habitId?.let { habits.byId(it) }
            val edit = if (habitId == null) {
                habits.create(name, minute, snoozeMinutes)
            } else {
                habits.edit(habitId, name, minute, snoozeMinutes)
            }
            when (edit) {
                is HabitEdit.Saved -> {
                    // A rename alone moves no reminder; anything else re-arms.
                    val sameReminder = before != null &&
                        before.reminderMinute == edit.habit.reminderMinute &&
                        before.snoozeMinutes == edit.habit.snoozeMinutes
                    if (!sameReminder) rearmNudges()
                    onResult(HabitSaveResult.Saved(edit.habit.id))
                }
                is HabitEdit.Rejected -> onResult(HabitSaveResult.Refused(HabitSaveProblem.Name(edit.problem)))
                is HabitEdit.TimeTaken -> onResult(HabitSaveResult.Refused(HabitSaveProblem.TimeTaken(edit.by)))
                // Nothing to rename and no problem with the name: the editor sheet closes and a snackbar says why.
                HabitEdit.Missing -> {
                    eventChannel.send(HabitsEvent.SaveFailed)
                    onResult(HabitSaveResult.Missing)
                }
            }
        }
    }

    /** Shows [habitId] on every tab, then calls [onSelected] once the selection is stored. */
    fun select(habitId: String, onSelected: () -> Unit = {}) {
        viewModelScope.launch {
            habits.select(habitId)
            onSelected()
        }
    }

    /** Archives [habit] and says what happened through [events]. */
    fun archive(habit: Habit) {
        viewModelScope.launch {
            val result = habits.archive(habit.id)
            val event = when (result) {
                ArchiveResult.ARCHIVED -> HabitsEvent.Archived(habit.name)
                else -> HabitsEvent.ArchiveRefused(result, habit.name)
            }
            eventChannel.send(event)
        }
    }

    /**
     * Brings [habit] back. When another active habit has taken its reminder minute meanwhile, the
     * restored habit moves to the nearest free time **before** it is unarchived and the screen says
     * so ([HabitsEvent.RestoredTimeMoved]); moved after, `HabitSync`'s reconcile would keep the older
     * habit's minute, which is often the restored one's, and move the habit the user did not touch. A
     * refused or failed restore puts the old minute back, so an archived habit keeps the time it was
     * put away with; a failed one, or one whose habit is gone, says so ([HabitsEvent.SaveFailed]), as
     * iOS does.
     */
    @Suppress("TooGenericExceptionCaught")
    fun restore(habit: Habit) {
        viewModelScope.launch {
            val result = try {
                habits.restore(habit.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                eventChannel.send(HabitsEvent.SaveFailed)
                return@launch
            }
            when (result) {
                is HabitEdit.Saved -> result.movedToMinute?.let { moved ->
                    eventChannel.send(HabitsEvent.RestoredTimeMoved(habit.name, moved))
                    rearmNudges()
                }
                is HabitEdit.Rejected -> eventChannel.send(HabitsEvent.RestoreRefused(habit.name))
                is HabitEdit.TimeTaken, HabitEdit.Missing -> eventChannel.send(HabitsEvent.SaveFailed)
            }
        }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as CheckInApplication).container
                HabitsViewModel(
                    container.habitRepository,
                    container.checkInRepository,
                    container.nudges::launchRearm,
                )
            }
        }
    }
}
