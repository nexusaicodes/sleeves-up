package com.checkin.app.ui.habits

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Primary
import com.adevinta.spark.components.buttons.Tertiary
import com.adevinta.spark.components.text.Text
import com.checkin.app.R
import com.checkin.app.data.ArchiveResult
import com.checkin.app.notify.nudge.NudgeConfig
import com.checkin.app.ui.components.screenContentPadding

/**
 * Creates a habit when [habitId] is null, otherwise edits that one: its name, reminder time and snooze
 * length through [HabitFields], then Save, the screen's one primary action. [onDone] leaves the screen;
 * it is called once a save has landed, and back without saving discards what was typed.
 *
 * A save is refused in place, with the reason under the field it is about: a name the rules refuse, or
 * a time another active habit holds, naming it. A new habit opens on the nearest free time to the
 * default, never on a taken one.
 *
 * An existing habit also offers **Archive habit**, outlined in ink like any other action rather than
 * in the error colour, since archiving destroys nothing: the record is kept, and Restore is on the
 * Archived screen. It needs no confirmation. Where it cannot happen — the habit holds the open session,
 * or it is the last active habit — the button is disabled and the reason sits beneath it. Once the
 * habit is archived, here or from anywhere else, it is no longer active, there is nothing left to edit,
 * and the screen calls [onDone]; the scaffold's snackbar says it was archived.
 */
@Composable
fun HabitEditorScreen(innerPadding: PaddingValues, viewModel: HabitsViewModel, habitId: Long?, onDone: () -> Unit) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // The form takes its initial values once, so it waits for the first list rather than opening on
    // the empty state's.
    if (uiState.loading) return
    val entry = habitId?.let { id -> uiState.active.firstOrNull { it.habit.id == id } }
    if (habitId != null && entry == null) {
        LaunchedEffect(Unit) { onDone() }
        return
    }

    val form = rememberHabitForm(
        initialName = entry?.habit?.name.orEmpty(),
        initialMinute = entry?.reminderMinute ?: uiState.freeMinute,
        initialSnoozeMinutes = entry?.snoozeMinutes ?: NudgeConfig.DEFAULT_SNOOZE_MINUTES,
        nameProblem = { viewModel.nameProblem(it, habitId) },
        timeClash = { viewModel.timeClash(it, entry?.habit?.uuid) },
        onSave = { name, minute, snooze, onResult ->
            viewModel.save(habitId, name, minute, snooze) { problem ->
                onResult(problem)
                if (problem == null) onDone()
            }
        },
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(screenContentPadding(innerPadding)),
    ) {
        HabitFields(form = form, style = HabitFieldsStyle.Editor, modifier = Modifier.fillMaxWidth())
        Spacer(modifier = Modifier.height(16.dp))
        Button.Primary(
            onClick = form::save,
            text = stringResource(R.string.habit_save),
            modifier = Modifier.fillMaxWidth(),
        )
        if (entry != null) {
            val refusal = uiState.archiveRefusal(entry.habit.id)
            // Set by the first tap, so a second before the screen closes cannot archive it again.
            var archiving by remember { mutableStateOf(false) }
            Spacer(modifier = Modifier.height(24.dp))
            Button.Tertiary(
                onClick = {
                    archiving = true
                    viewModel.archive(entry.habit) { archived -> if (!archived) archiving = false }
                },
                text = stringResource(R.string.habit_archive),
                modifier = Modifier.fillMaxWidth(),
                enabled = refusal == null && !archiving,
            )
            if (refusal != null) {
                Text(
                    text = archiveRefusalText(refusal, entry.habit.name),
                    style = SparkTheme.typography.caption,
                    color = SparkTheme.colors.onBackgroundVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

/** Why a habit cannot be archived, in the words the snackbar uses when a write refuses it. */
@Composable
private fun archiveRefusalText(refusal: ArchiveResult, name: String?): String = when (refusal) {
    ArchiveResult.RUNNING ->
        stringResource(R.string.habit_archive_running, name ?: stringResource(R.string.habit_unnamed))
    else -> stringResource(R.string.habit_archive_last)
}
