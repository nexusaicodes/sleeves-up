package com.checkin.app.ui.components

import com.checkin.app.ui.welcome.TypingTimeline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PaidMomentMotionTest {
    private val motion = PaidMomentMotion

    @Test
    fun `each part of the moment arrives only once the one before it is in place`() {
        val frames = (0..motion.TOTAL_MS).map { it.toFloat() }

        assertTrue(frames.filter { motion.crown(it) > 0f }.all { motion.card(it) == 1f })
        assertTrue(frames.filter { motion.words(it) > 0f }.all { motion.crown(it) == 1f })
        assertTrue(frames.filter { motion.leaving(it) > 0f }.all { motion.words(it) == 1f })
    }

    @Test
    fun `the whole moment stands still long enough to be read then leaves`() {
        val still = (0..motion.TOTAL_MS).count {
            motion.words(it.toFloat()) == 1f && motion.leaving(it.toFloat()) == 0f
        }

        assertEquals(TypingTimeline.HOLD_MS.toInt() + 1, still)
        assertEquals(1f, motion.leaving(motion.TOTAL_MS.toFloat()))
    }

    @Test
    fun `the page arrives from the top and its last part ends it`() {
        val early = (0 until 4).map { motion.partProgress(it, elapsedMs = 250f) }

        assertEquals(early.sortedDescending(), early)
        assertTrue(early.first() > early.last())
        assertEquals(1f, motion.partProgress(3, motion.arrivedMs(parts = 4).toFloat()))
        assertTrue(motion.partProgress(3, motion.arrivedMs(parts = 4) - 1f) < 1f)
    }
}
