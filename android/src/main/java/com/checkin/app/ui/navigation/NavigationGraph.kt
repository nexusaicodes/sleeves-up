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
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.checkin.app.ui.about.LicensesScreen
import com.checkin.app.ui.checkin.CheckInScreen
import com.checkin.app.ui.checkin.CheckInViewModel
import com.checkin.app.ui.components.ConstrainedContent
import com.checkin.app.ui.components.QUICK_MS
import com.checkin.app.ui.components.animationsEnabled
import com.checkin.app.ui.history.HistoryScreen
import com.checkin.app.ui.reports.ReportsScreen
import com.checkin.app.ui.settings.SettingsScreen
import com.checkin.app.ui.sync.SyncScreen

@Composable
internal fun NavigationGraph(
    navController: NavHostController,
    innerPadding: PaddingValues,
    checkInViewModel: CheckInViewModel,
    /** The habit with the open session, named; null when none is open. Managing habits waits for it. */
    runningHabitName: String?,
    /** Whether sync is set up here; null until read. */
    syncIsOn: Boolean?,
    /** Opens the editor on a new habit, which every tab then shows. */
    onNewHabit: () -> Unit,
    /** Opens the archived habits' sheet. */
    onRestoreHabit: () -> Unit,
    /** Opens the switcher's sheet over Settings. */
    onManageHabits: () -> Unit,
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
                    onRestoreHabit = onRestoreHabit,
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
                    syncIsOn = syncIsOn,
                    onManageHabits = onManageHabits,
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
        composable(RETIRED_HABITS_ROUTE) {
            LaunchedEffect(Unit) { navController.popBackStack(RETIRED_HABITS_ROUTE, inclusive = true) }
        }
        composable(Screen.Licenses.route) {
            ConstrainedContent { LicensesScreen(innerPadding = innerPadding) }
        }
    }
}
