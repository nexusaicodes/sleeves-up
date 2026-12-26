package com.checkin.app.ui.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.checkin.app.ui.about.LicensesScreen
import com.checkin.app.ui.checkin.CheckInScreen
import com.checkin.app.ui.checkin.CheckInViewModel
import com.checkin.app.ui.components.ConstrainedContent
import com.checkin.app.ui.components.QUICK_MS
import com.checkin.app.ui.components.animationsEnabled
import com.checkin.app.ui.habits.ArchivedHabitsScreen
import com.checkin.app.ui.habits.HabitsScreen
import com.checkin.app.ui.habits.HabitsViewModel
import com.checkin.app.ui.history.HistoryScreen
import com.checkin.app.ui.reports.ReportsScreen
import com.checkin.app.ui.settings.SettingsScreen
import com.checkin.app.ui.sync.SyncScreen

@Composable
internal fun NavigationGraph(
    navController: NavHostController,
    innerPadding: PaddingValues,
    checkInViewModel: CheckInViewModel,
    habitsViewModel: HabitsViewModel,
    /** The habit with the open session, named; null when none is open. Managing habits waits for it. */
    runningHabitName: String?,
    /** Opens the editor on a new habit, which every tab then shows. */
    onNewHabit: () -> Unit,
) {
    // With animations off a destination swaps in at once rather than fading.
    val animated = animationsEnabled()
    NavHost(
        navController,
        startDestination = Screen.CheckIn.route,
        enterTransition = {
            if (animated) fadeIn(animationSpec = tween(QUICK_MS, easing = LinearEasing)) else EnterTransition.None
        },
        exitTransition = {
            if (animated) fadeOut(animationSpec = tween(QUICK_MS, easing = LinearEasing)) else ExitTransition.None
        },
    ) {
        composable(Screen.CheckIn.route) {
            ConstrainedContent {
                CheckInScreen(
                    innerPadding = innerPadding,
                    onNewHabit = onNewHabit,
                    onRestoreHabit = {
                        navController.navigate(Screen.HabitsArchived.route) { launchSingleTop = true }
                    },
                    viewModel = checkInViewModel,
                )
            }
        }
        composable(Screen.History.route) {
            // History manages its own width (two-pane on expanded), so it is not width-capped here.
            HistoryScreen(innerPadding = innerPadding)
        }
        composable(Screen.Reports.route) {
            ConstrainedContent { ReportsScreen(innerPadding = innerPadding) }
        }
        composable(Screen.Settings.route) {
            ConstrainedContent {
                SettingsScreen(
                    innerPadding = innerPadding,
                    runningHabitName = runningHabitName,
                    onOpenHabits = {
                        navController.navigate(Screen.Habits.route) { launchSingleTop = true }
                    },
                    // launchSingleTop: a double tap on a row would otherwise push two identical
                    // entries, so the first back press appears to do nothing.
                    onOpenLicenses = {
                        navController.navigate(Screen.Licenses.route) { launchSingleTop = true }
                    },
                    onOpenSync = {
                        navController.navigate(Screen.Sync.route) { launchSingleTop = true }
                    },
                )
            }
        }
        composable(Screen.Sync.route) {
            ConstrainedContent { SyncScreen(innerPadding = innerPadding) }
        }
        composable(Screen.Habits.route) {
            ClosesWhileRunning(navController, runningHabitName)
            ConstrainedContent {
                HabitsScreen(
                    innerPadding = innerPadding,
                    viewModel = habitsViewModel,
                    onOpenArchived = {
                        navController.navigate(Screen.HabitsArchived.route) { launchSingleTop = true }
                    },
                )
            }
        }
        composable(Screen.HabitsArchived.route) { entry ->
            ClosesWhileRunning(navController, runningHabitName)
            ConstrainedContent {
                ArchivedHabitsScreen(
                    innerPadding = innerPadding,
                    viewModel = habitsViewModel,
                    onDone = { navController.leave(entry) },
                )
            }
        }
        composable(Screen.Licenses.route) {
            ConstrainedContent { LicensesScreen(innerPadding = innerPadding) }
        }
    }
}

/**
 * Closes the Habits screen and everything above it once a session runs. Every way in is locked while
 * one runs, but a session can still start under an open habit screen — a nudge tap checks in through
 * the root gate — and managing habits waits for it to end.
 */
@Composable
private fun ClosesWhileRunning(navController: NavHostController, runningHabitName: String?) {
    if (runningHabitName != null) {
        LaunchedEffect(Unit) { navController.popBackStack(Screen.Habits.route, inclusive = true) }
    }
}

/**
 * Pops [entry] only while it is the top of the stack, so a screen that leaves on two signals at once —
 * the last restore landing and a session starting — never pops the screen beneath it as well.
 */
private fun NavHostController.leave(entry: NavBackStackEntry) {
    if (currentBackStackEntry?.id == entry.id) popBackStack()
}
