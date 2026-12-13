package com.checkin.app.ui.welcome

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.text.Text
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.QUICK_MS
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.history.CalendarMonth
import com.checkin.app.ui.theme.LocalTimePatterns
import com.checkin.app.ui.theme.RECORDED_DAY_ALPHA
import com.checkin.app.ui.theme.dayColor
import java.time.format.TextStyle
import java.time.temporal.WeekFields

/**
 * One week of the History calendar, trimmed to a row: seven cells in the calendar's shape, labelled
 * with the weekdays from the locale's first, filling with the recorded-day brass one after another
 * from the start edge while the line types. Weekdays rather than dates, so the page shows no record
 * the user has not made. Every day fills: the record has no target, so a full week is a week shown up
 * for, not a goal met.
 */
@Composable
internal fun WeekGlimpse(time: GlimpseTime) {
    val locale = LocalTimePatterns.current.locale
    val firstDay = WeekFields.of(locale).firstDayOfWeek
    val fill = dayColor()
    val shape = SparkTheme.shapes.small
    val step = time.typingMs / CalendarMonth.DAYS_PER_WEEK
    Row(modifier = Modifier.fillMaxWidth()) {
        repeat(CalendarMonth.DAYS_PER_WEEK) { index ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(MIN_TOUCH_TARGET)
                    .padding(Spacing.Xxs)
                    .clip(shape)
                    .drawBehind {
                        val shown = time.progress(startMs = index * step, durationMs = QUICK_MS.toLong())
                        if (shown > 0f) drawRect(fill, alpha = RECORDED_DAY_ALPHA * shown)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = firstDay.plus(index.toLong()).getDisplayName(TextStyle.NARROW, locale),
                    style = SparkTheme.typography.body2,
                    color = SparkTheme.colors.onSurface,
                )
            }
        }
    }
}
