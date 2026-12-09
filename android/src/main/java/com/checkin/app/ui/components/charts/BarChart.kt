package com.checkin.app.ui.components.charts

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme

/**
 * Vertical bars over [values], their top corners rounded to Spark's `shapes.extraSmall` and their
 * feet square on the baseline, scaled to a rounded ceiling derived from the data. Axis
 * labels belong to the caller, which knows what the bars represent.
 *
 * @param baselineColor the rule the bars stand on. It is drawn whether or not any bar has height,
 *   which is the point: a period with no hours in it is a fact worth stating, and without the rule
 *   the chart is an empty box that reads as a failure to render rather than as a row of zeros.
 */
@Composable
fun BarChart(
    values: List<Float>,
    contentDescription: String,
    modifier: Modifier = Modifier,
    barColor: Color = Color.Unspecified,
    baselineColor: Color = Color.Unspecified,
    baselineWidth: Dp = HAIRLINE,
) {
    // A Canvas draws a corner radius, not a shape, so the token's corner is resolved per bar.
    val corner = SparkTheme.shapes.extraSmall.topStart
    // A Canvas does not mirror, but the axis labels under it are a Row, which does. Under a
    // right-to-left language time therefore runs right to left here too — the first bar at the start
    // edge, as the calendar and the label beneath it already are.
    val mirror = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    Canvas(
        modifier = modifier
            .graphicsLayer { scaleX = mirror }
            .semantics { this.contentDescription = contentDescription },
    ) {
        if (values.isEmpty()) return@Canvas

        val ceiling = ChartGeometry.niceMaxY(values.maxOrNull() ?: 0f)
        // Bars are measured against a floor that leaves the rule its own width, so a full-height bar
        // stands on the baseline rather than covering it.
        val rule = baselineWidth.toPx()
        val plotHeight = (size.height - rule).coerceAtLeast(0f)

        drawRect(
            color = baselineColor,
            topLeft = Offset(0f, plotHeight),
            size = Size(size.width, rule),
        )

        ChartGeometry.barRects(values, size.width, plotHeight, ceiling).forEach { bar ->
            val height = bar.bottom - bar.top
            // A zero-height bar has no top to round; skip it entirely — the baseline is what says
            // "zero" for that slot.
            if (height <= 0f) return@forEach
            val width = bar.right - bar.left
            // Capped at half the bar's width and height, so a narrow or short bar keeps a flat foot.
            val r = corner.toPx(Size(width, height), this).coerceAtMost(minOf(width, height) / 2f)
            val top = CornerRadius(r, r)
            val path = Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = Rect(bar.left, bar.top, bar.right, bar.bottom),
                        topLeft = top,
                        topRight = top,
                        bottomRight = CornerRadius.Zero,
                        bottomLeft = CornerRadius.Zero,
                    ),
                )
            }
            drawPath(path, color = barColor)
        }
    }
}

/** The `hairline` stroke token: the baseline the bars stand on. */
private val HAIRLINE = 1.dp
