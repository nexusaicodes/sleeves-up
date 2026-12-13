package com.checkin.app.ui.habits

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.text.Text
import com.checkin.app.R
import com.checkin.app.data.local.Habit
import com.checkin.app.ui.components.LocalRowInset
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.rowVerticalPadding

/**
 * A habit's name as a tap target, for the two lists that choose a habit: the switcher's sheet and the
 * picker the widget opens, so the two cannot come to render the same habit differently. (The Habits
 * screen, which leads to each habit's editor, draws its rows as [ActionRow][com.checkin.app.ui.components.ActionRow]s.)
 *
 * **A name and nothing that measures it.** A count, a total or a mark of today's state beside a name
 * would rank the user's habits against each other, which no list of them ever does. That includes the
 * reminder's day: whether a habit has rung, been snoozed or been skipped today is scheduler state and
 * is never drawn beside its name. [leading] is the sheet's selection slot, a 24dp check or nothing; a
 * row with one takes a one-line icon row's padding ([rowVerticalPadding]), so a row with the check and
 * one without are both [MIN_TOUCH_TARGET] tall, at any font scale growing alike. The name is ink
 * whatever surface holds the row.
 */
@Composable
internal fun HabitNameRow(
    habit: Habit,
    onClick: () -> Unit,
    onClickLabel: String,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .clickable(onClickLabel = onClickLabel, onClick = onClick)
            .heightIn(min = MIN_TOUCH_TARGET)
            .padding(
                horizontal = LocalRowInset.current,
                vertical = rowVerticalPadding(leadsWithIcon = leading != null),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Text(
            text = habit.name ?: stringResource(R.string.habit_unnamed),
            style = SparkTheme.typography.body2,
            color = SparkTheme.colors.onSurface,
        )
    }
}
