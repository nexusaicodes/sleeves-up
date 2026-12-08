package com.checkin.app.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.bottomsheet.BottomSheet
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.Check
import com.adevinta.spark.icons.LeboncoinIcons
import com.checkin.app.R
import com.checkin.app.ui.components.ActionRow
import com.checkin.app.ui.components.AppIcons
import com.checkin.app.ui.components.SCREEN_GUTTER
import com.checkin.app.ui.components.SectionDivider
import com.checkin.app.ui.habits.HabitNameRow
import com.checkin.app.ui.habits.HabitsUiState
import com.checkin.app.ui.theme.LocalAppTypography
import kotlinx.coroutines.launch

/**
 * What the [HabitSwitcher] opens: Spark's modal bottom sheet, in its own shape, colours and drag
 * handle, listing the active habits by name with a check on the one every tab is showing. A tap on a
 * habit calls [onSelect] and closes the sheet, staying on the current tab; **Manage habits** below
 * them calls [onManage], which opens the Habits screen. [onDismiss] runs once the sheet has closed,
 * however it closed.
 *
 * Names only, in creation order, like every list of habits: nothing beside a name measures it.
 * Never shown while a session runs — the switcher is locked then and opens nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HabitSwitcherSheet(
    state: HabitsUiState,
    onSelect: (habitId: Long) -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    // Slides the sheet away, then reports it closed, so it leaves the way a drag or a scrim tap does.
    val close: () -> Unit = {
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }

    BottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = SCREEN_GUTTER, end = SCREEN_GUTTER, bottom = 8.dp),
        ) {
            Text(
                text = stringResource(R.string.habit_switcher_sheet_title),
                style = LocalAppTypography.current.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(modifier = Modifier.height(12.dp))
            state.active.forEach { entry ->
                HabitNameRow(
                    habit = entry.habit,
                    onClick = {
                        onSelect(entry.habit.id)
                        close()
                    },
                    onClickLabel = stringResource(R.string.habit_select),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    // Every row reserves the check's width, so the names line up.
                    Box(modifier = Modifier.size(CHECK_SLOT), contentAlignment = Alignment.CenterStart) {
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
            SectionDivider()
            ActionRow(
                label = stringResource(R.string.habits_manage),
                icon = AppIcons.ChevronEnd,
                contentDescription = null,
                onClick = {
                    // The sheet slides away first, so the Habits screen opens behind a closed sheet.
                    scope.launch { sheetState.hide() }.invokeOnCompletion {
                        onDismiss()
                        onManage()
                    }
                },
            )
        }
    }
}

/** A 24dp icon and the 12dp gap beside it. */
private val CHECK_SLOT = 36.dp
