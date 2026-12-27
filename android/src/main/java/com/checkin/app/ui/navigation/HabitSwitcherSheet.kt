package com.checkin.app.ui.navigation

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.bottomsheet.BottomSheet
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Tertiary
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.icons.IconSize
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.CircleCheckFill
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.icons.Plus
import com.checkin.app.R
import com.checkin.app.ui.components.HAIRLINE
import com.checkin.app.ui.components.LocalRowInset
import com.checkin.app.ui.components.SCREEN_GUTTER
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.habits.HabitNameRow
import com.checkin.app.ui.habits.HabitsUiState
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * What the [HabitSwitcher] opens: Spark's modal bottom sheet, in its own shape, colours and drag
 * handle, holding one outlined card of the active habits by name, a filled tick at the end of the one
 * every tab is showing, and a last row, a plus and **New habit**; below the card, **Manage habits**.
 * It shows no title, and a screen reader hears the sheet as **Habits**. A tap on a habit calls
 * [onSelect] and closes the sheet, staying on the current tab; New habit slides the sheet away and
 * calls [onAdd], which opens the editor empty over the tab; Manage habits slides it away and calls
 * [onManage], which opens the Habits screen, where a habit is edited and the archived ones are.
 * [onDismiss] runs once the sheet has closed, however it closed.
 *
 * Names only, in creation order, like every list of habits: nothing beside a name measures it.
 * Never shown while a session runs — the switcher is locked then and opens nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HabitSwitcherSheet(
    state: HabitsUiState,
    onSelect: (habitId: String) -> Unit,
    onAdd: () -> Unit,
    onManage: () -> Unit,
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
    val sheetName = stringResource(R.string.habits_section)

    BottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .semantics { paneTitle = sheetName }
                .verticalScroll(rememberScrollState())
                .padding(start = SCREEN_GUTTER, end = SCREEN_GUTTER, bottom = Spacing.S),
        ) {
            HabitsCard(
                state = state,
                onSelect = {
                    onSelect(it)
                    closeThen {}
                },
                onAdd = { closeThen(onAdd) },
            )
            Spacer(modifier = Modifier.height(Spacing.L))
            Button.Tertiary(
                onClick = { closeThen(onManage) },
                text = stringResource(R.string.habits_manage),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** The habits and New habit as one card: an outline and no fill, its rows undivided. */
@Composable
private fun HabitsCard(state: HabitsUiState, onSelect: (habitId: String) -> Unit, onAdd: () -> Unit) {
    val shape = SparkTheme.shapes.large
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(HAIRLINE, SparkTheme.colors.outline, shape),
    ) {
        CompositionLocalProvider(LocalRowInset provides Spacing.L) {
            state.active.forEach { entry ->
                HabitNameRow(
                    habit = entry.habit,
                    onClick = { onSelect(entry.habit.id) },
                    onClickLabel = stringResource(R.string.habit_select),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    // Every row reserves the tick's size, so rows with and without it are as tall.
                    Box(modifier = Modifier.size(IconSize.Medium.size)) {
                        if (entry.habit.id == state.selected?.id) {
                            Icon(
                                sparkIcon = LeboncoinIcons.CircleCheckFill,
                                contentDescription = stringResource(R.string.habit_selected),
                                tint = SparkTheme.colors.main,
                            )
                        }
                    }
                }
            }
            // Last, under the thumb: adding is one more row of the habits.
            NewHabitRow(onClick = onAdd)
        }
    }
}

@Composable
private fun NewHabitRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(Spacing.L),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(sparkIcon = LeboncoinIcons.Plus, contentDescription = null, tint = SparkTheme.colors.onSurface)
        Spacer(modifier = Modifier.width(Spacing.M))
        Text(
            text = stringResource(R.string.habit_new),
            style = SparkTheme.typography.body2,
            color = SparkTheme.colors.onSurface,
        )
    }
}
