package com.checkin.app.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.bottomsheet.BottomSheet
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.icons.Check
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.icons.PenOutline
import com.adevinta.spark.icons.Plus
import com.checkin.app.R
import com.checkin.app.ui.components.AppIconButton
import com.checkin.app.ui.components.RowGroup
import com.checkin.app.ui.components.SCREEN_GUTTER
import com.checkin.app.ui.components.SettingRow
import com.checkin.app.ui.components.SheetHeader
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.habits.HabitNameRow
import com.checkin.app.ui.habits.HabitsUiState
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * What the [HabitSwitcher] opens: Spark's modal bottom sheet, in its own shape, colours and drag
 * handle, titled **Habits** ([SheetHeader]) and listing the active habits by name, each a [RowGroup]
 * tile, with a check on the one every tab is showing, and beside each a tile of its own with a pencil,
 * **Edit habit** to a screen reader, and after them a last row, a plus and **New habit**. A tap on a
 * habit calls [onSelect] and closes the sheet, staying on the current tab; its pencil slides the sheet
 * away and calls [onEdit], which opens that habit's editor over the tab; New habit slides it away and
 * calls [onAdd], which opens the editor empty. [onDismiss] runs once the sheet has closed, however it closed. Archived habits and
 * the Habits screen are reached from Settings.
 *
 * Names only, in creation order, like every list of habits: nothing beside a name measures it.
 * Never shown while a session runs — the switcher is locked then and opens nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HabitSwitcherSheet(
    state: HabitsUiState,
    onSelect: (habitId: String) -> Unit,
    onEdit: (habitId: String) -> Unit,
    onAdd: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    // Slides the sheet away, then reports it closed and does [then], so what follows opens behind a
    // closed sheet, as a drag or a scrim tap leaves it; not once the sheet has left the screen, its
    // scope cancelled, as a session started from the widget makes it.
    val closeThen: (then: () -> Unit) -> Unit = { then ->
        scope.launch { sheetState.hide() }.invokeOnCompletion {
            if (scope.isActive) {
                onDismiss()
                then()
            }
        }
    }
    val editLabel = stringResource(R.string.habit_edit)

    BottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = SCREEN_GUTTER, end = SCREEN_GUTTER, bottom = Spacing.S),
        ) {
            SheetHeader(title = stringResource(R.string.habits_section))
            Spacer(modifier = Modifier.height(Spacing.S))
            RowGroup {
                state.active.forEach { entry ->
                    row(
                        trailing = {
                            AppIconButton(
                                icon = LeboncoinIcons.PenOutline,
                                contentDescription = editLabel,
                                onClick = { closeThen { onEdit(entry.habit.id) } },
                            )
                        },
                    ) {
                        HabitNameRow(
                            habit = entry.habit,
                            onClick = {
                                onSelect(entry.habit.id)
                                closeThen {}
                            },
                            onClickLabel = stringResource(R.string.habit_select),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            // Every row reserves the check's width, so the names line up.
                            Box(modifier = Modifier.width(CHECK_SLOT), contentAlignment = Alignment.CenterStart) {
                                if (entry.habit.id == state.selected?.id) {
                                    Icon(
                                        sparkIcon = LeboncoinIcons.Check,
                                        contentDescription = stringResource(R.string.habit_selected),
                                        tint = SparkTheme.colors.main,
                                    )
                                }
                            }
                        }
                    }
                }
                // Last, under the thumb and in the habits' own column: adding is one more row of them.
                row {
                    SettingRow(
                        icon = LeboncoinIcons.Plus,
                        label = stringResource(R.string.habit_new),
                        value = null,
                        onClickLabel = null,
                        onClick = { closeThen(onAdd) },
                    )
                }
            }
        }
    }
}

/** A 24dp icon and the 12dp gap beside it. */
private val CHECK_SLOT = 36.dp
