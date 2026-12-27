package com.checkin.app.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.icons.IconSize
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.BoxOutline
import com.adevinta.spark.icons.CircleCheckFill
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.icons.Plus
import com.adevinta.spark.icons.ThreeDotsVertical
import com.checkin.app.R
import com.checkin.app.data.local.Habit
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.habits.HabitNameRow
import com.checkin.app.ui.habits.HabitsUiState

/**
 * What the [HabitSwitcher] and Settings' Manage habits open: a [HabitDrawer] holding one outlined card
 * of the active habits by name and a last row, a plus and **New habit**; below the card, while any habit
 * is archived, **Archived habits** with their number. A tap on a habit calls [onSelect] and closes the
 * sheet, staying on the current tab; the rest close it first and then act: a habit's three dots call
 * [onEdit], which opens its editor, New habit [onAdd], the editor empty, and Archived habits
 * [onArchived], the [ArchivedHabitsSheet]. [onDismiss] runs once the sheet has closed.
 *
 * Names only, in creation order, like every list of habits: nothing beside a name measures it.
 * Never shown while a session runs — the switcher is locked then and opens nothing.
 */
@Composable
internal fun HabitSwitcherSheet(
    state: HabitsUiState,
    onSelect: (habitId: String) -> Unit,
    onEdit: (habitId: String) -> Unit,
    onAdd: () -> Unit,
    onArchived: () -> Unit,
    onDismiss: () -> Unit,
) {
    HabitDrawer(name = stringResource(R.string.habits_section), onDismiss = onDismiss) { closeThen ->
        HabitDrawerCard {
            state.active.forEach { entry ->
                SwitcherRow(
                    habit = entry.habit,
                    shown = entry.habit.id == state.selected?.id,
                    onSelect = {
                        onSelect(entry.habit.id)
                        closeThen {}
                    },
                    onEdit = { closeThen { onEdit(entry.habit.id) } },
                )
            }
            // Last, under the thumb: adding is one more row of the habits.
            NewHabitRow(onClick = { closeThen(onAdd) })
        }
        if (state.archived.isNotEmpty()) {
            Spacer(modifier = Modifier.height(Spacing.S))
            ArchivedLink(
                count = state.archived.size,
                onClick = { closeThen(onArchived) },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

/**
 * One habit: its name, a tick while it is the one every tab is showing, and its three dots. The shown
 * habit's whole row is filled as well as ticked, and the dots sit in a circle of their own, so choosing
 * a habit and opening its editor read as two taps.
 */
@Composable
private fun SwitcherRow(habit: Habit, shown: Boolean, onSelect: () -> Unit, onEdit: () -> Unit) {
    val name = habit.name ?: stringResource(R.string.habit_unnamed)
    HabitNameRow(
        habit = habit,
        onClick = onSelect,
        onClickLabel = stringResource(R.string.habit_select),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (shown) Modifier.background(SparkTheme.colors.backgroundVariant) else Modifier),
    ) {
        // Every row reserves the tick's size, so every name has the same width to wrap in.
        Box(modifier = Modifier.size(IconSize.Medium.size)) {
            if (shown) {
                Icon(
                    sparkIcon = LeboncoinIcons.CircleCheckFill,
                    contentDescription = stringResource(R.string.habit_selected),
                    tint = SparkTheme.colors.main,
                )
            }
        }
        Spacer(modifier = Modifier.width(Spacing.Xs))
        RowIconButton(
            icon = LeboncoinIcons.ThreeDotsVertical,
            contentDescription = stringResource(R.string.habit_edit_cd, name),
            onClick = onEdit,
        )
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

/** The way to the archived habits: muted and only as wide as its words, so it stays quieter than the card. */
@Composable
private fun ArchivedLink(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val muted = SparkTheme.colors.onBackgroundVariant
    Button.Ghost(onClick = onClick, modifier = modifier.heightIn(min = MIN_TOUCH_TARGET)) {
        Icon(
            sparkIcon = LeboncoinIcons.BoxOutline,
            contentDescription = null,
            tint = muted,
            modifier = Modifier.align(Alignment.CenterVertically),
        )
        Spacer(modifier = Modifier.width(Spacing.S))
        Text(
            text = stringResource(R.string.habits_archived_link, count),
            style = SparkTheme.typography.body2,
            color = muted,
            modifier = Modifier.align(Alignment.CenterVertically),
        )
    }
}
