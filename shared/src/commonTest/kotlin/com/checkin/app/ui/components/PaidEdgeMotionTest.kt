package com.checkin.app.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PaidEdgeMotionTest {
    @Test
    fun `the glint stays on the outline as it passes the lap's end`() {
        val starts = (0 until PaidEdgeMotion.STEPS).map { PaidEdgeMotion.start(it, lap = 0.95f) }

        assertTrue(starts.all { it in 0f..<1f })
        assertTrue(starts.last() < starts.first())
    }

    @Test
    fun `the glint fades alike at both ends and is full in the middle`() {
        val strengths = (0 until PaidEdgeMotion.STEPS).map(PaidEdgeMotion::strength)

        assertEquals(strengths.first(), strengths.last(), absoluteTolerance = 0.001f)
        assertTrue(strengths.first() < 0.01f)
        assertTrue(strengths[PaidEdgeMotion.STEPS / 2] > 0.99f)
    }
}
