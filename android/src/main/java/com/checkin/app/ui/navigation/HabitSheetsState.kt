package com.checkin.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.checkin.app.data.local.Habit
import com.checkin.app.ui.habits.HabitEditorSheet
import com.checkin.app.ui.habits.HabitsUiState
import com.checkin.app.ui.habits.HabitsViewModel

/** Which of the sheets over a tab are up: the switcher's, the archived habits', and the editor. */
@Stable
internal class HabitSheetsState(
    switchingState: MutableState<Boolean>,
    archivedState: MutableState<Boolean>,
    addingState: MutableState<Boolean>,
    editingState: MutableState<String?>,
) {
    /** Whether the switcher's sheet is asked for. */
    var switching by switchingState

    /** Whether the archived habits' sheet is asked for. */
    var archived by archivedState

    /** Whether the editor is open on a new habit. */
    var adding by addingState

    /** The habit the editor is open on, or null. */
    var editingId by editingState
}

/**
 * The sheets' state, each part saved across a rotation. A session starting under the switcher's or the
 * archived habits' sheet ([running] is its habit) closes it, and it stays closed when the session ends.
 */
@Composable
internal fun rememberHabitSheetsState(running: Habit?): HabitSheetsState {
    val switching = rememberSaveable { mutableStateOf(false) }
    val archived = rememberSaveable { mutableStateOf(false) }
    val adding = rememberSaveable { mutableStateOf(false) }
    val editingId = rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(running) {
        if (running != null) {
            switching.value = false
            archived.value = false
        }
    }
    return remember(switching, archived, adding, editingId) {
        HabitSheetsState(switching, archived, adding, editingId)
    }
}

/**
 * The switcher's sheet and the archived habits', over a tab ([onTab]) and never while a session runs,
 * and the editor over the tab, on a new habit or an existing one.
 */
@Composable
internal fun HabitSheets(state: HabitSheetsState, habits: HabitsUiState, viewModel: HabitsViewModel, onTab: Boolean) {
    val unlocked = habits.running == null && onTab
    if (state.switching && unlocked) {
        HabitSwitcherSheet(
            state = habits,
            onSelect = { viewModel.select(it) },
            onEdit = { state.editingId = it },
            onAdd = { state.adding = true },
            onArchived = { state.archived = true },
            onDismiss = { state.switching = false },
        )
    }
    if (state.archived && unlocked && !habits.loading) {
        ArchivedHabitsSheet(
            archived = habits.archived,
            onRestore = { viewModel.restore(it) },
            onDismiss = { state.archived = false },
        )
    }
    if (state.adding) {
        // A habit added here is shown, since this is where the shown habit is picked.
        HabitEditorSheet(
            state = habits,
            viewModel = viewModel,
            habitId = null,
            selectsNew = true,
            onDismiss = { state.adding = false },
        )
    }
    state.editingId?.let { habitId ->
        HabitEditorSheet(
            state = habits,
            viewModel = viewModel,
            habitId = habitId,
            onDismiss = { state.editingId = null },
        )
    }
}
