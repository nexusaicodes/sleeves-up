package com.checkin.app.ui.habits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.text.Text
import com.checkin.app.R
import com.checkin.app.data.local.Habit
import com.checkin.app.ui.components.LocalRowInset
import com.checkin.app.ui.components.RowGroup
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.screenContentPadding

/**
 * The archived habits, each with a way back: a note that they keep their records and send no
 * reminders, then each one's name beside **Restore**, a tile apiece. A habit restored onto a reminder time another
 * active habit has taken meanwhile moves to the nearest free one, and the scaffold's snackbar says
 * where. Names only, in creation order, like every list of habits.
 *
 * Reached from the Habits screen's Archived row, which shows only while something is archived; once
 * the last one is restored there is nothing left here, and the screen calls [onEmpty].
 */
@Composable
fun ArchivedHabitsScreen(innerPadding: PaddingValues, viewModel: HabitsViewModel, onEmpty: () -> Unit) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    if (!uiState.loading && uiState.archived.isEmpty()) {
        LaunchedEffect(Unit) { onEmpty() }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = screenContentPadding(innerPadding),
        verticalArrangement = Arrangement.spacedBy(Spacing.L),
    ) {
        item {
            Text(
                text = stringResource(R.string.habits_archived_note),
                style = SparkTheme.typography.caption,
                color = SparkTheme.colors.onBackgroundVariant,
            )
        }
        item {
            // Untitled: the screen's own title already names these rows.
            RowGroup {
                uiState.archived.forEach { habit ->
                    row { ArchivedRow(habit = habit, onRestore = { viewModel.restore(habit) }) }
                }
            }
        }
    }
}

@Composable
private fun ArchivedRow(habit: Habit, onRestore: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = LocalRowInset.current, end = LocalRowInset.current / 2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = habit.name ?: stringResource(R.string.habit_unnamed),
            style = SparkTheme.typography.body2,
            modifier = Modifier.weight(1f),
        )
        Button.Ghost(onClick = onRestore, text = stringResource(R.string.habit_restore))
    }
}
