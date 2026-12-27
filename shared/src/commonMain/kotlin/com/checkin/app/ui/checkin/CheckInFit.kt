package com.checkin.app.ui.checkin

import kotlin.math.roundToInt

/**
 * How the Check-In column fits its viewport, in whole pixels: what the gauge's mark, an open session
 * list and the space around the gauge each take. The action stands at the foot whatever they ask for:
 * the mark gives way first, then the list, and then the part above the action scrolls.
 */
object CheckInFit {

    /**
     * The mark's side given [room] above the readout: [wanted] where it fits, less where it does not down
     * to [least], and [compact] below that, which is as small as it goes.
     */
    fun markSide(wanted: Int, room: Int, least: Int, compact: Int): Int = when {
        room >= wanted -> wanted
        room >= least -> room
        else -> minOf(wanted, compact)
    }

    /**
     * The height an open session list may take, its gap below the pill included: the [room] left once
     * everything else is paid for, up to [most], past which it scrolls inside itself. When that would show
     * less than [least] of a list that needs more, it is [whole] and the screen scrolls instead.
     */
    fun sessionsLimit(room: Int, whole: Int, most: Int, least: Int): Int {
        val offered = minOf(room, most)
        return if (offered < minOf(whole, least)) whole else offered
    }

    /**
     * [free] height split around the gauge 0.6 to 1, which drops it roughly 15% of the viewport from the
     * top and leaves the action sitting in the thumb arc; never less than the two least gaps together,
     * which is what a screen that scrolls has.
     */
    fun gaugeGaps(free: Int, leastAbove: Int, leastBelow: Int): GaugeGaps {
        if (free <= leastAbove + leastBelow) return GaugeGaps(leastAbove, leastBelow)
        val above = (free * ABOVE_WEIGHT / (ABOVE_WEIGHT + BELOW_WEIGHT)).roundToInt()
        return GaugeGaps(above, free - above)
    }

    private const val ABOVE_WEIGHT = 0.6f
    private const val BELOW_WEIGHT = 1f
}

/** The space above the gauge and below it. */
data class GaugeGaps(val above: Int, val below: Int)
