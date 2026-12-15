package com.checkin.app.ui.welcome

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.tokens.highlight
import com.checkin.app.R
import com.checkin.app.ui.components.BrandGridMotion
import com.checkin.app.ui.components.CROSSFADE_MS
import com.checkin.app.ui.components.QUICK_MS
import com.checkin.app.ui.components.Spacing

/** The brand mark in the card's header, at a notification's small-icon size. */
private val GLIMPSE_ICON_SIZE = 16.dp

/** The card arrives growing from this much of its size, as a heads-up notification does. */
private const val ARRIVAL_SCALE = 0.94f

/**
 * The habit reminder as the app writes it, drawn in the app's own look rather than any system's
 * shade: the mark and app name, a title and body from the reminder's own copy for an example habit,
 * and its three actions. It arrives once, as the line starts typing: the card drops in from above,
 * growing to full size and fading up, and its rows fill in one after another at the mark's settle
 * stagger, header first and actions last, so the reminder reads as just delivered.
 */
@Composable
internal fun ReminderGlimpse(time: GlimpseTime) {
    val drop = with(LocalDensity.current) { Spacing.Xxl.toPx() }
    val crossfade = CROSSFADE_MS.toLong()
    val accent = SparkTheme.colors.supportVariant
    val quiet = SparkTheme.colors.onBackgroundVariant

    /** Row [index] fading up: each starts a stagger after the last, once the card is half in. */
    fun Modifier.fillsIn(index: Int) = graphicsLayer {
        alpha =
            time.progress(startMs = crossfade / 2 + index * BrandGridMotion.STAGGER_MS, durationMs = QUICK_MS.toLong())
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val arrived = FastOutSlowInEasing.transform(time.progress(startMs = 0L, durationMs = crossfade))
                transformOrigin = TransformOrigin(0.5f, 0f)
                translationY = -drop * (1f - arrived)
                val scale = ARRIVAL_SCALE + (1f - ARRIVAL_SCALE) * arrived
                scaleX = scale
                scaleY = scale
                alpha = arrived
            }
            .background(SparkTheme.colors.backgroundVariant, SparkTheme.shapes.large)
            .padding(Spacing.M),
        verticalArrangement = Arrangement.spacedBy(Spacing.Xs),
    ) {
        Row(
            modifier = Modifier.fillsIn(0),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.S),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_stat_check_in),
                contentDescription = null,
                modifier = Modifier.size(GLIMPSE_ICON_SIZE),
                tint = accent,
            )
            Text(text = stringResource(R.string.app_name), style = SparkTheme.typography.caption, color = quiet)
        }
        Text(
            text = stringResource(R.string.nudge_not_started_title_1, stringResource(R.string.habit_example_reading)),
            style = SparkTheme.typography.body1.highlight,
            color = SparkTheme.colors.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillsIn(1),
        )
        Text(
            text = stringResource(R.string.nudge_not_started_body_6),
            style = SparkTheme.typography.body2,
            color = quiet,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillsIn(2),
        )
        Row(modifier = Modifier.fillsIn(3), horizontalArrangement = Arrangement.spacedBy(Spacing.L)) {
            listOf(R.string.check_in, R.string.nudge_action_snooze, R.string.nudge_action_skip_today).forEach {
                Text(text = stringResource(it), style = SparkTheme.typography.callout, color = accent)
            }
        }
    }
}
