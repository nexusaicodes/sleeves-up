package com.checkin.app.ui.habits

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import com.checkin.app.ui.components.ROW_VERTICAL_PADDING
import com.checkin.app.ui.components.Spacing

/**
 * A habit's name as a tap target, for the two lists that choose a habit: the switcher's sheet and the
 * picker the widget opens, so the two cannot come to render the same habit differently.
 *
 * **A name and nothing that measures it.** A count, a total or a mark of today's state beside a name
 * would rank the user's habits against each other, which no list of them ever does. That includes the
 * reminder's day: whether a habit has rung, been snoozed or been skipped today is scheduler state and
 * is never drawn beside its name. [trailing] is the sheet's: the selection's tick and the habit's
 * own button, whose 48dp target sets that row's height and keeps [Spacing.S] from the row's end. A row
 * without one is [MIN_TOUCH_TARGET] tall. The name is ink whatever surface holds the row.
 */
@Composable
internal fun HabitNameRow(
    habit: Habit,
    onClick: () -> Unit,
    onClickLabel: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val verticalPadding = if (trailing != null) Spacing.Xs else ROW_VERTICAL_PADDING
    Row(
        modifier = modifier
            .clickable(onClickLabel = onClickLabel, onClick = onClick)
            .heightIn(min = MIN_TOUCH_TARGET)
            .padding(
                start = LocalRowInset.current,
                end = if (trailing != null) Spacing.S else LocalRowInset.current,
                top = verticalPadding,
                bottom = verticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = habit.name ?: stringResource(R.string.habit_unnamed),
            style = SparkTheme.typography.body2,
            color = SparkTheme.colors.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) {
            Spacer(modifier = Modifier.width(Spacing.M))
            trailing()
        }
    }
}
