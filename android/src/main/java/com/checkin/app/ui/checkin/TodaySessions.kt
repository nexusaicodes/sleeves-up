package com.checkin.app.ui.checkin

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.surface.Surface
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.icons.ChevronHorizontalDown
import com.adevinta.spark.icons.ChevronHorizontalUp
import com.adevinta.spark.icons.LeboncoinIcons
import com.checkin.app.R
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.ui.components.EXPAND_MS
import com.checkin.app.ui.components.LocalRowInset
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.RowGroup
import com.checkin.app.ui.components.SessionIntervalRow
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.components.animationsEnabled
import com.checkin.app.ui.theme.LocalTimePatterns
import com.checkin.app.util.TimeFormat

/**
 * The day's total as a contained pill, centred on the gauge's own axis rather than spanning the width: it
 * reads as a figure this way instead of as a list header with a chevron. A tap opens and closes the
 * [SessionsLedger].
 */
@Composable
internal fun SessionsPill(count: Int, total: Long, expanded: Boolean, onToggle: () -> Unit) {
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
                    pluralStringResource(R.plurals.sessions_count, count, count),
                    TimeFormat.durationShort(total, LocalTimePatterns.current),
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
}

/**
 * The day's intervals, one untitled group of tiles, so the opened list reads as the pill's content.
 * As tall as its rows up to the height it is offered, which has to be bounded, and scrolling inside
 * itself past that.
 */
@Composable
internal fun SessionsLedger(sessions: List<CheckInSession>, visible: Boolean) {
    val animated = animationsEnabled()
    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.fillMaxWidth(),
        enter = if (animated) fadeIn(expand()) + expandVertically(expand()) else EnterTransition.None,
        exit = if (animated) fadeOut(expand()) + shrinkVertically(expand()) else ExitTransition.None,
    ) {
        RowGroup(
            modifier = Modifier
                .padding(top = Spacing.S)
                .verticalScroll(rememberScrollState()),
        ) {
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

/** A ledger tile's vertical padding around its row, which keeps a caption line off the tile's corners. */
private val LEDGER_ROW_PADDING = Spacing.S

/** The `expand` motion, for each property the session list's open and close animates. */
private fun <T> expand(): FiniteAnimationSpec<T> = tween(EXPAND_MS)
