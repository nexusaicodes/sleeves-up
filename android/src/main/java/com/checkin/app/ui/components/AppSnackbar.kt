package com.checkin.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import com.adevinta.spark.SparkTheme
import com.adevinta.spark.components.buttons.Button
import com.adevinta.spark.components.buttons.Ghost
import com.adevinta.spark.components.snackbars.SnackbarHostState
import com.adevinta.spark.components.surface.Surface
import com.adevinta.spark.components.text.Text
import com.checkin.app.ui.theme.SparkColorScope
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * The scaffold's one snackbar host: each message of [hostState] as an overlay [Spacing.M] above
 * [floor], over the content and never moving it, inside the [SCREEN_GUTTER] at the sides. The floor is
 * the content area's own foot, the bottom bar's top, or the top of the action a screen pins there
 * ([snackbarFloor]), so a message never covers one. Lay it over the content area. It is clipped at the
 * floor, so a message slides up from there and back down over [EXPAND_MS]; with the system's
 * animations off, the same fade has no duration and it is drawn at rest. A swipe down on the card past
 * half its height dismisses it; a shorter one springs back.
 *
 * Spark's `SnackbarHostState` keeps the queue (one message at a time); this draws it, since Spark's
 * own host offers only a fade and a scale. What that host did besides is kept here: a Short message
 * holds [SNACKBAR_SHORT_MS] and a Long one [SNACKBAR_LONG_MS], each lengthened by the system's
 * accessibility timeout, an Indefinite one until it is answered, and [AppSnackbar] is a polite live
 * region with TalkBack's dismiss action.
 */
@Composable
fun BottomSnackbarHost(hostState: SnackbarHostState, floor: SnackbarFloor, modifier: Modifier = Modifier) {
    val current = hostState.currentSnackbarData
    val accessibility = LocalAccessibilityManager.current
    // The message under a dragging finger, whose time waits until it lets go and then starts over.
    // Held by message, so a drag cut off with its card never holds the next one.
    var dragged by remember { mutableStateOf<SnackbarData?>(null) }
    val held = current != null && dragged === current
    LaunchedEffect(current, held) {
        val data = current ?: return@LaunchedEffect
        if (held) return@LaunchedEffect
        val base = when (data.visuals.duration) {
            SnackbarDuration.Short -> SNACKBAR_SHORT_MS
            SnackbarDuration.Long -> SNACKBAR_LONG_MS
            SnackbarDuration.Indefinite -> return@LaunchedEffect
        }
        delay(
            accessibility?.calculateRecommendedTimeoutMillis(
                originalTimeoutMillis = base,
                containsIcons = false,
                containsText = true,
                containsControls = data.visuals.actionLabel != null,
            ) ?: base,
        )
        data.dismiss()
    }
    var top by remember { mutableFloatStateOf(0f) }
    Box(
        modifier = modifier
            .onGloballyPositioned { top = it.positionInRoot().y }
            .layout { measurable, constraints ->
                val foot = floor.top?.let { (it - top).roundToInt() } ?: constraints.maxHeight
                val height = foot.coerceIn(0, constraints.maxHeight)
                val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                layout(placeable.width, constraints.maxHeight) { placeable.place(0, 0) }
            }
            .clipToBounds(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedContent(
            targetState = current,
            modifier = Modifier.fillMaxWidth(),
            transitionSpec = {
                val enter = slideInVertically(tween(EXPAND_MS)) { it } + fadeIn(tween(EXPAND_MS))
                val exit = slideOutVertically(tween(EXPAND_MS)) { it } + fadeOut(tween(EXPAND_MS))
                // Unclipped, so the card slides rather than being revealed by a growing frame.
                (enter togetherWith exit).using(SizeTransform(clip = false))
            },
            contentAlignment = Alignment.BottomCenter,
            label = "snackbar",
        ) { data ->
            if (data != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = SCREEN_GUTTER, end = SCREEN_GUTTER, bottom = Spacing.M),
                    contentAlignment = Alignment.Center,
                ) {
                    SwipeDownToDismiss(data, onDragging = { dragged = if (it) data else null })
                }
            }
        }
    }
}

/**
 * [AppSnackbar] following a vertical drag downwards only, dismissed past half its own height, and
 * [onDragging] while a finger drags it. Each step of a drag lands as it arrives, so none is lost or
 * applied out of order; a new drag takes the card from a spring back still under way.
 */
@Composable
private fun SwipeDownToDismiss(data: SnackbarData, onDragging: (Boolean) -> Unit) {
    var drag by remember(data) { mutableFloatStateOf(0f) }
    var drags by remember(data) { mutableIntStateOf(0) }
    var height by remember { mutableIntStateOf(0) }
    val draggable = rememberDraggableState { delta -> drag = (drag + delta).coerceAtLeast(0f) }
    AppSnackbar(
        data = data,
        modifier = Modifier
            .onSizeChanged { height = it.height }
            .offset { IntOffset(0, drag.roundToInt()) }
            .draggable(
                state = draggable,
                orientation = Orientation.Vertical,
                onDragStarted = {
                    drags++
                    onDragging(true)
                },
                onDragStopped = {
                    onDragging(false)
                    if (drag > height / 2f) {
                        data.dismiss()
                    } else {
                        val back = drags
                        animate(drag, 0f, animationSpec = tween(EXPAND_MS)) { value, _ ->
                            if (drags == back) drag = value
                        }
                    }
                },
            ),
    )
}

/**
 * The app's one snackbar card: the page's inverse, solid (`surfaceInverse` under `onSurfaceInverse`
 * text: ink and paper swapped), `large` corners, no border, no icon and no elevation, only as wide as
 * what it says, up to the width it is given.
 *
 * The message is `body2`, centred, [Spacing.L] in from the sides and [Spacing.M] from the top and
 * bottom, in a row at least [MIN_TOUCH_TARGET] tall, so a one-line snackbar is 48dp with or without an action. An
 * action (the update's Restart) is a [Button.Ghost] at the end, its own 48dp target, under a
 * [SparkColorScope] that hands it the inverse colours (a ghost button's label takes the content colour
 * the scope's nested theme provides, and a Spark button takes no colours of its own); a tap performs it.
 * It is a polite live region, so TalkBack reads it as it appears, with a dismiss action.
 */
@Composable
fun AppSnackbar(data: SnackbarData, modifier: Modifier = Modifier) {
    val container = SparkTheme.colors.surfaceInverse
    val content = SparkTheme.colors.onSurfaceInverse
    Surface(
        modifier = modifier
            .semantics {
                liveRegion = LiveRegionMode.Polite
                dismiss {
                    data.dismiss()
                    true
                }
            },
        shape = SparkTheme.shapes.large,
        color = container,
        contentColor = content,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = MIN_TOUCH_TARGET)
                .padding(horizontal = Spacing.L),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = data.visuals.message,
                style = SparkTheme.typography.body2,
                color = content,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    // Gives way to an action, without filling the row where the message is short.
                    .weight(1f, fill = false)
                    .padding(vertical = Spacing.M),
            )
            val action = data.visuals.actionLabel
            if (action != null) {
                SparkColorScope(transform = { copy(onSurface = content, surface = container) }) {
                    Button.Ghost(onClick = data::performAction, text = action)
                }
            }
        }
    }
}
