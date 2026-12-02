package com.checkin.app.notify.nudge

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Joins the two files that between them decide when a nudge can be sent.
 *
 * [NudgeSchedule]'s latest choosable time is documented as leaving a band wide enough for an
 * inexact alarm's slip plus [NudgeConfig.MIN_GAP_MS] — a claim about a constant that lives
 * in the other file, with nothing holding the two together. Two copies of one fact in two files is
 * how a reminder comes to be deferred past midnight, which on a device is indistinguishable from an
 * alarm that never fired at all.
 */
class NudgeConfigTest {

    @Test
    fun `the latest band still has room for a slipped alarm and a deferral`() {
        // Read from both files rather than restated here: a test carrying its own copy of the
        // numbers would keep passing while the two it is comparing drifted apart.
        val latestBandMs = (MINUTES_PER_DAY - NudgeSchedule.minuteRange.last) * MINUTE_MS
        val needed = ALARM_SLIP_MS + NudgeConfig.MIN_GAP_MS
        assertTrue(
            latestBandMs >= needed,
            "the latest band (${latestBandMs}ms) must outlast an alarm slip plus the gap (${needed}ms), " +
                "or a habit held back behind another's reminder is deferred into tomorrow",
        )
    }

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

    private companion object {
        const val MINUTE_MS = 60L * 1_000L
        const val HOUR_MS = 60L * MINUTE_MS
        const val MINUTES_PER_DAY = 24 * 60

        /** How late `setAndAllowWhileIdle` may deliver, as `NudgeSchedule` states it. */
        const val ALARM_SLIP_MS = HOUR_MS
    }
}
