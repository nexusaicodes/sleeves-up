package com.checkin.app.ui.navigation

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import com.adevinta.spark.ExperimentalSparkApi
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.appbar.NavigationBar
import com.adevinta.spark.components.appbar.NavigationBarItem

/** The four tabs. Leaving a detail screen by a tab pops it, so no tab reopens on one. */
@OptIn(ExperimentalSparkApi::class)
@Composable
internal fun BottomNavigationBar(navController: NavController, currentScreen: Screen, selectedTab: Screen.Tab) {
    NavigationBar {
        tabs.forEach { screen ->
            val title = stringResource(screen.titleRes)
            val selected = selectedTab == screen
            NavigationBarItem(
                // Spark draws the icon with no description: the label beneath names the tab.
                icon = screen.icon,
                label = { TabLabel(title, selected) },
                selected = selected,
                onClick = {
                    // Details are popped first, down to whichever tab sits beneath them. `saveState`
                    // would otherwise store a detail as part of that tab's stack and `restoreState`
                    // would put the user back on it next time they tap the tab — Licenses reopening
                    // under Settings.
                    if (currentScreen is Screen.Detail) {
                        while (navController.currentScreen() is Screen.Detail && navController.popBackStack()) continue
                        // Popping already landed on the tapped tab; navigating again would re-save it.
                        if (navController.currentScreen() == screen) return@NavigationBarItem
                    }

                    navController.navigate(screen.route) {
                        popUpTo(navController.graph.startDestinationId) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                },
            )
        }
    }
}

/**
 * A tab's name, whole and on one line: the bar has a fixed height, so a second line pushes the icon out
 * of it. At a large font scale a name wider than its quarter of the bar shrinks until it fits, never
 * below its size at the default scale.
 */
@Composable
private fun TabLabel(title: String, selected: Boolean) {
    val style = LocalTextStyle.current
    // Ink when selected, as the icon above it: Spark's default would draw it in brass.
    val color = if (selected) SparkTheme.colors.onSurface else LocalContentColor.current
    BasicText(
        text = title,
        style = style,
        color = { color },
        maxLines = 1,
        softWrap = false,
        autoSize = TextAutoSize.StepBased(
            minFontSize = style.fontSize / LocalDensity.current.fontScale.coerceAtLeast(1f),
            maxFontSize = style.fontSize,
        ),
    )
}

private fun NavController.currentScreen(): Screen? = allScreens.firstOrNull { it.route == currentDestination?.route }
