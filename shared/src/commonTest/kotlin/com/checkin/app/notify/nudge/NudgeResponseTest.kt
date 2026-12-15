package com.checkin.app.notify.nudge

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Both reminder ledgers persist these keys, so a renamed key would orphan every stored response. */
class NudgeResponseTest {

    @Test
    fun `keys are frozen`() {
        val keys = NudgeResponse.entries.associateWith { it.key }
        assertEquals(mapOf(NudgeResponse.SNOOZE to "snooze", NudgeResponse.SKIP to "skip"), keys)
    }

    @Test
    fun `every key reads back as its response`() {
        NudgeResponse.entries.forEach { assertEquals(it, NudgeResponse.fromKey(it.key)) }
    }

    @Test
    fun `an unknown key reads as nothing`() {
        assertNull(NudgeResponse.fromKey("SNOOZE"))
        assertNull(NudgeResponse.fromKey(""))
        assertNull(NudgeResponse.fromKey("dismiss"))
    }
}
