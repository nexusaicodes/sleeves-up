package com.checkin.app.ui.history

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.CalendarDotOutline
import com.adevinta.spark.icons.LeboncoinIcons
import com.checkin.app.R
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.ui.components.ConstrainedContent
import com.checkin.app.ui.components.EmptyState
import com.checkin.app.ui.components.MonthStepper
import com.checkin.app.ui.components.SAMPLE_DATE_KEY
import com.checkin.app.ui.components.SCREEN_GUTTER
import com.checkin.app.ui.components.SessionIntervalRow
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.sampleSessions
import com.checkin.app.ui.components.screenContentPadding
import com.checkin.app.ui.theme.CheckInAppTheme
import com.checkin.app.ui.theme.LocalAppTypography
import com.checkin.app.ui.theme.LocalTimePatterns
import com.checkin.app.util.TimeFormat
import java.time.LocalDate
import java.time.YearMonth

/**
 * The History tab: a calendar, and the sessions of whichever day you tap. It derives nothing — no
 * summary, no average, no ratio; that work belongs to Reports, and two tabs computing the same class
 * of figure at two scopes is how they come to disagree.
 *
 * **Width is not capped here, and that is decided in `NavigationGraph`** — this screen manages its
 * own, going two-pane on expanded widths, so it is the one destination the graph does not wrap in
 * `ConstrainedContent`.
 */
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
@Composable
fun HistoryScreen(
    innerPadding: PaddingValues,
    viewModel: HistoryViewModel = viewModel(factory = HistoryViewModel.Factory),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // Roll the date window forward when the screen resumes. Tracking start needs no re-read: it is
    // a Room flow and stays subscribed, which is exactly what `dayTrigger`'s dedupe preserves.
    LifecycleResumeEffect(Unit) {
        viewModel.onResumed()
        onPauseOrDispose { }
    }

    val windowSize = calculateWindowSizeClass(checkNotNull(LocalActivity.current))
    HistoryContent(
        uiState = uiState,
        twoPane = windowSize.widthSizeClass == WindowWidthSizeClass.Expanded,
        contentPadding = screenContentPadding(innerPadding),
        actions = remember(viewModel) {
            HistoryActions(viewModel::previousMonth, viewModel::nextMonth, viewModel::selectDay)
        },
    )
}

/** What a tap on the calendar asks for. */
private class HistoryActions(
    val onPreviousMonth: () -> Unit,
    val onNextMonth: () -> Unit,
    val onDay: (dateKey: String) -> Unit,
)

/** The tab as drawn: the calendar over the selected day, or beside it with [twoPane]. */
@Composable
private fun HistoryContent(
    uiState: HistoryUiState,
    twoPane: Boolean,
    contentPadding: PaddingValues,
    actions: HistoryActions,
) {
    val topPad = contentPadding.calculateTopPadding()
    val bottomPad = contentPadding.calculateBottomPadding()
    HistoryLayout(
        month = uiState.currentMonth,
        twoPane = twoPane,
        contentPadding = contentPadding,
        monthHeading = { MonthHeading(uiState, actions) },
        daySlotStates = daySlotProbes,
    ) { cellHeight ->
        if (twoPane) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = SCREEN_GUTTER),
                horizontalArrangement = Arrangement.spacedBy(PANE_GAP),
            ) {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentPadding = PaddingValues(top = topPad, bottom = bottomPad),
                    verticalArrangement = Arrangement.spacedBy(SECTION_SPACING),
                ) {
                    calendarItems(uiState, actions, cellHeight)
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentPadding = PaddingValues(top = topPad, bottom = bottomPad),
                    verticalArrangement = Arrangement.spacedBy(Spacing.S),
                ) {
                    item { DaySlot(uiState.selectedDateKey, uiState.selectedDaySessions) }
                }
            }
        } else {
            ConstrainedContent {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(SECTION_SPACING),
                ) {
                    calendarItems(uiState, actions, cellHeight)
                    item { DaySlot(uiState.selectedDateKey, uiState.selectedDaySessions) }
                }
            }
        }
    }
}

private fun LazyListScope.calendarItems(uiState: HistoryUiState, actions: HistoryActions, cellHeight: Dp) {
    item { MonthHeading(uiState, actions) }
    item {
        CalendarGrid(
            yearMonth = uiState.currentMonth,
            summaries = uiState.summaries,
            selectedDateKey = uiState.selectedDateKey,
            trackingStartDate = uiState.trackingStartDate,
            today = uiState.today,
            countedThrough = uiState.countedThrough,
            onDayClick = actions.onDay,
            cellHeight = cellHeight,
        )
    }
}

@Composable
private fun MonthHeading(uiState: HistoryUiState, actions: HistoryActions) {
    MonthStepper(
        label = TimeFormat.monthYear(uiState.currentMonth, LocalTimePatterns.current),
        nextEnabled = uiState.hasNextMonth,
        onPrevious = actions.onPreviousMonth,
        onNext = actions.onNextMonth,
    )
}

/** How many sessions the day slot has room for under a calendar that fits; a longer day scrolls. */
private const val LEDGER_ROWS_HELD = 3

/**
 * The day slot in each of its states, the ones the calendar leaves room for: nothing selected, a day
 * that holds nothing, and a day of [LEDGER_ROWS_HELD] sessions. A sample's, never the record's, so the
 * room is the same whichever day is tapped.
 */
private val daySlotProbes: List<@Composable () -> Unit> = listOf(
    { DaySlot(dateKey = null, sessions = emptyList()) },
    { DaySlot(SAMPLE_DATE_KEY, sessions = emptyList()) },
    { DaySlot(SAMPLE_DATE_KEY, sampleSessions(LEDGER_ROWS_HELD)) },
)

/**
 * The selected day, as the rows the record actually holds.
 *
 * Three states, and the middle one is the reason this is a slot rather than a conditional: every day
 * in the grid is tappable, including one with nothing on it and one in the future. Falling back to
 * something else there — a summary, or the previous day's rows — makes the tap read as though it
 * did nothing at all.
 *
 * There is no aggregation here beyond the day's own total, which is the sum of the rows printed
 * directly beneath it.
 */
@Composable
private fun DaySlot(dateKey: String?, sessions: List<CheckInSession>) {
    when {
        dateKey == null -> EmptyState(
            icon = LeboncoinIcons.CalendarDotOutline,
            title = stringResource(R.string.empty_day_detail_title),
            message = stringResource(R.string.empty_day_detail_message),
        )

        // The same start-aligned header a day with sessions has, so a tap on any day lands in one
        // place; the line beneath names the absence where the summary would be. The hero placeholder
        // above is for no selection only.
        sessions.isEmpty() -> DayHeader(dateKey) {
            Text(
                text = stringResource(R.string.empty_day_sessions_message),
                style = SparkTheme.typography.body2,
                color = SparkTheme.colors.onBackgroundVariant,
            )
        }

        // One item of the enclosing list, not one per session: that list spaces its items for cards,
        // and a ledger set at that pitch reads as a list of unrelated lines rather than as the shape
        // of a day. The rows carry their own 4dp, as they do on Check-In.
        else -> Column(verticalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
            DayHeader(dateKey) { DaySummary(sessions) }
            // The open session is wanted: History would otherwise render today as incomplete
            // against the Check-In screen, with nothing on the tab to explain the difference.
            sessions.forEach { session -> SessionIntervalRow(session) }
        }
    }
}

/** The selected day's date in `titleMedium`, over [detail]: the day's summary, or the line saying it holds none. */
@Composable
private fun DayHeader(dateKey: String, detail: @Composable () -> Unit) {
    Column(modifier = Modifier.padding(bottom = Spacing.Xs)) {
        TimeFormat.dateKeyWithWeekday(dateKey, LocalTimePatterns.current)?.let { date ->
            Text(
                text = date,
                style = LocalAppTypography.current.titleMedium,
            )
        }
        detail()
    }
}

/**
 * What the day held, as a subtitle in `caption`.
 *
 * The total sums only the completed intervals — an open one carries no `duration` — which is the
 * same figure the rows below print, added up. Nothing is measured against it.
 */
@Composable
private fun DaySummary(sessions: List<CheckInSession>) {
    Text(
        text = stringResource(
            R.string.day_sessions_summary,
            pluralStringResource(R.plurals.sessions_count, sessions.size, sessions.size),
            TimeFormat.durationShort(sessions.sumOf { it.duration ?: 0L }, LocalTimePatterns.current),
        ),
        style = SparkTheme.typography.caption,
        color = SparkTheme.colors.onBackgroundVariant,
    )
}

@Preview(name = "English")
@Preview(name = "Arabic", locale = "ar")
@Preview(name = "2x font", fontScale = 2f)
@Composable
private fun HistoryContentPreview() {
    val today = LocalDate.parse(SAMPLE_DATE_KEY)
    CheckInAppTheme {
        HistoryContent(
            uiState = HistoryUiState(
                currentMonth = YearMonth.from(today),
                trackingStartDate = today.withDayOfMonth(1),
                today = today,
                countedThrough = today,
                selectedDateKey = SAMPLE_DATE_KEY,
                selectedDaySessions = sampleSessions(count = 2),
            ),
            twoPane = false,
            contentPadding = screenContentPadding(PaddingValues()),
            actions = HistoryActions(onPreviousMonth = {}, onNextMonth = {}, onDay = {}),
        )
    }
}
