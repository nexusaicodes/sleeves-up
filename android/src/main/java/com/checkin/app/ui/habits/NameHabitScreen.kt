package com.checkin.app.ui.habits

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.checkin.app.R
import com.checkin.app.ui.components.ConstrainedContent
import com.checkin.app.ui.components.FullScreenAction
import com.checkin.app.ui.components.FullScreenMessage
import com.checkin.app.ui.components.HabitExampleIcon
import com.checkin.app.ui.components.MESSAGE_BODY_TO_ACTION_GAP
import com.checkin.app.ui.components.cyclingHabitExample

/**
 * The first-run naming step: a habit with no name — the record an install carried onto habits, or
 * the one every fresh install seeds — is named here, with its reminder time, before the app opens.
 *
 * **No way out but naming it**, and no `BackHandler`: back leaves the app and the step is owed again,
 * exactly as with the welcome tour. The Check In button names the habit, so the app has nothing to
 * put on it until this is answered; and the record is kept whatever happens here, so the only thing
 * the step can cost is the few seconds it takes.
 *
 * The time is held to the same rule as the editor's — a minute another active habit holds is refused,
 * naming it — though on a fresh install the habit being named is the only one. The snooze length is not
 * offered here, to keep the step's fit budget: the habit's stored length (the default, on a fresh
 * install) passes through unchanged, and the Habits screen's editor changes it.
 *
 * [entry] is keyed by the caller so a second unnamed habit — which nothing creates today — would get
 * fresh fields rather than inherit the first one's typing.
 */
@Composable
fun NameHabitScreen(entry: HabitEntry, viewModel: HabitsViewModel) {
    val form = rememberHabitForm(
        initialName = "",
        initialMinute = entry.reminderMinute,
        initialSnoozeMinutes = entry.snoozeMinutes,
        nameProblem = { viewModel.nameProblem(it, entry.habit.id) },
        timeClash = { viewModel.timeClash(it, entry.habit.uuid) },
        onSave = { name, minute, snooze, onResult -> viewModel.save(entry.habit.id, name, minute, snooze, onResult) },
    )

    // One example drives both the icon and the placeholder, so the runner is never captioned "Guitar".
    val example = cyclingHabitExample()

    ConstrainedContent {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding(),
        ) {
            FullScreenMessage(
                icon = { HabitExampleIcon(example) },
                title = stringResource(R.string.name_habit_title),
                message = stringResource(R.string.name_habit_body),
                modifier = Modifier.weight(1f),
                actions = {
                    Spacer(modifier = Modifier.height(MESSAGE_BODY_TO_ACTION_GAP))
                    HabitFields(
                        form = form,
                        style = HabitFieldsStyle.Title(placeholder = stringResource(example.nameRes)),
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
            )
            // Pinned below the scrolling message, where the tour's button was a moment ago, and
            // carried above the keyboard by the column's imePadding.
            FullScreenAction(text = stringResource(R.string.name_habit_continue), onClick = form::save)
        }
    }
}
