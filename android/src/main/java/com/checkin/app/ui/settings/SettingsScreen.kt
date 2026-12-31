package com.checkin.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.icons.List
import com.adevinta.spark.icons.LockOutline
import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.CheckInApplication
import com.checkin.app.R
import com.checkin.app.ui.about.AboutSection
import com.checkin.app.ui.components.ActionRow
import com.checkin.app.ui.components.AppIcons
import com.checkin.app.ui.components.LocalAppMessages
import com.checkin.app.ui.components.RowGroup
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.screenContentPadding

/**
 * Settings holds three groups on both platforms: what applies to the whole app (Sync and the app
 * language, untitled, since their own labels say what they are), what applies to each habit
 * (Habits), and the links about the app ([AboutSection]). A header names a group's kind, not its
 * size, so Habits keeps its header with one row here and two on iOS, where the notifications row
 * joins it. The shortness is by design.
 *
 * There is no daily target to configure, sessions are immutable, and a notification's opt-out is its
 * channel — an in-app switch beside one could only ever agree with it or lie about it, and Android has
 * no API to migrate a stored opt-out back into the system. The two things a user does set for each
 * habit, its reminder time and snooze length, are *timing*, not consent — no channel setting can say
 * when a reminder is due or how soon it rings again — and they live in each habit's editor beside the
 * habit they belong to, so this screen holds no state of its own; [runningHabitName] is passed in only
 * to lock the Habits link while a session runs, and [syncIsOn] only to mark the Sync row: a crown and an
 * outline while sync is not set up here, a chevron while it is, and neither while it is unread. The language is the
 * platform's per-app setting: [LanguageRow] reads and writes it through `LocaleManager`, so its short
 * list and Android's own screen cannot disagree. Below API 33 there is no per-app setting, so the row
 * is absent, the first group holds Sync alone, and the app follows the system language.
 */
@Composable
fun SettingsScreen(
    innerPadding: PaddingValues,
    runningHabitName: String?,
    syncIsOn: Boolean?,
    onManageHabits: () -> Unit,
    onOpenLicenses: () -> Unit,
    onOpenSync: () -> Unit,
) {
    // Posted from the scaffold's scope, never one remembered in the About section, a lazy item whose
    // scope is cancelled the moment it scrolls away.
    val messages = LocalAppMessages.current
    val context = LocalContext.current
    val languageSettings = remember(context) {
        (context.applicationContext as CheckInApplication).container.languageSettings
    }
    val showMessage: (String) -> Unit = { message ->
        messages.show(message)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = screenContentPadding(innerPadding),
        verticalArrangement = Arrangement.spacedBy(Spacing.L),
    ) {
        item {
            RowGroup {
                row {
                    ActionRow(
                        label = stringResource(R.string.sync_row),
                        icon = AppIcons.ChevronEnd.takeIf { syncIsOn == true },
                        contentDescription = null,
                        leadingIcon = SparkIcon.Vector(Icons.Outlined.Devices),
                        paidFeature = syncIsOn == false,
                        onClick = onOpenSync,
                    )
                }
                languageSettings?.let { settings ->
                    row { LanguageRow(settings) }
                }
            }
        }
        item {
            RowGroup(label = stringResource(R.string.habits_section)) {
                row {
                    // Locked while a session runs, as the switcher is: the app is about the running
                    // habit until it is checked out of. Dimmed with a lock and no reason on screen;
                    // TalkBack reads the reason, in the switcher's words. Its sheet opens over
                    // Settings, so no chevron promises a screen.
                    ActionRow(
                        label = stringResource(R.string.habits_manage),
                        icon = if (runningHabitName == null) null else LeboncoinIcons.LockOutline,
                        contentDescription = null,
                        leadingIcon = LeboncoinIcons.List,
                        enabled = runningHabitName == null,
                        stateDescription = runningHabitName?.let { stringResource(R.string.habit_switch_locked, it) },
                        onClick = onManageHabits,
                    )
                }
            }
        }
        item {
            AboutSection(
                onOpenLicenses = onOpenLicenses,
                showMessage = showMessage,
            )
        }
    }
}
