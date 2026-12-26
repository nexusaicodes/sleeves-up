package com.checkin.app.ui.habits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Tertiary
import com.adevinta.spark.components.snackbars.SnackbarHostState
import com.adevinta.spark.icons.BoxOutline
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.icons.Plus
import com.checkin.app.R
import com.checkin.app.ui.components.ActionRow
import com.checkin.app.ui.components.AppIcons
import com.checkin.app.ui.components.RowGroup
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.screenContentPadding
import com.checkin.app.ui.theme.LocalTimePatterns
import com.checkin.app.util.TimeFormat

/**
 * Where habits are managed, and nothing else: each active habit's name and reminder time, opening its
 * editor sheet ([HabitEditorSheet]); a way to add one, opening the sheet empty; and, while any habit is
 * archived, a row counting them that leads to the Archived screen ([onOpenArchived]). Switching is not
 * done here — the top bar's sheet does that — so no row carries the selection.
 *
 * It lists habits and **compares none of them** — no figure sits beside a name, because a count or
 * a total next to each row is a ranking of the user's habits, which this app never makes. Their
 * records are on the other tabs, one habit at a time. The Archived row's count is of archived habits,
 * a fact about the list, beside no habit's name.
 */
@Composable
fun HabitsScreen(innerPadding: PaddingValues, viewModel: HabitsViewModel, onOpenArchived: () -> Unit) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val editLabel = stringResource(R.string.habit_edit)
    // Whose editor sheet is up: an existing habit's row id, or a new habit while adding.
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = screenContentPadding(innerPadding),
        verticalArrangement = Arrangement.spacedBy(Spacing.L),
    ) {
        if (uiState.active.isNotEmpty()) {
            item {
                // Untitled: the screen's title already says Habits.
                RowGroup {
                    uiState.active.forEach { entry ->
                        row {
                            ActionRow(
                                label = entry.habit.name ?: stringResource(R.string.habit_unnamed),
                                icon = AppIcons.ChevronEnd,
                                contentDescription = null,
                                value = reminderTimeSummary(entry.reminderMinute),
                                onClickLabel = editLabel,
                                onClick = {
                                    adding = false
                                    editingId = entry.habit.id
                                },
                            )
                        }
                    }
                }
            }
        }
        item {
            // An action rather than one more row, so it reads apart from the habits above it.
            Button.Tertiary(
                onClick = {
                    editingId = null
                    adding = true
                },
                text = stringResource(R.string.habit_new),
                modifier = Modifier.fillMaxWidth(),
                icon = LeboncoinIcons.Plus,
            )
        }
        if (uiState.archived.isNotEmpty()) {
            item {
                RowGroup {
                    row {
                        ActionRow(
                            label = stringResource(R.string.habits_archived_section),
                            icon = AppIcons.ChevronEnd,
                            contentDescription = null,
                            value = pluralStringResource(
                                R.plurals.habits_archived_count,
                                uiState.archived.size,
                                uiState.archived.size,
                            ),
                            leadingIcon = LeboncoinIcons.BoxOutline,
                            onClick = onOpenArchived,
                        )
                    }
                }
            }
        }
    }

    if (adding || editingId != null) {
        // Keyed by whose it is, so each opening starts from that habit's stored values.
        key(editingId) {
            HabitEditorSheet(
                state = uiState,
                viewModel = viewModel,
                habitId = editingId,
                onDismiss = {
                    adding = false
                    editingId = null
                },
            )
        }
    }
}

/**
 * Shows each [HabitsEvent] in [snackbarHostState]. Composed by the nav scaffold rather than by a habit
 * screen, because the write that sends one often ends that screen: an archive closes the editor sheet,
 * and the last restore closes the Archived screen.
 */
@Composable
internal fun HabitEventSnackbars(viewModel: HabitsViewModel, snackbarHostState: SnackbarHostState) {
    // Resources rather than captured strings: each message takes the event's own name, which no
    // `stringResource` read ahead of the event can know.
    val resources = LocalResources.current
    val patterns = LocalTimePatterns.current
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            val unnamed = resources.getString(R.string.habit_unnamed)
            val message = when (event) {
                is HabitsEvent.Archived -> event.name?.let { resources.getString(R.string.habit_archived, it) }
                    ?: resources.getString(R.string.habit_archived_unnamed)
                // The one refusal: the habit holds the open session.
                is HabitsEvent.ArchiveRefused -> resources.getString(
                    R.string.habit_archive_running,
                    event.name ?: unnamed,
                )
                is HabitsEvent.RestoreRefused -> resources.getString(
                    R.string.habit_restore_duplicate,
                    event.name ?: unnamed,
                )
                is HabitsEvent.RestoredTimeMoved -> {
                    val time = TimeFormat.timeOfDay(event.minute, patterns)
                    event.name?.let { resources.getString(R.string.habit_restored_time_moved, it, time) }
                        ?: resources.getString(R.string.habit_restored_time_moved_unnamed, time)
                }
                HabitsEvent.SaveFailed -> resources.getString(R.string.habit_save_failed)
            }
            snackbarHostState.showSnackbar(message)
        }
    }
}
