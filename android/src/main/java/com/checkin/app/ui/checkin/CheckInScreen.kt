package com.checkin.app.ui.checkin

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.ButtonSize
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.buttons.Primary
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.tokens.highlight
import com.checkin.app.R
import com.checkin.app.session.SessionClock
import com.checkin.app.ui.components.EmptyState
import com.checkin.app.ui.components.SAMPLE_DATE_KEY
import com.checkin.app.ui.components.SCREEN_GUTTER
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.animationsEnabled
import com.checkin.app.ui.components.measuredOnly
import com.checkin.app.ui.components.sampleSessions
import com.checkin.app.ui.components.snackbarFloor
import com.checkin.app.ui.theme.CheckInAppTheme
import com.checkin.app.ui.theme.LocalAppTypography
import com.checkin.app.ui.theme.LocalTimePatterns
import com.checkin.app.ui.theme.SparkColorScope
import com.checkin.app.ui.theme.startActionColors
import com.checkin.app.ui.theme.stopActionColors
import com.checkin.app.util.MILLIS_PER_SECOND
import com.checkin.app.util.TimeFormat
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * The Check-In tab: the timer and the primary action, both reachable in one glance and one thumb reach
 * on a phone, over the day's sessions ([CheckInLayout] fits them).
 *
 * While every habit is archived there is nothing to check in to, and the screen is [NoActiveHabit]:
 * [onNewHabit] opens the editor on a new habit, [onRestoreHabit] the archived list.
 */
@Composable
fun CheckInScreen(
    innerPadding: PaddingValues,
    onNewHabit: () -> Unit,
    onRestoreHabit: () -> Unit,
    viewModel: CheckInViewModel = viewModel(factory = CheckInViewModel.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // Roll the date window forward when the screen resumes. A no-op unless the day has actually
    // changed — see `dayTrigger`, where deduping the tick is what keeps this screen's Room
    // subscriptions alive across a resume.
    LifecycleResumeEffect(Unit) {
        viewModel.onResumed()
        onPauseOrDispose { }
    }

    if (uiState.noActiveHabit) {
        NoActiveHabit(innerPadding, onNewHabit = onNewHabit, onRestoreHabit = onRestoreHabit)
        return
    }

    // The presence gate is rendered full-screen by AppNavScaffold, above the chrome — not here — so
    // the camera preview and the gate's own controls aren't covered by the bottom nav.
    var sessionsExpanded by rememberSaveable { mutableStateOf(false) }
    CheckInContent(
        uiState = uiState,
        elapsed = rememberSessionElapsed(uiState.isRunning, uiState.currentSessionStartTime),
        innerPadding = innerPadding,
        sessionsExpanded = sessionsExpanded,
        onToggleSessions = { sessionsExpanded = !sessionsExpanded },
        onCheckIn = { viewModel.requestCheckIn() },
        onCheckOut = { viewModel.requestCheckOut() },
    )
}

/**
 * The open session's length so far, ticking while this is composed, and zero between sessions. The
 * arithmetic is [SessionClock]'s, shared with the notification so the two cannot disagree about the
 * floor. Seeded with the real figure, so a return to the screen never shows a frame of 0:00, and woken
 * on each whole second of the session, so a late tick never skips a second on the readout.
 */
@Composable
private fun rememberSessionElapsed(running: Boolean, startTime: Long?): Long {
    var elapsed by remember(startTime) {
        val runningSince = startTime?.takeIf { running }
        mutableLongStateOf(runningSince?.let { SessionClock.elapsedMs(System.currentTimeMillis(), it) } ?: 0L)
    }
    LaunchedEffect(running, startTime) {
        if (running && startTime != null) {
            while (isActive) {
                elapsed = SessionClock.elapsedMs(System.currentTimeMillis(), startTime)
                delay(MILLIS_PER_SECOND - elapsed % MILLIS_PER_SECOND)
            }
        } else {
            elapsed = 0L
        }
    }
    return if (running) elapsed else 0L
}

/** The tab as drawn, [elapsed] being the open session's length so far and zero between sessions. */
@Composable
private fun CheckInContent(
    uiState: CheckInUiState,
    elapsed: Long,
    innerPadding: PaddingValues,
    sessionsExpanded: Boolean,
    onToggleSessions: () -> Unit,
    onCheckIn: () -> Unit,
    onCheckOut: () -> Unit,
) {
    // The list shows the running interval alongside the closed ones, so the day's total counts the
    // hours being worked right now rather than lagging a check-out behind. With the gauge showing
    // the session alone, this is the only place the day's volume appears on this screen. An interval
    // opened on a previous day isn't in today's list, so it contributes to neither — the ticker
    // still runs off it, but today's figures stay today's.
    val runningElapsed = elapsed.takeIf {
        uiState.isRunning && uiState.todaySessions.any { session -> session.stoppedAt == null }
    }
    val sessionsTotal = uiState.todaySessions.sumOf { it.duration ?: 0L } + (runningElapsed ?: 0L)
    val hasSessions = uiState.todaySessions.isNotEmpty()

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val markSize = if (maxHeight < COMPACT_HEIGHT_THRESHOLD) {
            COMPACT_MARK
        } else {
            (maxHeight * 0.26f).coerceIn(MARK_MIN, MARK_MAX)
        }
        CheckInLayout(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    top = innerPadding.calculateTopPadding() + TOP_GAP,
                    bottom = innerPadding.calculateBottomPadding() + ACTION_BOTTOM_GAP,
                ),
            date = {
                Text(
                    text = TimeFormat.dateKeyWithWeekday(uiState.todayDateKey, LocalTimePatterns.current).orEmpty(),
                    style = SparkTheme.typography.body2.highlight,
                    color = SparkTheme.colors.onBackgroundVariant,
                    textAlign = TextAlign.Center,
                )
            },
            gauge = { Gauge(uiState, elapsed, markSize) },
            pill = if (hasSessions) {
                { SessionsPill(uiState.todaySessions.size, sessionsTotal, sessionsExpanded, onToggleSessions) }
            } else {
                null
            },
            sessions = { if (hasSessions) SessionsLedger(uiState.todaySessions, visible = sessionsExpanded) },
            action = {
                CheckInOutButton(
                    isRunning = uiState.isRunning,
                    habitName = uiState.habitName,
                    onCheckIn = onCheckIn,
                    onCheckOut = onCheckOut,
                )
            },
        )
    }
}

/**
 * The open session alone, and zero between sessions — never the day's total; see [SessionTimer] for
 * why. The day's total is stated below it instead, and the notification's chronometer counts this same
 * figure.
 */
@Composable
private fun Gauge(uiState: CheckInUiState, elapsed: Long, markSize: Dp) {
    when {
        // Whether this is a first run is a DB read away, so the slot is held at the gauge's
        // size until the answer arrives. Rendering the welcome meanwhile would flash "get
        // started" at a user with months of history, every time they open the app.
        uiState.loading -> SessionTimer(
            elapsedMs = 0L,
            running = false,
            markSize = markSize,
            modifier = Modifier.measuredOnly(),
        )

        uiState.hasEverTracked -> SessionTimer(
            elapsedMs = elapsed,
            running = uiState.isRunning,
            markSize = markSize,
        )

        // The first-run empty state, shown instead of a gauge that would only ever read zero.
        // The brand mark rather than an action icon, and a title with no message: this is the
        // one moment on the screen that introduces the app instead of asking for something,
        // and the button below already states the action.
        else -> EmptyState(
            icon = painterResource(R.drawable.ic_stat_check_in),
            title = stringResource(R.string.empty_checkin_title),
            tint = SparkTheme.colors.main,
        )
    }
}

/**
 * Check-In with every habit archived: the empty state where the gauge stands, over **Restore habit**
 * and **New habit**, the action where Check In stands; the whole screen, actions included, scrolls in a
 * short viewport. New habit keeps the primary's ink, since brass is the check-in's own colour. A habit
 * is never deleted, so with none active there is always one to restore.
 */
@Composable
private fun NoActiveHabit(innerPadding: PaddingValues, onNewHabit: () -> Unit, onRestoreHabit: () -> Unit) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val scrolls = maxHeight < COMPACT_HEIGHT_THRESHOLD
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(
                    start = SCREEN_GUTTER,
                    end = SCREEN_GUTTER,
                    top = innerPadding.calculateTopPadding() + TOP_GAP,
                    bottom = innerPadding.calculateBottomPadding() + ACTION_BOTTOM_GAP,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = if (scrolls) Modifier else Modifier.weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                EmptyState(
                    icon = painterResource(R.drawable.ic_stat_check_in),
                    title = stringResource(R.string.empty_no_habit_title),
                    message = stringResource(R.string.empty_no_habit_message),
                    tint = SparkTheme.colors.main,
                )
            }
            Button.Ghost(
                onClick = onRestoreHabit,
                modifier = Modifier.snackbarFloor(),
                text = stringResource(R.string.empty_no_habit_restore),
            )
            Spacer(modifier = Modifier.height(Spacing.Xl))
            Button.Primary(
                onClick = onNewHabit,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ACTION_HEIGHT),
                size = ButtonSize.Large,
            ) {
                Text(
                    text = stringResource(R.string.habit_new),
                    // Measured unbounded for the reason the check-in button's label is.
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .wrapContentHeight(unbounded = true),
                    style = LocalAppTypography.current.actionLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Below this the gauge's mark is its compact size, and an archived-only screen scrolls. */
private val COMPACT_HEIGHT_THRESHOLD = 560.dp

/** Drops the date row below the top bar by a screen's top inset, so the first line sits where every other tab's does. */
private val TOP_GAP = Spacing.L

/** Lifts the primary action clear of the navigation bar, above the system inset. */
private val ACTION_BOTTOM_GAP = Spacing.L

private val ACTION_HEIGHT = 64.dp

/** The action's open door, the design system's action icon. */
private val ACTION_ICON_SIZE = 28.dp

@Composable
private fun CheckInOutButton(isRunning: Boolean, habitName: String?, onCheckIn: () -> Unit, onCheckOut: () -> Unit) {
    val start = startActionColors()
    val stop = stopActionColors()

    // Start/stop, read at a glance and without the label: brass to check in, ink to check out. The
    // colour animates across the switch so the change reads as one control changing state rather
    // than two buttons swapping places, and snaps when animations are off.
    val colorSpec: AnimationSpec<Color> = if (animationsEnabled()) spring() else snap()
    val containerColor by animateColorAsState(
        targetValue = if (isRunning) stop.container else start.container,
        animationSpec = colorSpec,
        label = "checkButtonContainer",
    )
    val contentColor by animateColorAsState(
        targetValue = if (isRunning) stop.content else start.content,
        animationSpec = colorSpec,
        label = "checkButtonContent",
    )

    // Spark buttons take no colours: Button.Primary draws in main/onMain, so a scoped copy of the
    // theme's colours is how this one control takes the start/stop pair. Spark draws whatever colour
    // it is handed without animating it again, so the transition above is the only one.
    SparkColorScope(transform = { copy(main = containerColor, onMain = contentColor) }) {
        Button.Primary(
            onClick = if (isRunning) onCheckOut else onCheckIn,
            modifier = Modifier
                .fillMaxWidth()
                .height(ACTION_HEIGHT),
            size = ButtonSize.Large,
        ) {
            // In the content rather than Spark's icon slot, which draws 16dp: this is the screen's
            // one action, and its mark is sized to the 64dp button.
            Icon(
                if (isRunning) DoorIcons.CheckOut else DoorIcons.CheckIn,
                contentDescription = null, // decorative — the button's text label conveys the action
                modifier = Modifier
                    .size(ACTION_ICON_SIZE)
                    .align(Alignment.CenterVertically),
            )
            Spacer(modifier = Modifier.width(Spacing.M))
            // Names the habit, because the switcher is the only other place that says which record
            // this button writes to. One line, ellipsized, so a long name gives way rather than growing
            // the button. Bare only for a habit still owed a name, which the first-run naming step keeps
            // from ever reaching this screen.
            //
            // Measured unbounded and centred: ButtonSize.Large pads 18dp above and below, leaving
            // 28dp, which actionLabel's 24dp line outgrows from a font scale of about 1.17. Drawn
            // past that padding, the line has the whole 64dp before the button's shape clips it.
            Text(
                text = when {
                    habitName == null && isRunning -> stringResource(R.string.check_out)
                    habitName == null -> stringResource(R.string.check_in)
                    isRunning -> stringResource(R.string.check_out_of, habitName)
                    else -> stringResource(R.string.check_in_to, habitName)
                },
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .wrapContentHeight(unbounded = true),
                style = LocalAppTypography.current.actionLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Preview(name = "English")
@Preview(name = "Arabic", locale = "ar")
@Preview(name = "2x font", fontScale = 2f)
@Composable
private fun CheckInContentPreview() {
    CheckInAppTheme {
        CheckInContent(
            uiState = CheckInUiState(
                loading = false,
                habitName = "Gym",
                todayDateKey = SAMPLE_DATE_KEY,
                todaySessions = sampleSessions(count = 6),
                hasEverTracked = true,
            ),
            elapsed = 0L,
            innerPadding = PaddingValues(),
            sessionsExpanded = true,
            onToggleSessions = {},
            onCheckIn = {},
            onCheckOut = {},
        )
    }
}
