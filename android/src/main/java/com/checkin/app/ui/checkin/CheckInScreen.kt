package com.checkin.app.ui.checkin

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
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
import com.adevinta.spark.components.surface.Surface
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.ChevronHorizontalDown
import com.adevinta.spark.icons.ChevronHorizontalUp
import com.adevinta.spark.icons.LeboncoinIcons
import com.adevinta.spark.tokens.highlight
import com.checkin.app.R
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.session.SessionClock
import com.checkin.app.ui.components.EXPAND_MS
import com.checkin.app.ui.components.EmptyState
import com.checkin.app.ui.components.LocalRowInset
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.RowGroup
import com.checkin.app.ui.components.SCREEN_GUTTER
import com.checkin.app.ui.components.SessionIntervalRow
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.animationsEnabled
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
 * The screen is deliberately a fixed, non-scrolling [Column]: the timer and the primary action must
 * both be reachable in one glance and one thumb reach on a phone. Where there is room, the day's
 * intervals expand into a bounded list that scrolls inside itself so nothing around it moves; where
 * there isn't, the whole screen scrolls instead. What it never does is let the list grow into the
 * primary action's space.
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

    // Elapsed ticker is screen-driven, so it only runs while this screen is composed. The arithmetic
    // is `SessionClock`'s, shared with the notification so the two cannot disagree about the floor.
    // Seeded with the real figure, so a return to the screen never shows a frame of 0:00, and woken
    // on each whole second of the session, so a late tick never skips a second on the readout.
    val startTime = uiState.currentSessionStartTime
    var elapsed by remember(startTime) {
        val runningSince = startTime?.takeIf { uiState.isRunning }
        mutableLongStateOf(runningSince?.let { SessionClock.elapsedMs(System.currentTimeMillis(), it) } ?: 0L)
    }
    LaunchedEffect(uiState.isRunning, startTime) {
        if (uiState.isRunning && startTime != null) {
            while (isActive) {
                elapsed = SessionClock.elapsedMs(System.currentTimeMillis(), startTime)
                delay(MILLIS_PER_SECOND - elapsed % MILLIS_PER_SECOND)
            }
        } else {
            elapsed = 0L
        }
    }

    // The gauge is the open session alone, and zero between sessions — never the day's total; see
    // SessionTimer for why. The day's total is stated below instead, and the notification's chronometer
    // counts this same figure.
    val sessionElapsed = if (uiState.isRunning) elapsed else 0L

    // The list shows the running interval alongside the closed ones, so the day's total counts the
    // hours being worked right now rather than lagging a check-out behind. With the gauge showing
    // the session alone, this is the only place the day's volume appears on this screen. An interval
    // opened on a previous day isn't in today's list, so it contributes to neither — the ticker
    // still runs off it, but today's figures stay today's.
    val runningElapsed = elapsed.takeIf {
        uiState.isRunning && uiState.todaySessions.any { session -> session.stoppedAt == null }
    }
    val sessionsTotal = uiState.todaySessions.sumOf { it.duration ?: 0L } + (runningElapsed ?: 0L)

    // Owned here rather than by TodaySessions: whether the day's intervals are open decides how much
    // room the layout has left, and therefore which branch below can hold it.
    var sessionsExpanded by rememberSaveable { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val shortViewport = maxHeight < COMPACT_HEIGHT_THRESHOLD
        // The mark's side alone; the readout below it is budgeted separately (see COMPACT_MARK).
        val markSize = if (shortViewport) COMPACT_MARK else (maxHeight * 0.26f).coerceIn(MARK_MIN, MARK_MAX)

        // What an expanded list may claim: whatever is left once the chrome, the gauge and the
        // primary action are paid for. A Column measures non-weighted children in declaration order,
        // so an unbounded list declared above the button would take the button's space and coerce it
        // to zero height — the action would silently vanish rather than the list being capped.
        val chrome = innerPadding.calculateTopPadding() + TOP_GAP +
            innerPadding.calculateBottomPadding() + ACTION_BOTTOM_GAP
        // The text rows in that estimate grow with the user's font scale while the button does not,
        // so the allowance has to shrink by the same amount or the guarantee only holds at 1.0.
        val textGrowth = TEXT_CONTENT_HEIGHT * (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
        val listMax = (maxHeight - chrome - markSize - FIXED_CONTENT_HEIGHT - textGrowth)
            .coerceIn(0.dp, SESSION_LIST_MAX)

        // A weighted Column clips rather than scrolls once content outgrows the viewport. Short
        // viewports (landscape, very small phones, large font scales) fall back to a scrolling
        // layout, as does an expanded list with too little room left to be worth bounding.
        val scrolls = shortViewport || (sessionsExpanded && listMax < SESSION_LIST_MIN)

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
            Text(
                text = TimeFormat.dateKeyWithWeekday(uiState.todayDateKey, LocalTimePatterns.current).orEmpty(),
                style = SparkTheme.typography.body2.highlight,
                color = SparkTheme.colors.onBackgroundVariant,
            )

            // Splits the free space ~0.6 : 1 above and below the gauge, which drops it roughly 15%
            // of the viewport from the top and leaves the action sitting in the thumb arc.
            if (scrolls) Spacer(Modifier.height(Spacing.S)) else Spacer(Modifier.weight(0.6f))

            when {
                // Whether this is a first run is a DB read away, so the slot is held at the gauge's
                // size until the answer arrives. Rendering the welcome meanwhile would flash "get
                // started" at a user with months of history, every time they open the app.
                uiState.loading -> Spacer(Modifier.height(markSize + MARK_TO_READOUT_GAP + READOUT_HEIGHT))

                uiState.hasEverTracked -> SessionTimer(
                    elapsedMs = sessionElapsed,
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

            if (scrolls) Spacer(Modifier.height(Spacing.M)) else Spacer(Modifier.weight(1f))

            // Sessions sit above the button so expanding them grows upward into the spacers. The
            // primary action stays pinned to the bottom and never moves under the user's thumb.
            if (uiState.todaySessions.isNotEmpty()) {
                TodaySessions(
                    sessions = uiState.todaySessions,
                    total = sessionsTotal,
                    expanded = sessionsExpanded,
                    onToggle = { sessionsExpanded = !sessionsExpanded },
                    // The outer Column already scrolls in that branch; a scroller nested inside it
                    // would be measured with unbounded height and crash.
                    listMaxHeight = listMax.takeUnless { scrolls },
                )
                Spacer(modifier = Modifier.height(Spacing.M))
            }

            CheckInOutButton(
                isRunning = uiState.isRunning,
                habitName = uiState.habitName,
                onCheckIn = { viewModel.requestCheckIn() },
                onCheckOut = { viewModel.requestCheckOut() },
            )
        }
    }
}

/**
 * Check-In with every habit archived: the empty state where the gauge stands, over **Restore habit**
 * and **New habit**, the action where Check In stands; the whole screen scrolls in a short viewport, as
 * [CheckInScreen] does. New habit keeps the primary's ink, since brass is the check-in's own colour. A
 * habit is never deleted, so with none active there is always one to restore.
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
            Button.Ghost(onClick = onRestoreHabit, text = stringResource(R.string.empty_no_habit_restore))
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

private val COMPACT_HEIGHT_THRESHOLD = 560.dp

/**
 * Drops the date row below the top bar by a screen's top inset, so the first line sits where every
 * other tab's does. Counted into the fit budget's chrome as well as applied, like [ACTION_BOTTOM_GAP].
 */
private val TOP_GAP = Spacing.L

/**
 * Lifts the primary action clear of the navigation bar, above the system inset. Counted into the fit
 * budget as well as applied as padding, or an expanded session list reclaims exactly this much and
 * the gap closes again on the one layout that needs it most.
 */
private val ACTION_BOTTOM_GAP = Spacing.L

/**
 * The primary action's height, and a term of [FIXED_CONTENT_HEIGHT] below rather than a loose
 * literal at the button: a `Column` measures its non-weighted children in declaration order, so this
 * is space the session list cannot have, and changing it at the call site alone would leave the fit
 * budget describing a button that is no longer this tall.
 */
private val ACTION_HEIGHT = 64.dp

/**
 * Date row + the collapsed sessions pill + its spacer + [ACTION_HEIGHT] + the gauge's readout row
 * and the gap above it, plus breathing room.
 *
 * The readout is counted here rather than with the mark because only it grows with the font scale
 * (see [COMPACT_MARK]): the mark is subtracted from the budget separately, and the readout's growth
 * is charged through [TEXT_CONTENT_HEIGHT]. Anything that changes the collapsed pill's height has
 * to move this too.
 */
private val FIXED_CONTENT_HEIGHT = 236.dp

/**
 * The part of that which is text, and so scales with the user's font-size setting — the date row,
 * the pill's label, and the gauge's readout, which is the largest type on the screen and so the
 * term that moves this figure most. It errs high because the two errors are not symmetric:
 * over-stating it costs the expanded list a little room, while under-stating it pushes the primary
 * action off the bottom.
 */
private val TEXT_CONTENT_HEIGHT = 116.dp

/**
 * The most an expanded list may claim, its [Spacing.S] gap below the pill included. Each session is a
 * tile of one caption line (16dp) with [LEDGER_ROW_PADDING] and the row's own [Spacing.Xs] above and
 * below, 40dp, the tiles [Spacing.Xxs] apart: four rows show whole (176dp with the fifth's gap) and about
 * half of a fifth, so a longer day's cut reads as more to scroll rather than as a stray rule.
 */
private val SESSION_LIST_MAX = 200.dp

/** Below this an expanded list shows two rows at most, so the whole screen scrolls instead. */
private val SESSION_LIST_MIN = 96.dp

/** A ledger tile's vertical padding around its row, which keeps a caption line off the tile's corners. */
private val LEDGER_ROW_PADDING = Spacing.S

// The mark's three sizes, the gap and the readout's height are the remaining terms in this budget
// and live in SessionTimer.kt, beside the composable they size.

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
                    .size(28.dp)
                    .align(Alignment.CenterVertically),
            )
            Spacer(modifier = Modifier.width(Spacing.M))
            // Names the habit, because the switcher is the only other place that says which record
            // this button writes to. One line, ellipsized: the button's height is a term in this
            // screen's fit budget, so a long name gives way rather than growing it. Bare only for a
            // habit still owed a name, which the first-run naming step keeps from ever reaching this
            // screen.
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

/**
 * Collapsed by default so the screen holds one viewport; expanding reveals the day's intervals in a
 * bounded, internally-scrolling list rather than growing the page.
 *
 * A non-null [listMaxHeight] bounds the expanded list, gap included, and lets it scroll inside
 * itself. Null means the caller's layout scrolls as a whole, so the list renders in full: a scroller
 * nested in it would be measured with unbounded height and crash.
 */
@Composable
private fun TodaySessions(
    sessions: List<CheckInSession>,
    total: Long,
    expanded: Boolean,
    onToggle: () -> Unit,
    listMaxHeight: Dp?,
) {
    val patterns = LocalTimePatterns.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // A contained pill, centred on the gauge's own axis rather than spanning the width: the
        // day's total reads as a figure this way instead of as a list header with a chevron.
        Surface(
            onClick = onToggle,
            shape = SparkTheme.shapes.extraLarge,
            color = SparkTheme.colors.backgroundVariant,
            contentColor = SparkTheme.colors.onBackgroundVariant,
            // Height goes on the Surface and the tighter padding inside it, so the pill can look
            // compact without its touch target dropping below the minimum.
            modifier = Modifier.heightIn(min = MIN_TOUCH_TARGET),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = Spacing.L, vertical = Spacing.S),
                horizontalArrangement = Arrangement.spacedBy(Spacing.S),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        R.string.todays_sessions_summary,
                        pluralStringResource(R.plurals.sessions_count, sessions.size, sessions.size),
                        TimeFormat.durationShort(total, patterns),
                    ),
                    style = SparkTheme.typography.body2,
                )
                Icon(
                    sparkIcon = if (expanded) {
                        LeboncoinIcons.ChevronHorizontalUp
                    } else {
                        LeboncoinIcons.ChevronHorizontalDown
                    },
                    contentDescription = stringResource(
                        if (expanded) R.string.cd_collapse_sessions else R.string.cd_expand_sessions,
                    ),
                )
            }
        }

        val animated = animationsEnabled()
        AnimatedVisibility(
            visible = expanded,
            modifier = Modifier.fillMaxWidth(),
            enter = if (animated) fadeIn(expand()) + expandVertically(expand()) else EnterTransition.None,
            exit = if (animated) fadeOut(expand()) + shrinkVertically(expand()) else ExitTransition.None,
        ) {
            // One untitled group of tiles, so the opened list reads as the pill's content. Bounded, it
            // scrolls inside itself below its gap, so a long day can't push the layout past the
            // viewport; unbounded, the screen is the scroller and the group renders in full.
            val bounded = listMaxHeight?.let { max ->
                Modifier
                    .heightIn(max = max)
                    .padding(top = Spacing.S)
                    .verticalScroll(rememberScrollState())
            } ?: Modifier.padding(top = Spacing.S)
            RowGroup(modifier = bounded) {
                sessions.forEach { session ->
                    row {
                        Box(
                            modifier = Modifier.padding(
                                horizontal = LocalRowInset.current,
                                vertical = LEDGER_ROW_PADDING,
                            ),
                        ) {
                            SessionIntervalRow(session)
                        }
                    }
                }
            }
        }
    }
}

/** The `expand` motion, for each property the session list's open and close animates. */
private fun <T> expand(): FiniteAnimationSpec<T> = tween(EXPAND_MS)
