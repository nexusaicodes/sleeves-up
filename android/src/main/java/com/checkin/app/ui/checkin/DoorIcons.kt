package com.checkin.app.ui.checkin

import com.adevinta.spark.icons.SparkIcon
import com.checkin.app.R

/**
 * The Check-In button's open door, which Spark's icons and Compose's Material icons both lack: Material
 * Symbols' `door_open`, held once as `@string/path_door_open` and drawn by two vector drawables, one
 * hinged at each side, so one walks in and the other walks out. The check-out door is the notification's
 * own Check Out icon, so the two cannot disagree.
 */
internal object DoorIcons {
    /** Hinged at the left: checking in. */
    val CheckIn: SparkIcon = SparkIcon.DrawableRes(R.drawable.ic_door_open)

    /** Hinged at the right: checking out. Mirrored for the action, not the reading direction, so the same under Arabic. */
    val CheckOut: SparkIcon = SparkIcon.DrawableRes(R.drawable.ic_stat_check_out)
}
