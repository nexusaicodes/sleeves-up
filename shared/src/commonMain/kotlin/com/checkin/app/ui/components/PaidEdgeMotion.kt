package com.checkin.app.ui.components

import kotlin.math.PI
import kotlin.math.sin

/**
 * How the glint runs round a paid row's brass outline: a stretch [SPAN] of the way round, at one speed,
 * a lap every [LAP_MS]. It is drawn in [STEPS] short pieces, faint at both ends and full in the middle,
 * so it has no edge to catch the eye.
 */
object PaidEdgeMotion {
    const val LAP_MS = 6_000
    const val SPAN = 0.3f
    const val STEPS = 40

    /** Where piece [step] starts, as a fraction of the way round, [lap] (0 to 1) into a lap. */
    fun start(step: Int, lap: Float): Float = (lap + SPAN * step / STEPS) % 1f

    /** How strongly piece [step] is drawn, 0 to 1. */
    fun strength(step: Int): Float {
        val wave = sin(PI * (step + HALF) / STEPS)
        return (wave * wave).toFloat()
    }

    private const val HALF = 0.5
}
