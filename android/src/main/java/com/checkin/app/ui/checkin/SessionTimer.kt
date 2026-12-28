package com.checkin.app.ui.checkin

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.text.Text
import com.checkin.app.R
import com.checkin.app.ui.components.BrandGrid
import com.checkin.app.ui.components.BrandGridPulse
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.theme.CheckInAppTheme
import com.checkin.app.ui.theme.LocalAppTypography
import com.checkin.app.ui.theme.LocalTimePatterns
import com.checkin.app.ui.theme.TRACK_ALPHA
import com.checkin.app.ui.theme.tabularFigures
import com.checkin.app.util.MILLIS_PER_HOUR
import com.checkin.app.util.MILLIS_PER_MINUTE
import com.checkin.app.util.TimeFormat

/**
 * The mark's side, which is what these constants size — **not** the whole gauge. The readout sits
 * below the mark rather than inside it, and only it grows with the font scale.
 */
internal val COMPACT_MARK = 110.dp
internal val MARK_MIN = 150.dp
internal val MARK_MAX = 200.dp

/** The mark over the readout or the welcome's words, the mark giving way first to a height too short for both ([CheckInFit.markSide]). */
private class GaugeMeasurePolicy(private val markSize: Dp) : MeasurePolicy {

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val (mark, readout) = measurables
        val time = readout.measure(Constraints(maxWidth = constraints.maxWidth))
        val gap = MARK_TO_READOUT_GAP.roundToPx()
        val side =
            side(room = if (constraints.hasBoundedHeight) constraints.maxHeight - gap - time.height else Int.MAX_VALUE)
        val lattice = mark.measure(Constraints.fixed(side, side))
        val width = maxOf(side, time.width)
        return layout(width, side + gap + time.height) {
            lattice.place(Alignment.CenterHorizontally.align(side, width, layoutDirection), 0)
            time.place(Alignment.CenterHorizontally.align(time.width, width, layoutDirection), side + gap)
        }
    }

    /** With the mark as small as it goes. */
    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        side(room = 0) + MARK_TO_READOUT_GAP.roundToPx() + measurables.last().minIntrinsicHeight(width)

    private fun Density.side(room: Int): Int = CheckInFit.markSide(
        markSize.roundToPx(),
        room,
        least = MARK_MIN.roundToPx(),
        compact = COMPACT_MARK.roundToPx(),
    )
}

private val MARK_TO_READOUT_GAP = Spacing.M

/**
 * The font scale past which the readout drops to the smaller style. It is the largest type in the
 * app and so the first thing to outgrow a phone's width: at 2.0 a `readout` "12h 34m" measures
 * wider than a 360dp screen's content box, and the step down is what keeps it on one line.
 */
private const val READOUT_SHRINK_SCALE = 1.5f

/**
 * The **current session's** elapsed time, under the brand mark breathing while the session runs.
 * Zero and still between sessions.
 *
 * It shows the session rather than the day's total, and that is the whole reason it needs no label.
 * A clock starting from zero and counting up is unambiguous by convention; one resuming from the
 * day's accumulated total reads as a paused stopwatch — a mechanic the app deliberately does not
 * have — and leaves a user mid-session doing arithmetic to answer "how long have I been sitting
 * here". The day's total is stated directly below, by [SessionsPill].
 *
 * **The lattice is motion, not measurement**: it says only whether a session is open (see
 * [BrandGridPulse]). The description states the elapsed time and nothing about the mark.
 *
 * **The readout sits below the mark rather than inside it, and it gives up size before it gives up
 * a line.** Enclosing it in the mark would bound `sp` text by a `dp` box, so a raised font scale
 * would clip or wrap it with nothing reporting that. Stacking removes that bound but not the
 * screen's: the clock is the app's largest type and at a large scale it is wider than a narrow
 * phone. So it is `maxLines = 1` and steps down a style past [READOUT_SHRINK_SCALE], since a wrapped
 * clock is a wrong number on screen rather than a small one.
 *
 * [markSize] is the mark's side where the height it is given holds it; short of that the mark gives way.
 */
@Composable
internal fun SessionTimer(elapsedMs: Long, running: Boolean, modifier: Modifier = Modifier, markSize: Dp = MARK_MAX) {
    val patterns = LocalTimePatterns.current
    val description = stringResource(R.string.cd_timer_gauge, TimeFormat.durationShort(elapsedMs, patterns))

    Layout(
        measurePolicy = remember(markSize) { GaugeMeasurePolicy(markSize) },
        // One announcement for the pair. Read as separate nodes the mark contributes nothing and
        // the readout arrives without the phrase that says which clock it is.
        modifier = modifier.clearAndSetSemantics { contentDescription = description },
        content = {
            BrandGridPulse(
                running = running,
                color = SparkTheme.colors.main,
                trackColor = SparkTheme.colors.main.copy(alpha = TRACK_ALPHA),
            )
            Text(
                text = TimeFormat.durationLive(elapsedMs, patterns),
                // Two reasons to step down, and only the second is an overflow: a short viewport, where
                // the screen scrolls anyway and the smaller style simply buys room; and a font scale at
                // which the larger one no longer fits a narrow phone on one line.
                style = if (markSize < MARK_MIN || LocalDensity.current.fontScale >= READOUT_SHRINK_SCALE) {
                    LocalAppTypography.current.readoutCompact
                } else {
                    LocalAppTypography.current.readout
                }.tabularFigures(),
                maxLines = 1,
            )
        },
    )
}

/**
 * What stands in the gauge's place until a habit's first check-in, where a readout could only be zero:
 * the mark at the gauge's size, settling and then still, over an invitation. The message says that any
 * length counts and leaves the action to the button. Every new habit shows this, so the words must suit
 * a third habit as well as a first and never welcome anyone to the app.
 */
@Composable
internal fun FirstCheckInWelcome(modifier: Modifier = Modifier, markSize: Dp = MARK_MAX) {
    Layout(
        measurePolicy = remember(markSize) { GaugeMeasurePolicy(markSize) },
        modifier = modifier,
        content = {
            BrandGrid(color = SparkTheme.colors.main, settle = true)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.empty_checkin_title),
                    style = LocalAppTypography.current.titleLarge,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(Spacing.Xs))
                Text(
                    text = stringResource(R.string.empty_checkin_message),
                    style = SparkTheme.typography.body2,
                    color = SparkTheme.colors.onBackgroundVariant,
                    textAlign = TextAlign.Center,
                )
            }
        },
    )
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SessionTimerRunningPreview() {
    CheckInAppTheme {
        Box(modifier = Modifier.padding(Spacing.L)) {
            SessionTimer(elapsedMs = 5 * MILLIS_PER_HOUR + 45 * MILLIS_PER_MINUTE, running = true)
        }
    }
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun FirstCheckInWelcomePreview() {
    CheckInAppTheme {
        Box(modifier = Modifier.padding(Spacing.L)) {
            FirstCheckInWelcome()
        }
    }
}

/** Between sessions the grid is still, which is the whole of what it says about state. */
@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SessionTimerAtRestPreview() {
    CheckInAppTheme {
        Box(modifier = Modifier.padding(Spacing.L)) {
            SessionTimer(elapsedMs = 0L, running = false)
        }
    }
}
