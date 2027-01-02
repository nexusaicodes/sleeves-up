package com.checkin.app.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout

/** Holds this composable's room without showing it: measured and never placed, so nothing draws it, taps it or reads it out. */
internal fun Modifier.measuredOnly(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) { }
}
