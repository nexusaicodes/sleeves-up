package com.checkin.app.ui.welcome

/** What a press on the playing welcome tour asks for, as [TourTaps.at] reads it. */
enum class TourTap {
    /** A tap in the reading-start third: the page before, or this one from its start. */
    BACK,

    /** A tap anywhere else: the page after, or the end of the tour from its last page. */
    FORWARD,

    /** A press held [TourTaps.HOLD_MS] or longer: it paused the tour, and letting go only resumes it. */
    HOLD,
}

/**
 * The playing tour's taps, as a status reel reads them: the reading-start third steps back, the rest
 * steps forward, and a press held long enough is a pause rather than a step. Pure, so both apps split
 * the screen and tell a tap from a hold the same way.
 */
object TourTaps {
    /** The share of the width, from the reading-start edge, that steps back. */
    const val BACK_ZONE = 1f / 3

    /** How long a press must be held to count as a pause rather than a tap: Android's long-press timeout. */
    const val HOLD_MS = 400L

    /**
     * The press that lifted [pressMs] after it landed at [x] across a surface [width] wide; [rtl] puts
     * the reading start at the right. A zero or negative [width] has no zones, so it steps forward.
     */
    fun at(x: Float, width: Float, rtl: Boolean, pressMs: Long): TourTap {
        if (pressMs >= HOLD_MS) return TourTap.HOLD
        if (width <= 0f) return TourTap.FORWARD
        val fromStart = if (rtl) width - x else x
        return if (fromStart < width * BACK_ZONE) TourTap.BACK else TourTap.FORWARD
    }
}
