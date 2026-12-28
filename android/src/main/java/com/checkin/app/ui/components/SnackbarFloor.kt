package com.checkin.app.ui.components

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot

/**
 * What a snackbar stands above: the [top], in the root's pixels, of the action the screen pins at its
 * foot, or null where it pins none and the content area's own foot is the floor.
 */
@Stable
class SnackbarFloor {
    private var holder: Any? = null

    var top: Float? by mutableStateOf(null)
        private set

    internal fun raise(by: Any, to: Float) {
        holder = by
        top = to
    }

    /** Lowers the floor only for the action that holds it: another may have taken it as this one left. */
    internal fun release(by: Any) {
        if (holder !== by) return
        holder = null
        top = null
    }
}

/** The scaffold's [SnackbarFloor]; null in a preview, which has no snackbar host. */
val LocalSnackbarFloor = staticCompositionLocalOf<SnackbarFloor?> { null }

/** Marks a screen's pinned action, so [BottomSnackbarHost] stands its message above it, never over it. */
fun Modifier.snackbarFloor(): Modifier = composed {
    val floor = LocalSnackbarFloor.current ?: return@composed this
    val holder = remember { Any() }
    DisposableEffect(floor) { onDispose { floor.release(holder) } }
    onGloballyPositioned { floor.raise(holder, it.positionInRoot().y) }
}
