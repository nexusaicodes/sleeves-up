package com.checkin.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.tokens.highlight
import com.checkin.app.R
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.ui.theme.LocalTimePatterns
import com.checkin.app.ui.theme.tabularFigures
import com.checkin.app.util.TimeFormat

/**
 * One session as a ledger row — the clock range it covered, and what that came to.
 *
 * **Two columns and no label**, because a third would only paraphrase one of these. A word for where
 * in the day it fell ("Morning") restates the start time sitting beside it, and an ordinal restates
 * both the row order and the session count in the header directly above.
 *
 * **Nothing here ticks.** The open interval shows `ongoing` in place of an end time and a pulse in
 * place of a duration, because a second live clock beside the gauge is a number the user has to
 * reconcile with the one above it. The gauge is where elapsed time is read; this list is the shape
 * of the day.
 *
 * Shared by the Check-In screen's today list and the History tab's selected day, which are the same
 * ledger over different days — a second copy is how the two would come to render a session
 * differently depending on which tab you were looking at it from.
 *
 * **No third column**: a time-of-day word restates the start time, an ordinal restates the row
 * order and count, and a length label grades the session.
 */
@Composable
internal fun SessionIntervalRow(session: CheckInSession) {
    val patterns = LocalTimePatterns.current
    val stoppedAt = session.stoppedAt
    val running = stoppedAt == null
    val color = if (running) SparkTheme.colors.main else SparkTheme.colors.onSurface
    val end = if (stoppedAt == null) {
        stringResource(R.string.session_in_progress)
    } else {
        TimeFormat.clock(stoppedAt, patterns)
    }
    val range = stringResource(R.string.session_range, TimeFormat.clock(session.startedAt, patterns), end)
    // Spoken form of the row. An open one needs no join: the pulse carries no text, and `range`
    // already ends in "ongoing".
    val duration = session.duration?.takeUnless { running }?.let { TimeFormat.durationShort(it, patterns) }
    val rowDescription = duration?.let { stringResource(R.string.cd_session_row, range, it) } ?: range

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.Xs)
            // One announcement per row: read as separate nodes it arrives as disconnected fragments.
            .clearAndSetSemantics { contentDescription = rowDescription },
        horizontalArrangement = Arrangement.spacedBy(Spacing.S),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = range,
            // Tabular so no digit's width shifts the range; rows stack into a column when their
            // hours have the same number of digits (an unpadded hour moves a 10:xx row along).
            style = SparkTheme.typography.caption.tabularFigures(),
            color = color,
            maxLines = 1,
            // The range is the column that absorbs the squeeze, so it states when it has been cut:
            // at a large font scale it can outgrow what is left beside the duration, and a clipped
            // clock time would end mid-character with nothing to say so.
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier.width(durationColumnWidth()),
            contentAlignment = Alignment.CenterEnd,
        ) {
            if (running) {
                OngoingPulse(color = color)
            } else {
                Text(
                    text = duration.orEmpty(),
                    style = SparkTheme.typography.caption.highlight.tabularFigures(),
                    color = color,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * The open session's mark: three dots breathing in sequence, in the duration column's place.
 *
 * Drawn rather than an emoji glyph, which would vary by device font, ignore the theme colour and sit
 * on its own baseline. It holds still when the system animation scale is off (see
 * [animationsEnabled]).
 */
@Composable
private fun OngoingPulse(color: Color) {
    val animated = animationsEnabled()
    val transition = rememberInfiniteTransition(label = "ongoing")

    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.Xs)) {
        repeat(PULSE_DOTS) { dot ->
            val alpha by transition.animateFloat(
                initialValue = PULSE_MIN_ALPHA,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(PULSE_CYCLE_MS),
                    repeatMode = RepeatMode.Reverse,
                    // Once, at the start: a delay in the animation itself would repeat every cycle and
                    // drift the dots apart.
                    initialStartOffset = StartOffset(dot * PULSE_STAGGER_MS),
                ),
                label = "ongoing-dot-$dot",
            )
            Box(
                modifier = Modifier
                    .size(DOT_SIZE_SMALL)
                    .alpha(if (animated) alpha else 1f)
                    .background(color, SparkTheme.shapes.full),
            )
        }
    }
}

/**
 * The amount column: wide enough for the widest duration a row can print, so a settled duration and
 * the pulse share one slot and the figures stack instead of ragging with the range beside them.
 *
 * **Sized from the shipped fonts, not by eye.** With tabular figures every two-digit-hours duration is
 * as wide as "12h 59m": 50.1dp in Manrope SemiBold at caption's 12sp, 54.9dp for Spanish's
 * "12 h 59 m", 57.0dp for Arabic's "12 س 59 د" in Plex Arabic and 57.6dp for Hindi's "12 घं 59 मि" in
 * Plex Devanagari (Medium, the highlight weight, is narrower in each). [DURATION_COLUMN] is the widest
 * plus 2.4dp, so a new language's units are measured before they ship.
 *
 * **It scales with the font, and that is not polish.** The width is `dp` while the text is `sp`, and
 * the duration is `maxLines = 1` with no ellipsis, so a column that holds "12h 59m" at one scale
 * renders it as a bare "12h" at a larger one: a wrong number rather than a clipped one. Caption's 12sp
 * still scales linearly at 2.0, the largest system font scale, so [DURATION_COLUMN_MAX] is twice the
 * base: 115dp of Hindi duration in a 120dp column.
 *
 * The range gives way instead, which is the correct order of sacrifice: a shortened clock range still
 * reads as one, a shortened duration reads as a different duration. At 2.0 on a 360dp phone the range
 * keeps 192dp of a 320dp row and ellipsizes.
 */
private val DURATION_COLUMN = 60.dp
private val DURATION_COLUMN_MAX = 120.dp

@Composable
private fun durationColumnWidth(): Dp =
    (DURATION_COLUMN * LocalDensity.current.fontScale).coerceIn(DURATION_COLUMN, DURATION_COLUMN_MAX)

private const val PULSE_DOTS = 3
private const val PULSE_CYCLE_MS = 600
private const val PULSE_STAGGER_MS = 200
private const val PULSE_MIN_ALPHA = 0.25f
