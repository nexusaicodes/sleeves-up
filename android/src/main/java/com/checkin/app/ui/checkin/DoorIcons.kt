package com.checkin.app.ui.checkin

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import com.adevinta.spark.components.icons.IconSize
import com.adevinta.spark.icons.SparkIcon

/**
 * The Check-In button's open door, which Spark's icons and Compose's Material icons both lack: Material
 * Symbols' `door_open` (Outlined, weight 400; Apache License 2.0, © Google LLC, whose text the Licences
 * screen carries), built here from its upstream path, unmodified. The check-out door is the same path
 * mirrored by a group transform, so one walks in and the other walks out.
 */
internal object DoorIcons {
    /** Hinged at the left: checking in. */
    val CheckIn: SparkIcon = SparkIcon.Vector(door(mirrored = false))

    /** Hinged at the right: checking out. Mirrored for the action, not the reading direction, so the same under Arabic. */
    val CheckOut: SparkIcon = SparkIcon.Vector(door(mirrored = true))
}

/** Material Symbols draw on a 960 grid whose viewBox is `0 -960 960 960`, so the path sits above the origin. */
private const val SYMBOL_VIEWPORT = 960f
private const val SYMBOL_CENTRE = SYMBOL_VIEWPORT / 2

private const val DOOR_OPEN =
    "M440-440q17 0 28.5-11.5T480-480q0-17-11.5-28.5T440-520q-17 0-28.5 11.5T400-480q0 17 11.5 28.5T440-440Z" +
        "M280-120v-80l240-40v-445q0-15-9-27t-23-14l-208-34v-80l220 36q44 8 72 41t28 77v512l-320 54Z" +
        "m-160 0v-80h80v-560q0-34 23.5-57t56.5-23h400q34 0 57 23t23 57v560h80v80H120Z" +
        "m160-80h400v-560H280v560Z"

private fun door(mirrored: Boolean): ImageVector = ImageVector.Builder(
    name = if (mirrored) "DoorOpenMirrored" else "DoorOpen",
    defaultWidth = IconSize.Medium.size,
    defaultHeight = IconSize.Medium.size,
    viewportWidth = SYMBOL_VIEWPORT,
    viewportHeight = SYMBOL_VIEWPORT,
).addGroup(
    scaleX = if (mirrored) -1f else 1f,
    pivotX = SYMBOL_CENTRE,
    translationY = SYMBOL_VIEWPORT,
).addPath(
    pathData = addPathNodes(DOOR_OPEN),
    fill = SolidColor(Color.Black),
).clearGroup().build()
