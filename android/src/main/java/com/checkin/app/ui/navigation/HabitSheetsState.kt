package com.checkin.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.checkin.app.data.local.Habit
import com.checkin.app.ui.habits.HabitEditorSheet
import com.checkin.app.ui.habits.HabitsUiState
import com.checkin.app.ui.habits.HabitsViewModel

/** Which of the sheets over a tab are up: the switcher's, and the editor it opens. */
@Stable
internal class HabitSheetsState(
    switchingState: MutableState<Boolean>,
    editingIdState: MutableState<String?>,
    addingState: MutableState<Boolean>,
) {
    /** Whether the switcher's sheet is asked for. */
    var switching by switchingState

    /** The habit whose editor is open, by the sheet's pencil. */
    var editingId by editingIdState

    /** Whether the editor is open on a new habit. */
    var adding by addingState
}

/**
 * The sheets' state, each part saved across a rotation. A session starting under the switcher's sheet
 * ([running] is its habit) closes it, and it stays closed when the session ends.
 */
@Composable
internal fun rememberHabitSheetsState(running: Habit?): HabitSheetsState {
    val switching = rememberSaveable { mutableStateOf(false) }
    val editingId = rememberSaveable { mutableStateOf<String?>(null) }
    val adding = rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(running) {
        if (running != null) switching.value = false
    }
    return remember(switching, editingId, adding) { HabitSheetsState(switching, editingId, adding) }
}

/** The switcher's sheet, over a tab ([onTab]) and never while a session runs, and the habit editor over that. */
@Composable
internal fun HabitSheets(state: HabitSheetsState, habits: HabitsUiState, viewModel: HabitsViewModel, onTab: Boolean) {
    if (state.switching && habits.running == null && onTab) {
        HabitSwitcherSheet(
            state = habits,
            onSelect = { viewModel.select(it) },
            onEdit = { state.editingId = it },
            onAdd = { state.adding = true },
            onDismiss = { state.switching = false },
        )
    }
    val editingId = state.editingId
    if (state.adding || editingId != null) {
        // Keyed by whose it is, so each opening starts from that habit's stored values. A habit
        // added here is shown, since this is where the shown habit is picked.
        key(editingId) {
            HabitEditorSheet(
                state = habits,
                viewModel = viewModel,
                habitId = editingId,
                selectsNew = true,
                onDismiss = {
                    state.adding = false
                    state.editingId = null
                },
            )
        }
    }
}
