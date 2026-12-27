package com.checkin.app.ui.navigation

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.text.Text
import com.checkin.app.R
import com.checkin.app.data.local.Habit
import com.checkin.app.ui.components.AppIcons
import com.checkin.app.ui.components.LocalRowInset
import com.checkin.app.ui.components.Spacing

/**
 * The [archived] habits in the switcher's own card, each a name with a restore button, over a note that
 * they keep their records and send no reminders. Names only, in creation order, like every list of
 * habits. Reached from the [HabitSwitcherSheet], and from Check-In while every habit is archived.
 *
 * A restore closes the sheet and then calls [onRestore], so the snackbar saying what came of it (the
 * habit is back, its reminder moved, or its name is taken) is never under the sheet's scrim. It closes
 * too when none is left, as when another device restores the last.
 */
@Composable
internal fun ArchivedHabitsSheet(archived: List<Habit>, onRestore: (Habit) -> Unit, onDismiss: () -> Unit) {
    HabitDrawer(name = stringResource(R.string.habits_archived), onDismiss = onDismiss) { closeThen ->
        if (archived.isEmpty()) {
            LaunchedEffect(Unit) { closeThen {} }
        }
        HabitDrawerCard {
            archived.forEach { habit ->
                ArchivedRow(habit = habit, onRestore = { closeThen { onRestore(habit) } })
            }
        }
        Spacer(modifier = Modifier.height(Spacing.S))
        Text(
            text = stringResource(R.string.habits_archived_note),
            style = SparkTheme.typography.caption,
            color = SparkTheme.colors.onBackgroundVariant,
            modifier = Modifier.padding(horizontal = Spacing.L),
        )
    }
}

/** One archived habit, spaced as a [HabitNameRow][com.checkin.app.ui.habits.HabitNameRow] with a button is; only the button is tappable. */
@Composable
private fun ArchivedRow(habit: Habit, onRestore: () -> Unit) {
    val name = habit.name ?: stringResource(R.string.habit_unnamed)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = LocalRowInset.current, end = Spacing.S, top = Spacing.Xs, bottom = Spacing.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            style = SparkTheme.typography.body2,
            color = SparkTheme.colors.onSurface,
            modifier = Modifier.weight(1f),
        )
        RowIconButton(
            icon = AppIcons.Restore,
            contentDescription = stringResource(R.string.habit_restore_cd, name),
            onClick = onRestore,
        )
    }
}
