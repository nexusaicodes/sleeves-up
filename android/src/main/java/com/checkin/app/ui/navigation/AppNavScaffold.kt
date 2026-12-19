package com.checkin.app.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.adevinta.spark.ExperimentalSparkApi
import com.adevinta.spark.components.appbar.TopAppBar
import com.adevinta.spark.components.icons.IconSize
import com.adevinta.spark.components.scaffold.Scaffold
import com.adevinta.spark.components.snackbars.SnackbarHostState
import com.adevinta.spark.components.text.Text
import com.checkin.app.CheckInApplication
import com.checkin.app.R
import com.checkin.app.sync.SyncSessions
import com.checkin.app.ui.checkin.CheckInViewModel
import com.checkin.app.ui.components.AppIconButton
import com.checkin.app.ui.components.AppIcons
import com.checkin.app.ui.components.LocalSnackbarHostState
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.SCREEN_GUTTER
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.TopSnackbarHost
import com.checkin.app.ui.habits.HabitEventSnackbars
import com.checkin.app.ui.habits.HabitsViewModel
import com.checkin.app.ui.presence.PresenceGate
import com.checkin.app.ui.presence.gateTitle
import com.checkin.app.ui.theme.LocalAppTypography
import com.checkin.app.ui.update.AppUpdateOffer
import com.checkin.app.ui.update.ForfeitUpdateCheck
import com.checkin.app.ui.update.UpdateCheckTurn
import kotlinx.coroutines.launch

/**
 * Top-level chrome: a start-aligned title bar and the bottom nav around the nav host. The title names the
 * active section, so a screen never has to draw its own heading; screens receive the combined inset
 * through the Scaffold's padding. The bar's actions hold the [HabitSwitcher] on every tab, which opens
 * the [HabitSwitcherSheet]; the habit screens' messages ([HabitEventSnackbars]) post to its snackbar
 * host, [TopSnackbarHost], laid over the content under the top bar, so one outlives the screen whose
 * write sent it. With [offerUpdates] it composes [AppUpdateOffer], which posts there too; otherwise, and
 * while its presence gate is up, it forfeits the [updateTurn].
 */
@Composable
internal fun AppNavScaffold(navController: NavHostController, offerUpdates: Boolean, updateTurn: UpdateCheckTurn) {
    // Hoisted here (shared with the Check-In tab) so its presence gate can render full-screen above
    // the chrome — the camera preview and the gate's own controls must not sit under the bottom nav.
    val checkInViewModel: CheckInViewModel = viewModel(factory = CheckInViewModel.Factory)
    val checkInState by checkInViewModel.uiState.collectAsStateWithLifecycle()
    // Activity-scoped: the switcher, its sheet, every habit screen and AppRoot's first-run steps share
    // this one instance.
    val habitsViewModel: HabitsViewModel = viewModel(factory = HabitsViewModel.Factory)
    val habitsState by habitsViewModel.uiState.collectAsStateWithLifecycle()

    if (checkInState.showPresenceGate) {
        // Full-screen modal gate: the Scaffold is not composed underneath (gate XOR chrome), so the
        // nav bar can't overlap the gate's dismiss and device-unlock controls. Back dismisses it.
        BackHandler { checkInViewModel.dismissPresenceGate() }
        PresenceGate(
            title = gateTitle(checkingOut = checkInState.isRunning, habitName = checkInState.habitName),
            onAuthSuccess = { checkInViewModel.onAuthSuccess() },
            onDismiss = { checkInViewModel.dismissPresenceGate() },
        )
        ForfeitUpdateCheck(updateTurn)
        return
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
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

    // A check-in or check-out sync refused because of another device says why, wherever it was tapped.
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as CheckInApplication).container }
    val openElsewhere = stringResource(R.string.sync_notice_open_elsewhere)
    val checkOutElsewhere = stringResource(R.string.sync_notice_check_out_elsewhere)
    LaunchedEffect(container) {
        if (!container.syncAvailable) return@LaunchedEffect
        container.syncSessions.notices.collect { notice ->
            val message = when (notice) {
                SyncSessions.Notice.OPEN_ELSEWHERE -> openElsewhere
                SyncSessions.Notice.CHECK_OUT_ON_OTHER_DEVICE -> checkOutElsewhere
            }
            snackbarHostState.showSnackbar(message)
        }
    }

    // Whether the switcher's sheet is up. A session starting under it closes it, and it stays closed
    // when the session ends.
    var switching by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(habitsState.running) {
        if (habitsState.running != null) switching = false
    }

    // Only a detail screen gets a back arrow.
    val onBack: (() -> Unit)? = if (currentScreen is Screen.Detail) {
        { navController.popBackStack() }
    } else {
        null
    }

    Scaffold(
        topBar = {
            AppTopBar(currentScreen = currentScreen, onBack = onBack) {
                // On every tab, because every tab shows the selected habit's record. Not on a detail
                // screen: those are about the app, not about a habit, and Habits manages them all.
                if (currentScreen is Screen.Tab) {
                    HabitSwitcher(
                        state = habitsState,
                        onOpen = { switching = true },
                        onLocked = { scope.launch { snackbarHostState.showSnackbar(lockedMessage) } },
                    )
                }
            }
        },
        bottomBar = { BottomNavigationBar(navController, currentScreen, selectedTab) },
    ) { innerPadding ->
        CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
            NavigationGraph(navController, innerPadding, checkInViewModel, habitsViewModel, runningName)
            HabitEventSnackbars(habitsViewModel, snackbarHostState)
            if (switching && habitsState.running == null && currentScreen is Screen.Tab) {
                HabitSwitcherSheet(
                    state = habitsState,
                    onSelect = { habitsViewModel.select(it) },
                    onManage = { navController.navigate(Screen.Habits.route) { launchSingleTop = true } },
                    onDismiss = { switching = false },
                )
            }
            if (offerUpdates) {
                AppUpdateOffer(turn = updateTurn, sessionOpen = habitsState.running != null)
            } else {
                ForfeitUpdateCheck(updateTurn)
            }
            // Last, so it draws over the screen; clipped to the content area, so a message slides
            // out from under the top bar's edge.
            TopSnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding())
                    .clipToBounds(),
            )
        }
    }
}

/**
 * One detail screen drawn outside the nav host, under the same [AppTopBar] with its back arrow and
 * with the habit screens' snackbars: the archived list first run opens from the habit setup page
 * when no habit is active, where the nav host is not composed.
 */
@Composable
internal fun StandaloneDetail(
    screen: Screen,
    habitsViewModel: HabitsViewModel,
    onBack: () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    Scaffold(topBar = { AppTopBar(currentScreen = screen, onBack = onBack) {} }) { innerPadding ->
        CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
            content(innerPadding)
            HabitEventSnackbars(habitsViewModel, snackbarHostState)
            TopSnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding())
                    .clipToBounds(),
            )
        }
    }
}

// Spark's top bar is experimental, and its colour and scroll parameters are M3's experimental types.
@OptIn(ExperimentalSparkApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun AppTopBar(currentScreen: Screen, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit) {
    // Start-aligned, so the title and the habit switcher at the end each keep their own side rather
    // than the title being centred in whatever width the switcher leaves. Spark's bar insets its
    // slots by its own amounts, so each is padded out to the screen gutter: a tab's title, the back
    // arrow's glyph and the switcher's end all sit SCREEN_GUTTER from the edge, as the content does.
    // A detail screen's title follows the back arrow's target at Spark's own spacing.
    TopAppBar(
        title = {
            Text(
                stringResource(currentScreen.titleRes),
                style = LocalAppTypography.current.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (onBack == null) Modifier.padding(start = SCREEN_GUTTER - TITLE_INSET) else Modifier,
            )
        },
        actions = {
            Row(
                modifier = Modifier.padding(end = SCREEN_GUTTER - SLOT_INSET),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        },
        navigationIcon = {
            if (onBack != null) {
                AppIconButton(
                    icon = AppIcons.Back,
                    contentDescription = stringResource(R.string.nav_back),
                    onClick = onBack,
                    modifier = Modifier.padding(start = SCREEN_GUTTER - SLOT_INSET - BACK_GLYPH_INSET),
                )
            }
        },
    )
}

/** Spark's top bar starts its title this far from the edge when there is no navigation icon. */
private val TITLE_INSET = Spacing.L

/** Spark's top bar insets its navigation and actions slots this far from the edges. */
private val SLOT_INSET = Spacing.Xs

/** How far an [AppIconButton]'s 24dp glyph sits inside its 48dp target. */
private val BACK_GLYPH_INSET = (MIN_TOUCH_TARGET - IconSize.Medium.size) / 2
