package com.checkin.app.ui.presence

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.adevinta.spark.SparkTheme
import com.checkin.app.ui.components.BrandGrid
import com.checkin.app.ui.components.animationsEnabled
import com.checkin.app.ui.theme.dayColor
import kotlin.math.roundToInt

/**
 * The viewfinder drawn over the camera preview, as on iOS's `Viewfinder`: four corner brackets. With
 * no face in view they frame a face-sized area in the middle of the screen and breathe, one uniform
 * scale that says only that the gate is looking and fills nothing. A whole face ([face], in the
 * preview's pixels, which this fills) draws them onto it, following it. Once the pass shows they let
 * go of the face: they turn brass, then fade as they widen from where it was, the live preview dims
 * towards night paper, and the brand mark settles where the idle frame sits, a little above
 * centre. Nothing in the confirmation is drawn over the face, so a face moving out of frame meanwhile
 * leaves no empty box.
 *
 * Drawn in the dark scheme by its caller, so its `background` is night paper. A thin night-paper
 * halo under each stroke keeps the brackets visible over a white wall. Hidden from accessibility
 * services: the card under it says the same thing in words. With animations off, every stage is
 * drawn at rest and moves without animating.
 */
@Composable
internal fun PresenceViewfinder(stage: GateStage, face: FaceBox?, modifier: Modifier = Modifier) {
    val animated = animationsEnabled()
    val looking = stage == GateStage.LOOKING
    val lockMs = PresenceCheckRules.LOCK_MS.toInt()
    val brassMs = PresenceCheckRules.BRASS_MS.toInt()

    // The breath eases in and out through its depth rather than stopping, so a frame that stops
    // breathing (a face found, a pass shown) settles at rest instead of jumping there.
    val depth by animateFloatAsState(
        targetValue = if (looking && face == null) 1f else 0f,
        animationSpec = if (animated) tween(lockMs) else snap(),
        label = "breath depth",
    )
    val breath = if (animated) {
        val transition = rememberInfiniteTransition(label = "viewfinder breath")
        val value by transition.animateFloat(
            initialValue = 1f,
            targetValue = BREATH_SCALE,
            animationSpec = infiniteRepeatable(tween(BREATH_MS, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "breath",
        )
        1f + (value - 1f) * depth
    } else {
        1f
    }
    val widened by animateFloatAsState(
        targetValue = if (looking) 1f else RELEASED_SCALE,
        animationSpec = if (animated) tween(brassMs + lockMs, easing = FastOutSlowInEasing) else snap(),
        label = "release",
    )
    val opacity by animateFloatAsState(
        targetValue = if (looking) 1f else 0f,
        animationSpec = if (animated) tween(lockMs, delayMillis = brassMs, easing = FastOutSlowInEasing) else snap(),
        label = "fade",
    )
    val dim by animateFloatAsState(
        targetValue = if (looking) 0f else OVERLAY_DIM_ALPHA,
        animationSpec = if (animated) tween(lockMs, easing = FastOutSlowInEasing) else snap(),
        label = "dim",
    )
    val color by animateColorAsState(
        targetValue = if (looking) SparkTheme.colors.main.copy(alpha = LOOKING_ALPHA) else dayColor(),
        animationSpec = if (animated) tween(brassMs) else snap(),
        label = "colour",
    )
    val paper = SparkTheme.colors.background
    val density = LocalDensity.current

    BoxWithConstraints(modifier = modifier.clearAndSetSemantics { }) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val target = targetFor(face, width, height)
        val frame by animateRectAsState(
            targetValue = target,
            animationSpec = if (animated) tween(FOLLOW_MS) else snap(),
            label = "frame",
        )
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (dim > 0f) drawRect(paper.copy(alpha = dim))
            if (opacity > 0f) {
                scale(breath * widened, pivot = frame.center) {
                    val halo = paper.copy(alpha = OVERLAY_HALO_ALPHA * opacity)
                    // Both on one centre line, half the halo in, so it shows evenly on either side.
                    val haloWidth = STROKE_WIDTH.toPx() + HALO_WIDTH.toPx() * 2
                    brackets(frame, halo, haloWidth, inset = haloWidth / 2)
                    brackets(frame, color.copy(alpha = color.alpha * opacity), STROKE_WIDTH.toPx(), haloWidth / 2)
                }
            }
        }
        if (stage == GateStage.CONFIRMED) {
            val idle = targetFor(null, width, height)
            val side = with(density) { minOf(MARK_SIZE.toPx(), idle.minDimension * MARK_FRAC) }
            BrandGrid(
                color = dayColor(),
                settle = true,
                modifier = Modifier
                    .offset {
                        IntOffset((idle.center.x - side / 2).roundToInt(), (idle.center.y - side / 2).roundToInt())
                    }
                    .size(with(density) { side.toDp() }),
            )
        }
    }
}

/** The face, padded, or with none a face-shaped area: most of the width, a little above centre. */
private fun targetFor(face: FaceBox?, width: Float, height: Float): Rect {
    if (face != null) {
        val dx = face.width * FACE_PADDING
        val dy = face.height * FACE_PADDING
        return Rect(face.left - dx, face.top - dy, face.right + dx, face.bottom + dy)
    }
    val w = width * IDLE_WIDTH_FRAC
    val h = minOf(w * IDLE_ASPECT, height * IDLE_MAX_HEIGHT_FRAC)
    val top = height * IDLE_CENTRE_FRAC - h / 2
    return Rect((width - w) / 2, top, (width + w) / 2, top + h)
}

/**
 * The four corners of [frame], their centre line [inset] inside it, half the stroke by default so it
 * never clips: each an arc with a
 * straight run along both edges, sized from the shorter side so a tall frame keeps square corners.
 */
internal fun DrawScope.brackets(frame: Rect, color: Color, width: Float, inset: Float = width / 2) {
    val box = frame.deflate(inset)
    val short = box.minDimension
    val radius = short * CORNER_FRAC
    val run = short * BRACKET_FRAC
    val l = box.left
    val t = box.top
    val r = box.right
    val b = box.bottom
    val arc = Size(2 * radius, 2 * radius)
    val path = Path()
    // Top-left, top-right, bottom-right, bottom-left: each arc's box, and the angle it starts at.
    listOf(
        Offset(l, t) to ARC_TOP_LEFT,
        Offset(r - 2 * radius, t) to ARC_TOP_RIGHT,
        Offset(r - 2 * radius, b - 2 * radius) to ARC_BOTTOM_RIGHT,
        Offset(l, b - 2 * radius) to ARC_BOTTOM_LEFT,
    ).forEach { (corner, startAngle) ->
        path.arcTo(Rect(corner, arc), startAngle, ARC_SWEEP, forceMoveTo = true)
    }
    listOf(
        Offset(l, t + radius) to Offset(l, t + run),
        Offset(l + radius, t) to Offset(l + run, t),
        Offset(r - radius, t) to Offset(r - run, t),
        Offset(r, t + radius) to Offset(r, t + run),
        Offset(r, b - radius) to Offset(r, b - run),
        Offset(r - radius, b) to Offset(r - run, b),
        Offset(l + radius, b) to Offset(l + run, b),
        Offset(l, b - radius) to Offset(l, b - run),
    ).forEach { (from, to) ->
        path.moveTo(from.x, from.y)
        path.lineTo(to.x, to.y)
    }
    drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round))
}

private val MARK_SIZE = 88.dp
internal val STROKE_WIDTH = 4.dp
private val HALO_WIDTH = 1.5.dp

/** The `overlayHalo` opacity: night paper under each bracket stroke. */
private const val OVERLAY_HALO_ALPHA = 0.35f
internal const val LOOKING_ALPHA = 0.75f
private const val CORNER_FRAC = 0.12f
private const val BRACKET_FRAC = 0.24f
internal const val BREATH_SCALE = 0.96f
internal const val BREATH_MS = 1_400
internal const val RELEASED_SCALE = 1.12f

/**
 * The `overlayDim` opacity: night paper over the whole preview once the pass shows, so a face still
 * moving in it recedes, and behind the status bar throughout ([PresenceCheckContent]'s status scrim).
 */
internal const val OVERLAY_DIM_ALPHA = 0.6f
private const val FOLLOW_MS = 200
private const val MARK_FRAC = 0.45f

/** The brackets sit this fraction of the face's size outside it on every side. */
internal const val FACE_PADDING = 0.18f

/** With no face, the frame is this much of the width, this tall for its width, capped at this much of
 * the height, and centred this far down the screen. */
private const val IDLE_WIDTH_FRAC = 0.72f
private const val IDLE_ASPECT = 1.3f
private const val IDLE_MAX_HEIGHT_FRAC = 0.6f
private const val IDLE_CENTRE_FRAC = 0.42f

/** Where each corner's quarter arc starts, in degrees clockwise from three o'clock, and its sweep. */
private const val ARC_TOP_LEFT = 180f
private const val ARC_TOP_RIGHT = 270f
private const val ARC_BOTTOM_RIGHT = 0f
private const val ARC_BOTTOM_LEFT = 90f
private const val ARC_SWEEP = 90f
