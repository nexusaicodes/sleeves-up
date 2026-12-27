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

/** Which of the sheets over a tab are up: the switcher's, and the editor it opens. */
@Stable
internal class HabitSheetsState(switchingState: MutableState<Boolean>, addingState: MutableState<Boolean>) {
    /** Whether the switcher's sheet is asked for. */
    var switching by switchingState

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
    val adding = rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(running) {
        if (running != null) switching.value = false
    }
    return remember(switching, adding) { HabitSheetsState(switching, adding) }
}

/**
 * The switcher's sheet, over a tab ([onTab]) and never while a session runs, and the editor on a new
 * habit over the tab. [onManage] opens the Habits screen, once the switcher's sheet has closed.
 */
@Composable
internal fun HabitSheets(
    state: HabitSheetsState,
    habits: HabitsUiState,
    viewModel: HabitsViewModel,
    onTab: Boolean,
    onManage: () -> Unit,
) {
    if (state.switching && habits.running == null && onTab) {
        HabitSwitcherSheet(
            state = habits,
            onSelect = { viewModel.select(it) },
            onAdd = { state.adding = true },
            onManage = onManage,
            onDismiss = { state.switching = false },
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
}
