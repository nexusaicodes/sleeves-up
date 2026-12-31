package com.checkin.app.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.adevinta.spark.ExperimentalSparkApi
import com.adevinta.spark.components.appbar.CenterAlignedTopAppBar
import com.adevinta.spark.components.appbar.TopAppBar
import com.adevinta.spark.components.icons.IconSize
import com.adevinta.spark.components.scaffold.Scaffold
import com.adevinta.spark.components.snackbars.SnackbarHostState
import com.adevinta.spark.components.text.Text
import com.checkin.app.CheckInApplication
import com.checkin.app.R
import com.checkin.app.ui.checkin.CheckInUiState
import com.checkin.app.ui.checkin.CheckInViewModel
import com.checkin.app.ui.components.AppIconButton
import com.checkin.app.ui.components.AppIcons
import com.checkin.app.ui.components.AppMessages
import com.checkin.app.ui.components.BottomSnackbarHost
import com.checkin.app.ui.components.LocalAppMessages
import com.checkin.app.ui.components.LocalSnackbarFloor
import com.checkin.app.ui.components.LocalSnackbarHostState
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.SCREEN_GUTTER
import com.checkin.app.ui.components.SnackbarFloor
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.habits.HabitEventSnackbars
import com.checkin.app.ui.habits.HabitsUiState
import com.checkin.app.ui.habits.HabitsViewModel
import com.checkin.app.ui.presence.PresenceGate
import com.checkin.app.ui.presence.gateTitle
import com.checkin.app.ui.theme.LocalAppTypography
import com.checkin.app.ui.update.AppUpdateOffer
import com.checkin.app.ui.update.ForfeitUpdateCheck
import com.checkin.app.ui.update.UpdateCheckTurn

/**
 * Top-level chrome: the top bar and the bottom nav around the nav host. A tab's title is centred and a
 * detail screen's start-aligned after its back arrow, so a screen never draws its own heading; screens receive the combined inset
 * through the Scaffold's padding. A habit's tab is titled by the [HabitSwitcher], which opens
 * the [HabitSwitcherSheet]; the habit sheets' messages ([HabitEventSnackbars]) post to its snackbar
 * host, [BottomSnackbarHost], laid over the content above the bottom bar, so one outlives the screen whose
 * write sent it. With [offerUpdates] it composes [AppUpdateOffer], which posts there too; otherwise, and
 * while its presence gate is up, it forfeits the [updateTurn].
 */
@Composable
internal fun AppNavScaffold(navController: NavHostController, offerUpdates: Boolean, updateTurn: UpdateCheckTurn) {
    // Hoisted here (shared with the Check-In tab) so its presence gate can render full-screen above
    // the chrome — the camera preview and the gate's own controls must not sit under the bottom nav.
    val checkInViewModel: CheckInViewModel = viewModel(factory = CheckInViewModel.Factory)
    val checkInState by checkInViewModel.uiState.collectAsStateWithLifecycle()
    // Activity-scoped: the switcher, every habit sheet and AppRoot's first-run steps share
    // this one instance.
    val habitsViewModel: HabitsViewModel = viewModel(factory = HabitsViewModel.Factory)
    val habitsState by habitsViewModel.uiState.collectAsStateWithLifecycle()
    // Read here rather than in Settings, so its Sync row opens already knowing which mark to draw.
    val context = LocalContext.current
    val syncIsOnFlow = remember(context) { (context.applicationContext as CheckInApplication).container.syncIsOn }
    val syncIsOn by syncIsOnFlow.collectAsStateWithLifecycle(initialValue = null)

    if (checkInState.showPresenceGate) {
        InAppGate(checkInState, checkInViewModel)
        ForfeitUpdateCheck(updateTurn)
        return
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarFloor = remember { SnackbarFloor() }
    val scope = rememberCoroutineScope()
    val messages = remember(snackbarHostState, scope) { AppMessages(snackbarHostState, scope) }
    val runningName = habitsState.running?.let { it.name ?: stringResource(R.string.habit_unnamed) }
    val lockedMessage = runningName?.let { stringResource(R.string.habit_switch_locked, it) }.orEmpty()

    // One back-stack subscription drives both bars: the title and the selected nav item can never
    // disagree about which section is showing.
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val currentScreen = titledScreens.firstOrNull { it.route == currentRoute } ?: Screen.CheckIn
    // A detail screen keeps its parent tab lit rather than leaving the bar with nothing selected.
    val selectedTab = when (currentScreen) {
        is Screen.Detail -> currentScreen.parent
        is Screen.Tab -> currentScreen
    }
    val sheets = rememberHabitSheetsState(habitsState.running)

    // Only a detail screen gets a back arrow.
    val onBack: (() -> Unit)? = if (currentScreen is Screen.Detail) {
        { navController.popBackStack() }
    } else {
        null
    }

    Scaffold(
        topBar = {
            AppTopBar(
                currentScreen = currentScreen,
                onBack = onBack,
                habitTitle = if (currentScreen.isTitledByHabit(habitsState)) {
                    {
                        HabitSwitcher(
                            state = habitsState,
                            onOpen = { sheets.switching = true },
                            onLocked = { messages.show(lockedMessage) },
                        )
                    }
                } else {
                    null
                },
            )
        },
        bottomBar = { BottomNavigationBar(navController, currentScreen, selectedTab) },
    ) { innerPadding ->
        CompositionLocalProvider(
            LocalSnackbarHostState provides snackbarHostState,
            LocalAppMessages provides messages,
            LocalSnackbarFloor provides snackbarFloor,
        ) {
            NavigationGraph(
                navController = navController,
                innerPadding = innerPadding,
                checkInViewModel = checkInViewModel,
                runningHabitName = runningName,
                syncIsOn = syncIsOn,
                onNewHabit = { sheets.adding = true },
                onRestoreHabit = { sheets.archived = true },
                onManageHabits = { sheets.switching = true },
            )
            HabitEventSnackbars(habitsViewModel, snackbarHostState)
            HabitSheets(
                state = sheets,
                habits = habitsState,
                viewModel = habitsViewModel,
                onTab = currentScreen is Screen.Tab,
            )
            if (offerUpdates) {
                AppUpdateOffer(turn = updateTurn, sessionOpen = habitsState.running != null)
            } else {
                ForfeitUpdateCheck(updateTurn)
            }
            // Last, so it draws over the screen.
            BottomSnackbarHost(
                hostState = snackbarHostState,
                floor = snackbarFloor,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
        }
    }
}

/**
 * The Check-In tab's own gate. Full-screen and modal: the Scaffold is not composed underneath (gate
 * XOR chrome), so the nav bar can't overlap the gate's dismiss and device-unlock controls. Back
 * dismisses it.
 */
@Composable
private fun InAppGate(state: CheckInUiState, viewModel: CheckInViewModel) {
    BackHandler { viewModel.dismissPresenceGate() }
    PresenceGate(
        title = gateTitle(checkingOut = state.isRunning, habitName = state.habitName),
        onAuthSuccess = { viewModel.onAuthSuccess() },
        onDismiss = { viewModel.dismissPresenceGate() },
    )
}

/**
 * Whether the habit is this screen's title, as the switcher: on the tabs that show the selected
 * habit's record. Settings and a detail screen are about the app, not a habit, and keep their own
 * titles, as Check-In does while every habit is archived: its page then asks for one.
 */
private fun Screen.isTitledByHabit(habits: HabitsUiState): Boolean = when (this) {
    Screen.CheckIn -> !habits.noneActive || habits.running != null
    Screen.History, Screen.Reports -> true
    else -> false
}

// Spark's top bar is experimental, and its colour and scroll parameters are M3's experimental types.
@OptIn(ExperimentalSparkApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun AppTopBar(currentScreen: Screen, onBack: (() -> Unit)?, habitTitle: (@Composable () -> Unit)?) {
    val title: @Composable () -> Unit = {
        Text(
            stringResource(currentScreen.titleRes),
            style = LocalAppTypography.current.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (onBack == null) {
        // A tab: its subject centred, the habit on a habit's tab and Settings on its own, with nothing
        // beside it, since the bottom bar already names the tab. Held the screen gutter in from each
        // edge, so a long habit name ellipsizes where the content's edge is.
        CenterAlignedTopAppBar(
            title = {
                Box(modifier = Modifier.padding(horizontal = SCREEN_GUTTER - SLOT_INSET)) {
                    (habitTitle ?: title)()
                }
            },
        )
        return
    }
    // A detail screen: start-aligned after the back arrow, padded out to the screen gutter, since
    // Spark's bar insets its slots by its own amounts: the arrow's glyph sits SCREEN_GUTTER from the
    // edge, as the content does, and the title follows the arrow's target at Spark's own spacing.
    TopAppBar(
        title = title,
        navigationIcon = {
            AppIconButton(
                icon = AppIcons.Back,
                contentDescription = stringResource(R.string.nav_back),
                onClick = onBack,
                modifier = Modifier.padding(start = SCREEN_GUTTER - SLOT_INSET - BACK_GLYPH_INSET),
            )
        },
    )
}

/** Spark's top bar insets its navigation and actions slots this far from the edges. */
private val SLOT_INSET = Spacing.Xs

/** How far an [AppIconButton]'s 24dp glyph sits inside its 48dp target. */
private val BACK_GLYPH_INSET = (MIN_TOUCH_TARGET - IconSize.Medium.size) / 2
