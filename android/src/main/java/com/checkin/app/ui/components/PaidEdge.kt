package com.checkin.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import com.checkin.app.ui.theme.dayColor

/**
 * The brass outline of a paid row or card, just inside [shape]: a faint [HAIRLINE] with a glint running round it
 * ([PaidEdgeMotion]). With animations off the hairline stands alone.
 */
@Composable
internal fun Modifier.paidEdge(shape: Shape): Modifier {
    val brass = dayColor()
    val animated = animationsEnabled()
    val lap by rememberInfiniteTransition(label = "paid edge").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(PaidEdgeMotion.LAP_MS, easing = LinearEasing)),
        label = "lap",
    )
    return drawWithCache {
        val stroke = Stroke(HAIRLINE.toPx())
        val edge = shape.createOutline(size, layoutDirection, this).insetPath(stroke.width / 2)
        val measure = PathMeasure().apply { setPath(edge, forceClosed = true) }
        val length = measure.length
        val piece = Path()
        onDrawWithContent {
            drawContent()
            drawPath(edge, brass, alpha = PAID_EDGE_ALPHA, style = stroke)
            if (animated) {
                repeat(PaidEdgeMotion.STEPS) { step ->
                    val start = PaidEdgeMotion.start(step, lap) * length
                    val end = start + PaidEdgeMotion.SPAN / PaidEdgeMotion.STEPS * length
                    piece.reset()
                    measure.getSegment(start, end.coerceAtMost(length), piece, startWithMoveTo = true)
                    if (end > length) measure.getSegment(0f, end - length, piece, startWithMoveTo = true)
                    drawPath(piece, brass, alpha = PaidEdgeMotion.strength(step), style = stroke)
                }
            }
        }
    }
}

/** `paidEdge`: the outline where the glint is not. */
private const val PAID_EDGE_ALPHA = 0.25f

/** This outline moved in by [inset], so a stroke along it stays inside a tile that clips to the shape. */
private fun Outline.insetPath(inset: Float): Path = Path().apply {
    when (this@insetPath) {
        is Outline.Rounded -> addRoundRect(roundRect.inset(inset))
        else -> addRect(bounds.deflate(inset))
    }
}

private fun RoundRect.inset(by: Float): RoundRect = RoundRect(
    left = left + by,
    top = top + by,
    right = right - by,
    bottom = bottom - by,
    topLeftCornerRadius = topLeftCornerRadius.inset(by),
    topRightCornerRadius = topRightCornerRadius.inset(by),
    bottomRightCornerRadius = bottomRightCornerRadius.inset(by),
    bottomLeftCornerRadius = bottomLeftCornerRadius.inset(by),
)

private fun CornerRadius.inset(by: Float) = CornerRadius((x - by).coerceAtLeast(0f), (y - by).coerceAtLeast(0f))
