package com.checkin.app.notify.nudge

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The snooze choices' own rules — the default is one of them, and none is too short for Android's alarm
 * quotas — and the gap's back-off.
 */
class NudgeConfigTest {

    @Test
    fun `the default snooze is a choice`() {
        assertTrue(NudgeConfig.DEFAULT_SNOOZE_MINUTES in NudgeConfig.SNOOZE_MINUTES)
    }

    /** Under ten minutes Android's allow-while-idle quotas cannot keep the interval, even roughly. */
    @Test
    fun `snooze choices ascend without repeats and none is under ten minutes`() {
        val choices = NudgeConfig.SNOOZE_MINUTES
        assertEquals(choices.sorted().distinct(), choices)
        assertTrue(choices.all { it >= 10 }, "$choices")
    }

    @Test
    fun `a stored snooze that is not a choice reads as the default`() {
        for (stored in listOf(5, 25, 0, -1)) {
            assertEquals(NudgeConfig.DEFAULT_SNOOZE_MINUTES, NudgeConfig.snoozeMinutes(stored), "stored $stored")
        }
        NudgeConfig.SNOOZE_MINUTES.forEach { assertEquals(it, NudgeConfig.snoozeMinutes(it)) }
    }

    @Test
    fun `the gap doubles from the snooze length and stops at an hour`() {
        val minute = 60_000L
        val expected = mapOf(
            10 to listOf(10, 10, 20, 40, 60, 60),
            15 to listOf(15, 15, 30, 60, 60, 60),
            20 to listOf(20, 20, 40, 60, 60, 60),
            30 to listOf(30, 30, 60, 60, 60, 60),
            45 to listOf(45, 45, 60, 60, 60, 60),
        )
        assertEquals(NudgeConfig.SNOOZE_MINUTES, expected.keys.toList())
        for ((snooze, gaps) in expected) {
            val actual = (0..5).map { NudgeConfig.gapMs(snooze, it) / minute }
            assertEquals(gaps.map { it.toLong() }, actual, "snooze $snooze")
        }
    }

    @Test
    fun `a long ignored ladder stays at the cap`() {
        assertEquals(NudgeConfig.MAX_GAP_MINUTES * 60_000L, NudgeConfig.gapMs(10, 200))
    }
}
