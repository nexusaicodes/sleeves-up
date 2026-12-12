package com.checkin.app.notify.nudge

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The snooze choices' own rules: the default is one of them, and none is too short for Android's alarm quotas. */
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
}
