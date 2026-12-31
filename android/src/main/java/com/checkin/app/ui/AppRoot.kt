package com.checkin.app.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.rememberNavController
import com.checkin.app.CheckInApplication
import com.checkin.app.launch.PresenceCheckSignal
import com.checkin.app.launch.PresenceCheckSignal.Reason
import com.checkin.app.notify.holdsNotificationPermission
import com.checkin.app.notify.notificationsNeedRuntimeGrant
import com.checkin.app.platform.SeenPrompts
import com.checkin.app.ui.checkin.CheckOutCelebration
import com.checkin.app.ui.habits.HabitPickerScreen
import com.checkin.app.ui.habits.HabitsUiState
import com.checkin.app.ui.habits.HabitsViewModel
import com.checkin.app.ui.habits.NameHabitScreen
import com.checkin.app.ui.navigation.AppNavScaffold
import com.checkin.app.ui.presence.PresenceGate
import com.checkin.app.ui.presence.gateTitle
import com.checkin.app.ui.sync.JoinAccountScreen
import com.checkin.app.ui.sync.SyncViewModel
import com.checkin.app.ui.update.ForfeitUpdateCheck
import com.checkin.app.ui.update.UpdateCheckTurn
import com.checkin.app.ui.welcome.FirstRun
import com.checkin.app.ui.welcome.WelcomeScreen
import com.checkin.app.ui.welcome.WidgetPageScreen
import com.checkin.app.ui.welcome.rememberWidgetPage

/**
 * The seven surfaces that can occupy the whole window, one at a time by [rootSurface]'s order: the
 * first-run welcome, an account join begun from the naming step (held until the account's record
 * arrives), the naming step for a habit with no name, the habit picker (the widget's first
 * stage), the presence gate, the widget page, then the app — with the celebration over whichever is
 * showing.
 *
 * Two states follow from the ordering. Nothing can preempt the welcome, so its pager position is
 * never disposed mid-read the way the nav controller's would be — the hoist below prevents that for
 * the host. And a pending celebration is never drawn over the tour, since every check-out path sits
 * behind it.
 *
 * A `@Composable` rather than the body of [MainActivity.onCreate][com.checkin.app.MainActivity.onCreate]
 * so each branch is one call site: [AppNavScaffold] in two arms would carry two structural
 * identities, and a step change would discard the NavHost and reset the active tab.
 */
@Composable
fun AppRoot(onGatePassed: () -> Unit, onHabitPicked: (habitId: String) -> Unit) {
    val context = LocalContext.current
    val container = remember(context) { (context.applicationContext as CheckInApplication).container }
    val settings = container.prompts
    val presenceCheck = container.presenceCheck
    val checkOutSignal = container.checkOutSignal
    val gateRequest by presenceCheck.request.collectAsStateWithLifecycle()
    val resolvingTaps by presenceCheck.resolvingTaps.collectAsStateWithLifecycle()
    val completed by checkOutSignal.completed.collectAsStateWithLifecycle()
    // Activity-scoped, shared with the nav scaffold's switcher: the naming step reads the
    // habits from the same instance, so a habit named there is the one the switcher then shows.
    val habitsViewModel: HabitsViewModel = viewModel(factory = HabitsViewModel.Factory)
    val habits by habitsViewModel.uiState.collectAsStateWithLifecycle()
    // Activity-scoped too: first run's sign-in holds the app on its join until the account's record
    // has arrived, across launches, and Settings opens already knowing whether sync is on.
    val syncViewModel: SyncViewModel = viewModel(factory = SyncViewModel.Factory)
    val sync by syncViewModel.uiState.collectAsStateWithLifecycle()

    // Both mirrored so ending the welcome recomposes: SeenPrompts is a synchronous prefs read
    // with no Flow behind it, so the writes alone would leave the tour on screen — and a skip
    // resolves the notification ask too, which the step below has to see on the same frame.
    var seenWelcome by rememberSaveable { mutableStateOf(settings.hasSeenWelcome()) }
    var askedNotifications by rememberSaveable { mutableStateOf(settings.hasAskedNotifications()) }
    val step = FirstRun.step(
        seenWelcome = seenWelcome,
        habitOwed = if (habits.loading) null else habits.needingName != null,
        askedNotifications = askedNotifications,
        joiningAccount = sync.joining,
    )

    val widgetPage = rememberWidgetPage(container, step, completed)
    val endWelcome = { exit: FirstRun.Exit ->
        settings.markWelcomeSeen()
        seenWelcome = true
        if (!FirstRun.asksNotificationsAfter(exit)) {
            // Recorded as raised without raising it: the flag's job is to keep the launch-time
            // dialog from appearing twice, and a skip has decided it should not appear at all.
            settings.markNotificationsAsked()
            askedNotifications = true
            container.nudges.launchRearm()
        }
    }

    // Hoisted above the switch so entering and leaving the presence gate never destroys the nav
    // controller — the active tab and back stack survive re-auth.
    val navController = rememberNavController()
    // Each start owes one update check, settled by whichever surface it lands on.
    val updateTurn = remember { UpdateCheckTurn() }
    LifecycleStartEffect(updateTurn) {
        updateTurn.onStart()
        onStopOrDispose { }
    }
    val surface = rootSurface(
        step = step,
        resolvingTaps = resolvingTaps,
        request = gateRequest,
        widgetPageDue = widgetPage.due,
        celebrating = completed != null,
    )
    when (surface) {
        // No BackHandler by design: the surfaces around it map back to dismiss, which
        // returns the user to what they were doing, and there is nothing here to return to.
        // Back leaves the app and the welcome is owed again — only ending it writes it.
        RootSurface.WELCOME -> WelcomeScreen(
            onFinished = { endWelcome(FirstRun.Exit.FINISHED) },
            onSkipped = { endWelcome(FirstRun.Exit.SKIPPED) },
        )

        RootSurface.BLANK -> Unit

        // Back is the screen's own: before the download it returns to naming, and during it leaves the app.
        RootSurface.JOIN_ACCOUNT -> JoinAccountScreen(syncViewModel)
        RootSurface.NAME_HABIT -> NamingStep(habits, habitsViewModel, onSignIn = syncViewModel::startJoin)

        RootSurface.HABIT_PICKER -> {
            // Back drops the request, as on the gate.
            BackHandler { presenceCheck.clear() }
            HabitPickerScreen(
                active = habits.active,
                onPick = onHabitPicked,
                onDismiss = { presenceCheck.clear() },
            )
        }

        RootSurface.GATE -> RootGate(gateRequest, habits, onGatePassed, onDismiss = { presenceCheck.clear() })

        RootSurface.WIDGET_PAGE -> {
            BackHandler(onBack = widgetPage::markSeen)
            WidgetPageScreen(onAddWidget = widgetPage.onAddWidget, onDone = widgetPage::markSeen)
        }

        RootSurface.APP -> {
            // Gated on the step, not on sitting below the welcome, so no reordering of the surfaces
            // can raise the dialog ahead of the tour. Outside the gate too: PresenceGate raises its
            // own request, and two stacked system dialogs is a dialog the user can't answer.
            val askingNotifications = step == FirstRun.Step.ASK_NOTIFICATIONS
            if (askingNotifications) {
                NotificationPermissionOnFirstOpen(settings, onAsked = container.nudges::launchRearm)
            }
            // Never in the same launch as that ask, so Play's dialog cannot land on top of it, and
            // never under the celebration.
            AppNavScaffold(
                navController,
                syncIsOn = sync.isOn,
                offerUpdates = !askingNotifications && completed == null,
                updateTurn = updateTurn,
            )
        }
    }
    if (surface != RootSurface.APP) ForfeitUpdateCheck(updateTurn)

    // Drawn over whatever is showing rather than replacing it: the celebration is a brief
    // acknowledgement, and tearing the host down for it would lose the tab the user was on. It
    // sits outside the switch because a check-out written from the notification resolves the
    // gate first, and the gate clears before the write it started completes.
    completed?.let {
        BackHandler { checkOutSignal.clear() }
        CheckOutCelebration(completed = it, onDismiss = { checkOutSignal.clear() })
    }
}

/** The naming step. No BackHandler, for the welcome's reason: there is nothing behind it to return to. */
@Composable
private fun NamingStep(habits: HabitsUiState, viewModel: HabitsViewModel, onSignIn: () -> Unit) {
    // Keyed so a second unnamed habit gets fresh fields rather than the last page's typing.
    habits.needingName?.let { entry ->
        key(entry.habit.id) {
            NameHabitScreen(
                entry = entry,
                viewModel = viewModel,
                offerSignIn = habits.needingNameIsFresh,
                onSignIn = onSignIn,
            )
        }
    }
}

/**
 * The gate a notification or the widget asked for with [request]. Full-screen and modal: the nav host
 * is not composed underneath, so nothing behind it is reachable by touch, accessibility focus, or the
 * camera. Back dismisses the gate rather than the (absent) host.
 */
@Composable
private fun RootGate(
    request: PresenceCheckSignal.Request,
    habits: HabitsUiState,
    onPassed: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val checkingIn = request.reason == Reason.CHECK_IN
    val habit = if (checkingIn) {
        habits.active.firstOrNull { it.habit.id == request.habitId }?.habit
    } else {
        habits.running
    }
    PresenceGate(
        title = gateTitle(checkingOut = !checkingIn, habitName = habit?.name),
        onAuthSuccess = onPassed,
        onDismiss = onDismiss,
    )
}

/**
 * Asks for `POST_NOTIFICATIONS` once, the first time the nav host is reached — after the welcome
 * tour and the naming step, never on the first frame of a fresh install.
 *
 * Nudges are on by default and the timer notification is the app's main surface, so waiting for
 * the first check-in to ask — which is when [PresenceGate] would — leaves a new user with every
 * notification silently dead until then, including the one telling them they haven't checked in.
 * Asking before the tour would raise the dialog before a word about the app had been on screen;
 * here it follows the tour and a reminder time the user has just chosen, so it has a reason by
 * the time it appears. Nothing else is asked at launch: the camera and its prominent disclosure
 * stay behind the gate, where a check actually needs them. A *skipped* welcome never reaches here
 * at all — see [FirstRun.asksNotificationsAfter].
 *
 * Asked once, tracked in prefs rather than inferred from the grant, because a refusal and a
 * never-asked look the same through `PackageManager` — and Android drops the dialog silently
 * after two refusals, so re-asking every cold start would be invisible noise. Declining costs
 * only notifications; every post is already guarded by `Notifier`. Below API 33 the permission
 * does not exist, so the flag is written and nothing is asked.
 *
 * [onAsked] runs once the flag is written: first run has ended, so the nudge chain it held can start.
 */
@Composable
private fun NotificationPermissionOnFirstOpen(settings: SeenPrompts, onAsked: () -> Unit) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // The outcome is deliberately unused: the grant is re-read wherever it matters, and a
        // refusal is a valid answer that must not be re-litigated on the next launch.
    }

    LaunchedEffect(Unit) {
        if (settings.hasAskedNotifications()) return@LaunchedEffect
        settings.markNotificationsAsked()
        onAsked()
        if (notificationsNeedRuntimeGrant() && !context.holdsNotificationPermission()) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
