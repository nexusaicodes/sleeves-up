package com.checkin.app.ui.components

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CodeShakeMotionTest {
    private val offsets = (0..CodeShakeMotion.DURATION_MS).map { CodeShakeMotion.offset(it.toFloat()) }

    @Test
    fun `the shake starts and ends in place`() {
        assertEquals(0f, offsets.first())
        assertEquals(0f, offsets.last())
        assertEquals(0f, CodeShakeMotion.offset(CodeShakeMotion.DURATION_MS * 2f))
    }

    @Test
    fun `it goes to both sides and dies away within its swing`() {
        assertTrue(offsets.all { abs(it) <= 1f })
        assertTrue(offsets.max() > 0.5f)
        assertTrue(offsets.min() < -0.5f)
        val (early, late) = offsets.chunked(offsets.size / 2 + 1)
        assertTrue(late.maxOf(::abs) < early.maxOf(::abs))
    }
}
