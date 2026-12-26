package com.checkin.app.ui.welcome

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.icons.Icon
import com.adevinta.spark.components.text.Text
import com.adevinta.spark.tokens.highlight
import com.checkin.app.R
import com.checkin.app.ui.components.GLIMPSE_DOT
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.theme.dayColor

/** The brand mark in the card's header, at a notification's small-icon size. */
private val GLIMPSE_ICON_SIZE = 16.dp

/** Check In's label pressed in, as far as a press shrinks it. */
private const val PRESSED_SCALE = 0.96f

/**
 * The habit reminder as the app writes it, drawn in the app's own look rather than any system's
 * shade: the mark and app name, a title and body from the reminder's own copy for an example habit,
 * and its three actions. It grows out of the week's brass dot, the dot widening into the card while
 * its brass gives way to the card's paper and its corners to the card's, and its rows fill in one
 * after another at the mark's settle stagger, header first and actions last, so the reminder reads as
 * just delivered. It floats a little while its line types. Once the line has held, Check In is pressed
 * and held (a solid pill of the label's brass behind it, the label turning paper and pressed in), and
 * the card slides up and out with the line.
 */
@Composable
internal fun ReminderGlimpse(frame: () -> GlimpseStage.CardFrame) {
    val density = LocalDensity.current
    val drift = with(density) { Spacing.Xxl.toPx() }
    val lift = with(density) { Spacing.Xxs.toPx() }
    val dot = with(density) { GLIMPSE_DOT.toPx() }
    // The dot rests at the week row's middle; both stand on the stage's floor, as the card does.
    val dotFromFloor = with(density) { WEEK_ROW_HEIGHT.toPx() / 2 }
    val brass = dayColor()
    val paper = SparkTheme.colors.backgroundVariant
    val corner = SparkTheme.shapes.large
    val accent = SparkTheme.colors.supportVariant
    val quiet = SparkTheme.colors.onBackgroundVariant

    /** Row [index] fading up once the card is half grown. */
    fun Modifier.fillsIn(index: Int) = graphicsLayer { alpha = frame().rows[index] }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val card = frame()
                val out = FastOutSlowInEasing.transform(card.out)
                translationY = -lift * card.idle.wave() - drift * out
                alpha = if (card.shown) 1f - out else 0f
            }
            .drawBehind {
                val grown = FastOutSlowInEasing.transform(frame().morph)
                val side = Size(lerp(dot, size.width, grown), lerp(dot, size.height, grown))
                val middleY = lerp(size.height - dotFromFloor, center.y, grown)
                drawRoundRect(
                    color = lerp(brass, paper, grown),
                    topLeft = Offset(center.x - side.width / 2, middleY - side.height / 2),
                    size = side,
                    cornerRadius = CornerRadius(lerp(dot / 2, corner.topStart.toPx(size, this), grown)),
                )
            }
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
            Box(
                modifier = Modifier
                    .drawBehind {
                        val press = FastOutSlowInEasing.transform(frame().press)
                        if (press <= 0f) return@drawBehind
                        val padX = Spacing.S.toPx()
                        val padY = Spacing.Xxs.toPx()
                        drawRoundRect(
                            color = accent,
                            topLeft = Offset(-padX, -padY),
                            size = Size(size.width + 2 * padX, size.height + 2 * padY),
                            cornerRadius = CornerRadius(size.height / 2 + padY),
                            alpha = press,
                        )
                    }
                    .graphicsLayer {
                        val scale = 1f - (1f - PRESSED_SCALE) * FastOutSlowInEasing.transform(frame().press)
                        scaleX = scale
                        scaleY = scale
                    },
            ) {
                Text(text = stringResource(R.string.check_in), style = SparkTheme.typography.callout, color = accent)
                // The label in paper over the pressed pill, fading in with it.
                Text(
                    text = stringResource(R.string.check_in),
                    style = SparkTheme.typography.callout,
                    color = paper,
                    modifier = Modifier.graphicsLayer { alpha = FastOutSlowInEasing.transform(frame().press) },
                )
            }
            listOf(R.string.nudge_action_snooze, R.string.nudge_action_skip_today).forEach {
                Text(text = stringResource(it), style = SparkTheme.typography.callout, color = accent)
            }
        }
    }
}
