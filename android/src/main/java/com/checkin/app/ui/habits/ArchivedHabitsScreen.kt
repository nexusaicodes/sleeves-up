package com.checkin.app.ui.habits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.ROW_VERTICAL_PADDING
import com.checkin.app.ui.components.RowGroup
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.screenContentPadding

/**
 * The archived habits, each with a way back: a note that they keep their records and send no
 * reminders, then each one's name beside **Restore**, a tile apiece. A habit restored onto a reminder time another
 * active habit has taken meanwhile moves to the nearest free one, and the scaffold's snackbar says
 * where. Names only, in creation order, like every list of habits.
 *
 * Reached from the Habits screen's Archived row, which shows only while something is archived, and from
 * Check-In while every habit is. It calls [onDone] once the last one is restored, when there is nothing
 * left here, and once the first is restored with none active, which is what it was opened for.
 */
@Composable
fun ArchivedHabitsScreen(innerPadding: PaddingValues, viewModel: HabitsViewModel, onDone: () -> Unit) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    if (!uiState.loading && uiState.archived.isEmpty()) {
        LaunchedEffect(Unit) { onDone() }
    }
    var sawNoneActive by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(uiState.loading, uiState.noneActive) {
        when {
            uiState.loading -> Unit
            uiState.noneActive -> sawNoneActive = true
            sawNoneActive -> onDone()
        }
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

/**
 * One archived habit: its name, padded like any row's text so a long one wraps inside the row, and
 * **Restore** at the end. The row is [MIN_TOUCH_TARGET] tall at least; Restore's end inset is
 * [RESTORE_END_INSET], which with the ghost button's own inner padding (about 3) ends its label about
 * 15 in from the tile's edge, within a dp of every other row's trailing content at 16.
 */
@Composable
private fun ArchivedRow(habit: Habit, onRestore: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MIN_TOUCH_TARGET)
            .padding(start = LocalRowInset.current, end = RESTORE_END_INSET),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = habit.name ?: stringResource(R.string.habit_unnamed),
            style = SparkTheme.typography.body2,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = ROW_VERTICAL_PADDING),
        )
        Button.Ghost(onClick = onRestore, text = stringResource(R.string.habit_restore))
    }
}

/** The row's end inset beside a ghost button: the spacing token nearest 16 less the button's own inner padding. */
private val RESTORE_END_INSET = Spacing.M
