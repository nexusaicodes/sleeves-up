package com.checkin.app.ui.habits

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalResources
import com.adevinta.spark.components.snackbars.SnackbarHostState
import com.checkin.app.R
import com.checkin.app.ui.theme.LocalTimePatterns
import com.checkin.app.util.TimeFormat

/**
 * Shows each [HabitsEvent] in [snackbarHostState]. Composed by the nav scaffold rather than by a habit
 * sheet, because an archive and a restore each close the sheet they were asked for in before they write.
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
                is HabitsEvent.Restored -> event.name?.let { resources.getString(R.string.habit_restored, it) }
                    ?: resources.getString(R.string.habit_restored_unnamed)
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
