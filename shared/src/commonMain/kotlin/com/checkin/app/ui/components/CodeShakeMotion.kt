package com.checkin.app.ui.components

import kotlin.math.PI
import kotlin.math.sin

/** The shake of the sign-in code's boxes when the code is wrong, as numbers for both apps' drawings of it. */
object CodeShakeMotion {
    /** `shake`. */
    const val DURATION_MS = 400

    private const val SWINGS = 3

    /** Where the boxes stand [elapsedMs] in, from -1 to 1 of the swing's width: side to side, dying away to 0. */
    fun offset(elapsedMs: Float): Float {
        val progress = (elapsedMs / DURATION_MS).coerceIn(0f, 1f)
        if (progress == 1f) return 0f
        return sin(progress * SWINGS * 2 * PI).toFloat() * (1f - progress)
    }
}
