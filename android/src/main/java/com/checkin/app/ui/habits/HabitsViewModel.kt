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
import com.checkin.app.notify.nudge.ReminderSettings
import com.checkin.app.notify.nudge.ReminderSlot
import com.checkin.app.notify.nudge.chooseReminder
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
    /** The habit every screen is showing; null when no habit is active and the setup page is owed. */
    val selected: Habit? = null,
    /** The habit with the open session, which locks the switcher to it; null when none is open. */
    val running: Habit? = null,
    /**
     * Whether [needingName] has never held a session: a fresh install's seed, which first run may
     * swap for an account's habits by signing in.
     */
    val needingNameIsFresh: Boolean = false,
) {
    /** The first active habit still owed a name — what the first-run naming step asks about. */
    val needingName: HabitEntry? get() = active.firstOrNull { it.habit.name == null }

    /** Every active habit's reminder minute, which no other active habit may take. */
    val slots: List<ReminderSlot> get() = active.map { ReminderSlot(it.habit.uuid, it.reminderMinute) }

    /** The time a new habit opens on: the nearest free step to the default, so it never starts out taken. */
    val freeMinute: Int get() = NudgeSchedule.freeMinute(NudgeSchedule.DEFAULT_MINUTE, slots)

    /**
     * Why [habitId] cannot be archived as last listed — it holds the open session — or null when it
     * can. The repository asks again at the write.
     */
    fun archiveRefusal(habitId: Long): ArchiveResult? = HabitWrites.archiveRefusal(habitId, running?.id)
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
    data class Saved(val habitId: Long) : HabitSaveResult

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
 * Every reminder setting of an existing habit goes through [chooseReminder], and every name through
 * [HabitRules] — checked here so the editor can say what is wrong before anything is written, and
 * again in [HabitRepository] at the write, since another write can land between the two. **No two active
 * habits share a reminder minute**: [timeClash] answers the screens from the last emitted list, and
 * [save] asks again of freshly read habits and times before it writes anything. A restore that would
 * land on a taken minute moves the restored habit first ([restore]); `HabitSync`'s reconcile repairs
 * whatever gets past both.
 */
class HabitsViewModel(
    private val habits: HabitRepository,
    repository: CheckInRepository,
    private val reminderSettings: ReminderSettings,
    /** Launches the nudge re-arm off the main thread; see [chooseReminder]. */
    private val rearmNudges: () -> Unit,
) : ViewModel() {

    private val eventChannel = Channel<HabitsEvent>(Channel.BUFFERED)
    val events: Flow<HabitsEvent> = eventChannel.receiveAsFlow()

    // Shared with the selection below, so each table is observed once.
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
        habits.selectionFlow(activeSession = activeSession, activeHabits = activeHabits),
        activeSession,
        // Re-reads every reminder setting when one changes: SharedPreferences has no flow of its own.
        reminderSettings.changes(),
    ) { (active, fresh), archived, selected, open, _ ->
        HabitsUiState(
            loading = false,
            active = active.map {
                HabitEntry(it, reminderSettings.reminderMinute(it.uuid), reminderSettings.snoozeMinutes(it.uuid))
            },
            archived = archived,
            selected = selected,
            running = open?.let { session -> active.firstOrNull { it.id == session.habitId } },
            needingNameIsFresh = fresh,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HabitsUiState())

    /** What is wrong with [name] for habit [forId] (null for a new one), or null when it may be saved. */
    fun nameProblem(name: String, forId: Long?): NameProblem? =
        HabitRules.nameProblem(name, uiState.value.active.map { it.habit }, forId)

    /**
     * The active habit other than [forUuid] (null for a new habit) whose reminder is at [minute], or
     * null when the minute is free. Read from the last emitted list, so [save] asks again at the write.
     */
    fun timeClash(minute: Int, forUuid: String?): Habit? {
        val state = uiState.value
        val holder = NudgeSchedule.clashFor(minute, state.slots, forUuid) ?: return null
        return state.active.firstOrNull { it.habit.uuid == holder.habitUuid }?.habit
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
    fun save(habitId: Long?, name: String, minute: Int, snoozeMinutes: Int, onResult: (HabitSaveResult) -> Unit = {}) {
        viewModelScope.launch {
            // A rename of a habit that is gone skips the time check and is reported missing below.
            val forUuid = habitId?.let { habits.byId(it)?.uuid }
            if (habitId == null || forUuid != null) {
                val active = habits.activeHabits()
                val slots = active.map { ReminderSlot(it.uuid, reminderSettings.reminderMinute(it.uuid)) }
                NudgeSchedule.clashFor(minute, slots, forUuid)?.let { holder ->
                    val by = active.first { it.uuid == holder.habitUuid }
                    return@launch onResult(HabitSaveResult.Refused(HabitSaveProblem.TimeTaken(by)))
                }
            }
            val edit = if (habitId == null) habits.create(name) else habits.rename(habitId, name)
            val saved = when (edit) {
                is HabitEdit.Saved -> edit.habit
                is HabitEdit.Rejected -> return@launch onResult(
                    HabitSaveResult.Refused(HabitSaveProblem.Name(edit.problem)),
                )
                // Nothing to rename and no problem with the name: the editor sheet closes and a snackbar says why.
                HabitEdit.Missing -> {
                    eventChannel.send(HabitsEvent.SaveFailed)
                    return@launch onResult(HabitSaveResult.Missing)
                }
            }
            if (habitId == null) {
                // Stored outright and re-armed unconditionally: a new habit is a new band whatever
                // its settings, and the re-arm the insert itself triggers may have read the prefs
                // before these writes landed.
                reminderSettings.setReminderMinute(saved.uuid, minute)
                reminderSettings.setSnoozeMinutes(saved.uuid, snoozeMinutes)
                rearmNudges()
            } else {
                reminderSettings.chooseReminder(saved.uuid, minute, snoozeMinutes, rearmNudges)
            }
            onResult(HabitSaveResult.Saved(saved.id))
        }
    }

    /** Shows [habitId] on every tab, then calls [onSelected] once the selection is stored. */
    fun select(habitId: Long, onSelected: () -> Unit = {}) {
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
            val stored = reminderSettings.reminderMinute(habit.uuid)
            var moved: Int? = null
            val result = try {
                val slots = habits.activeHabits().map {
                    ReminderSlot(it.uuid, reminderSettings.reminderMinute(it.uuid))
                }
                moved = NudgeSchedule.clashFor(stored, slots, habit.uuid)
                    ?.let { NudgeSchedule.freeMinute(stored, slots, habit.uuid) }
                moved?.let { reminderSettings.setReminderMinute(habit.uuid, it) }
                habits.restore(habit.id)
            } catch (e: CancellationException) {
                moved?.let { reminderSettings.setReminderMinute(habit.uuid, stored) }
                throw e
            } catch (_: Exception) {
                moved?.let { reminderSettings.setReminderMinute(habit.uuid, stored) }
                eventChannel.send(HabitsEvent.SaveFailed)
                return@launch
            }
            when (result) {
                is HabitEdit.Saved -> {
                    if (moved != null) {
                        eventChannel.send(HabitsEvent.RestoredTimeMoved(habit.name, moved))
                        rearmNudges()
                    }
                }
                is HabitEdit.Rejected -> {
                    moved?.let { reminderSettings.setReminderMinute(habit.uuid, stored) }
                    eventChannel.send(HabitsEvent.RestoreRefused(habit.name))
                }
                HabitEdit.Missing -> {
                    moved?.let { reminderSettings.setReminderMinute(habit.uuid, stored) }
                    eventChannel.send(HabitsEvent.SaveFailed)
                }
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
                    container.reminderSettings,
                    container.nudges::launchRearm,
                )
            }
        }
    }
}
