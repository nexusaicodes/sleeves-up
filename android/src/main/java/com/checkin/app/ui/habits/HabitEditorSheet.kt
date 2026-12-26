package com.checkin.app.ui.habits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.bottomsheet.BottomSheet
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Primary
import com.adevinta.spark.components.buttons.Tertiary
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.BoxOutline
import com.adevinta.spark.icons.Check
import com.adevinta.spark.icons.LeboncoinIcons
import com.checkin.app.R
import com.checkin.app.data.ArchiveResult
import com.checkin.app.notify.nudge.NudgeConfig
import com.checkin.app.ui.components.SCREEN_GUTTER
import com.checkin.app.ui.components.SheetHeader
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.cyclingHabitExample
import com.checkin.app.ui.components.dismissKeyboardOnTap
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Creates a habit when [habitId] is null, otherwise edits that one, in Spark's modal bottom sheet over
 * the Habits screen or, from the top bar's sheet, over the tab, titled **Edit Habit** or **New Habit** ([SheetHeader]): the name in a labelled
 * field with its character count ([HabitFields] in its sheet style, with the cycling example standing
 * in while it is empty), the reminder time and snooze length as value rows beneath,
 * and one row of actions at the bottom — **Save** at the end, and for an existing habit **Archive** at
 * the start. [onDismiss] runs once the sheet has closed, however it closed. A save that
 * lands closes it; a drag, a scrim tap or back closes it and discards what was typed. A habit it
 * creates is shown on every tab when [selectsNew].
 *
 * A save is refused in place, with the reason under the field it is about: a name the rules refuse, or
 * a time another active habit holds, naming it. A new habit opens on the nearest free time to the
 * default, never on a taken one.
 *
 * **Save** is the primary button with a check. **Archive** is the outlined button with the
 * archive box, in ink, never the error colour, since archiving destroys nothing: the record is kept,
 * and Restore is on the Archived screen. It needs no confirmation. Where
 * it cannot happen — the habit holds the open session — it stays
 * enabled, and a tap archives nothing and says why in a line above the actions. Otherwise a tap
 * slides the sheet away and then archives, and the scaffold's snackbar says it was archived (or, if
 * the write refuses it after all, why not). A habit archived from anywhere else is no longer active,
 * there is nothing left to edit, and the sheet closes.
 *
 * The sheet keeps the focused name above the keyboard: Spark's sheet pads its content by
 * `BottomSheetDefaults.windowInsets`, the safe drawing area, which includes the IME, and the content
 * scrolls when the two do not fit.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HabitEditorSheet(
    state: HabitsUiState,
    viewModel: HabitsViewModel,
    habitId: String?,
    onDismiss: () -> Unit,
    selectsNew: Boolean = false,
) {
    // The form takes its initial values once, so it waits for the first list rather than opening on
    // the empty state's.
    if (state.loading) return
    // The habit as the sheet opened on it, which the sheet keeps drawing while it slides away after
    // the habit has gone from the list.
    val entry = remember(habitId) { habitId?.let { id -> state.active.firstOrNull { it.habit.id == id } } }
    if (habitId != null && entry == null) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    // Slides the sheet away, then reports it closed, so it leaves the way a drag or a scrim tap does.
    // Not once the sheet has left the screen, its scope cancelled: whatever took it away has closed it,
    // and a save landing later must not close an editor opened since.
    val close: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch { sheetState.hide() }.invokeOnCompletion { if (scope.isActive) onDismiss() }
        }
    }
    if (entry != null && state.active.none { it.habit.id == entry.habit.id }) {
        LaunchedEffect(Unit) { close() }
    }

    val form = rememberHabitForm(
        initialName = entry?.habit?.name.orEmpty(),
        initialMinute = entry?.reminderMinute ?: state.freeMinute,
        initialSnoozeMinutes = entry?.snoozeMinutes ?: NudgeConfig.DEFAULT_SNOOZE_MINUTES,
        nameProblem = { viewModel.nameProblem(it, habitId) },
        timeClash = { viewModel.timeClash(it, entry?.habit?.id) },
        onSave = { name, minute, snooze, onResult ->
            // Once the sheet is sliding away, a further Save writes nothing: the first has landed.
            if (closing) {
                onResult(null)
            } else {
                viewModel.save(habitId, name, minute, snooze) { result ->
                    onResult(result.problem)
                    if (result is HabitSaveResult.Saved && habitId == null && selectsNew) {
                        viewModel.select(result.habitId)
                    }
                    if (result.problem == null) close()
                }
            }
        },
    )
    val example = cyclingHabitExample()

    BottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .dismissKeyboardOnTap()
                .verticalScroll(rememberScrollState())
                .padding(start = SCREEN_GUTTER, end = SCREEN_GUTTER, bottom = Spacing.S),
        ) {
            SheetHeader(
                title = stringResource(
                    if (entry == null) R.string.habit_editor_new_title else R.string.habit_editor_edit_title,
                ),
            )
            Spacer(modifier = Modifier.height(Spacing.S))
            HabitFields(
                form = form,
                style = HabitFieldsStyle.Sheet(placeholder = stringResource(example.nameRes)),
                modifier = Modifier.fillMaxWidth(),
            )
            // A wider step than the field's, so the actions read apart from what they act on.
            Spacer(modifier = Modifier.height(Spacing.Xl))
            if (entry == null) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button.Primary(
                        onClick = form::save,
                        text = stringResource(R.string.habit_save),
                        icon = LeboncoinIcons.Check,
                    )
                }
            } else {
                ExistingHabitActions(
                    entry = entry,
                    refusal = state.archiveRefusal(entry.habit.id),
                    // The sheet slides away first and the habit is archived once it has gone, so the
                    // snackbar that follows is never under the sheet's scrim. Nothing is archived once
                    // a save has started closing the sheet.
                    onArchive = {
                        if (!closing) {
                            closing = true
                            scope.launch { sheetState.hide() }.invokeOnCompletion {
                                onDismiss()
                                viewModel.archive(entry.habit)
                            }
                        }
                    },
                    onSave = form::save,
                )
            }
        }
    }
}

/**
 * An existing habit's action row, Archive at the start and Save at the end, under the line that
 * explains a refused archive. [refusal] is why the habit cannot be archived as last listed; the line
 * shows it only after a tap on Archive, and only while it still holds.
 */
@Composable
private fun ExistingHabitActions(
    entry: HabitEntry,
    refusal: ArchiveResult?,
    onArchive: () -> Unit,
    onSave: () -> Unit,
) {
    // Set by the first tap, so a second before the sheet closes cannot archive it again.
    var archiving by remember { mutableStateOf(false) }
    // Whether Archive has been tapped while refused, which is what shows the reason.
    var explaining by remember { mutableStateOf(false) }
    if (explaining && refusal != null) {
        Text(
            text = archiveRefusalText(entry.habit.name),
            style = SparkTheme.typography.caption,
            color = SparkTheme.colors.onBackgroundVariant,
            // Appears in answer to a tap, so TalkBack reads it out rather than leaving it to be found.
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Spacer(modifier = Modifier.height(Spacing.S))
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button.Tertiary(
            onClick = {
                when {
                    refusal != null -> explaining = true
                    !archiving -> {
                        archiving = true
                        onArchive()
                    }
                }
            },
            text = stringResource(R.string.habit_archive),
            icon = LeboncoinIcons.BoxOutline,
        )
        Button.Primary(onClick = onSave, text = stringResource(R.string.habit_save), icon = LeboncoinIcons.Check)
    }
}

/**
 * Why a habit cannot be archived, in the words the snackbar uses when a write refuses it. The one
 * refusal is [ArchiveResult.RUNNING]: the habit holds the open session.
 */
@Composable
private fun archiveRefusalText(name: String?): String =
    stringResource(R.string.habit_archive_running, name ?: stringResource(R.string.habit_unnamed))
