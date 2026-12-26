package com.checkin.app.ui.habits

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.text.Text
import com.checkin.app.R
import com.checkin.app.ui.components.ConstrainedContent
import com.checkin.app.ui.components.RowGroup
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.screenContentPadding
import com.checkin.app.ui.theme.LocalAppTypography

/**
 * Which habit a check-in is for, asked when the home-screen widget's one button is pressed with more
 * than one habit to choose from. A pick goes straight on to the presence gate for that habit.
 *
 * **The switcher's sheet with a different verb.** It lists the same habits in the same order through
 * the same [HabitNameRow], and nothing else: no selection check and no way to manage habits, since the
 * user arrived here to check in rather than to manage anything — and a row here means "check in to
 * this", where in the sheet it means "show this". Names only, like every list of habits, in one
 * untitled [RowGroup] under the screen's title, with **Not now** [Spacing.L] above the bottom inset.
 *
 * Drawn at the root where the gate is, by [AppRoot][com.checkin.app.ui.AppRoot], so it is ranked like
 * one: below the welcome tour and the naming step, and with the nav host not composed beneath it.
 * **Not now** and back both drop the request, landing in the app with nothing selected or written.
 */
@Composable
fun HabitPickerScreen(active: List<HabitEntry>, onPick: (habitId: String) -> Unit, onDismiss: () -> Unit) {
    ConstrainedContent {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                // The root has no scaffold, so there is no inset to add: the screen's own padding alone.
                contentPadding = screenContentPadding(PaddingValues()),
                verticalArrangement = Arrangement.spacedBy(Spacing.L),
            ) {
                item {
                    Text(
                        text = stringResource(R.string.habit_picker_title),
                        style = LocalAppTypography.current.headlineSmall,
                    )
                }
                item {
                    // Untitled: the title above already names these rows, as on the Archived screen.
                    RowGroup {
                        active.forEach { entry ->
                            row {
                                HabitNameRow(
                                    habit = entry.habit,
                                    onClick = { onPick(entry.habit.id) },
                                    onClickLabel = stringResource(R.string.check_in),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
            Button.Ghost(
                onClick = onDismiss,
                text = stringResource(R.string.presence_gate_cancel),
                modifier = Modifier.padding(bottom = Spacing.L),
            )
        }
    }
}
