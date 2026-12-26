package com.checkin.app.ui.welcome

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.lerp
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.text.Text
import com.checkin.app.ui.components.BrandGridMotion
import com.checkin.app.ui.components.GLIMPSE_DOT
import com.checkin.app.ui.components.MIN_TOUCH_TARGET
import com.checkin.app.ui.components.Spacing
import com.checkin.app.ui.theme.LocalTimePatterns
import com.checkin.app.ui.theme.RECORDED_DAY_ALPHA
import com.checkin.app.ui.theme.dayColor
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import kotlin.math.pow

/** The middle of the week's seven cells, which the others squash into. */
private const val MIDDLE_CELL = GlimpseStage.DAYS / 2

/** How much of the squash the labels take to fade, so the cells meet bare. */
private const val LABELS_FADE_BY = 0.5f

/** The week row's height; its dot rests at half of it above the stage's floor. */
internal val WEEK_ROW_HEIGHT = MIN_TOUCH_TARGET

/**
 * One week of the History calendar, trimmed to a row: seven cells in the calendar's shape, labelled
 * with the weekdays from the locale's first. The tiles lay out quickly from the start edge, then each
 * fills with the recorded-day brass from the bottom at its own pace, some swelling past the top before
 * they settle, every one ending full, all before the line types. Weekdays rather than dates, so the page shows no record
 * the user has not made. Every day fills: the record has no target, so a full week is a week shown up
 * for, not a goal met.
 *
 * While the line types the cells lift a little in a wave from the start edge. Once it has held, and
 * before it rises, they slide into the middle cell, their labels fading, and the cell they make
 * rounds into a solid brass dot ([GLIMPSE_DOT]), which the reminder card grows from as the line rises.
 */
@Composable
internal fun WeekGlimpse(frame: () -> GlimpseStage.WeekFrame) {
    val locale = LocalTimePatterns.current.locale
    val firstDay = WeekFields.of(locale).firstDayOfWeek
    val fill = dayColor()
    val shape = SparkTheme.shapes.small
    val density = LocalDensity.current
    val lift = with(density) { Spacing.Xxs.toPx() }
    val inset = with(density) { Spacing.Xxs.toPx() }
    val dot = with(density) { GLIMPSE_DOT.toPx() }
    // Cells are laid out from the start edge; the squash moves them on screen, which is mirrored under RTL.
    val towardEnd = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    // Seven cells at the recorded-day alpha, stacked in one place, read as this solid a fill.
    val stacked = 1f - (1f - RECORDED_DAY_ALPHA).pow(GlimpseStage.DAYS)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(WEEK_ROW_HEIGHT)
            .graphicsLayer { alpha = if (frame().shown) 1f else 0f },
    ) {
        Row(modifier = Modifier.matchParentSize()) {
            repeat(GlimpseStage.DAYS) { index ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(MIN_TOUCH_TARGET)
                        .graphicsLayer {
                            val week = frame()
                            val squash = FastOutSlowInEasing.transform(week.squash)
                            translationX = towardEnd * (MIDDLE_CELL - index) * size.width * squash
                            translationY = -lift * week.idle.wave(index * BrandGridMotion.STAGGER_MS.toLong())
                            alpha = if (week.round > 0f) 0f else 1f
                        }
                        .padding(Spacing.Xxs)
                        .drawBehind {
                            // A level of the tile from its bottom: past the top while it swells.
                            val level = frame().fill[index]
                            if (level > 0f) {
                                val height = size.height * level
                                val corner = minOf(shape.topStart.toPx(size, this), height / 2)
                                drawRoundRect(
                                    color = fill,
                                    topLeft = Offset(0f, size.height - height),
                                    size = Size(size.width, height),
                                    alpha = RECORDED_DAY_ALPHA,
                                    cornerRadius = CornerRadius(corner),
                                )
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = firstDay.plus(index.toLong()).getDisplayName(TextStyle.NARROW, locale),
                        style = SparkTheme.typography.body2,
                        color = SparkTheme.colors.onSurface,
                        modifier = Modifier.graphicsLayer {
                            alpha =
                                frame().let { it.tiles[index] * (1f - (it.squash / LABELS_FADE_BY).coerceIn(0f, 1f)) }
                        },
                    )
                }
            }
        }
        // The cells met in the middle, rounding into the dot.
        Spacer(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    val progress = frame().round
                    if (progress <= 0f) return@drawBehind
                    val round = FastOutSlowInEasing.transform(progress)
                    val cell = Size(size.width / GlimpseStage.DAYS - 2 * inset, size.height - 2 * inset)
                    val side = Size(lerp(cell.width, dot, round), lerp(cell.height, dot, round))
                    val cellCorner = shape.topStart.toPx(cell, this)
                    drawRoundRect(
                        color = fill,
                        topLeft = Offset(center.x - side.width / 2, center.y - side.height / 2),
                        size = side,
                        cornerRadius = CornerRadius(lerp(cellCorner, dot / 2, round)),
                        alpha = lerp(stacked, 1f, round),
                    )
                },
        )
    }
}
