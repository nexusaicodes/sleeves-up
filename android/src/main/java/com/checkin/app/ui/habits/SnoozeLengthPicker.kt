package com.checkin.app.ui.habits

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.checkin.app.R
import com.checkin.app.notify.nudge.NudgeConfig
import com.checkin.app.ui.components.ChoiceDialog

/**
 * A habit's snooze length as the user reads it, beneath the editor sheet's Rings again label: "About
 * every 10 minutes". One function for every place it is shown, like [reminderTimeSummary] for the time.
 *
 * Worded through `<plurals>` rather than `util/TimeFormat`: a snooze length is a setting's discrete
 * choice read as a count, never a duration taken from the record, and the time patterns carry no
 * plurals. "About" is load-bearing, since the alarm is inexact.
 */
@Composable
fun snoozeLengthSummary(minutes: Int): String = stringResource(R.string.snooze_length_value, snoozeMinutesText(minutes))

@Composable
private fun snoozeMinutesText(minutes: Int): String = pluralStringResource(R.plurals.snooze_minutes, minutes, minutes)

/**
 * Picks a habit's snooze length from [NudgeConfig.SNOOZE_MINUTES], captioned with what the length
 * does. Choosing confirms; Cancel keeps [selectedMinutes].
 */
@Composable
fun SnoozeLengthPicker(selectedMinutes: Int, onPicked: (Int) -> Unit, onDismiss: () -> Unit) {
    ChoiceDialog(
        title = stringResource(R.string.snooze_length_dialog_title),
        choices = NudgeConfig.SNOOZE_MINUTES,
        selected = selectedMinutes.takeIf { it in NudgeConfig.SNOOZE_MINUTES },
        label = { snoozeMinutesText(it) },
        onChoose = onPicked,
        onDismiss = onDismiss,
        caption = stringResource(R.string.snooze_length_help),
    )
}
