package com.checkin.app.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CodeWaitTest {

    @Test
    fun `a refusal's wait is the server's or a minute and never none or endless`() {
        assertEquals(720, CodeWait.afterRefusal(720))
        assertEquals(60, CodeWait.afterRefusal(null))
        assertEquals(1, CodeWait.afterRefusal(0))
        assertEquals(1, CodeWait.afterRefusal(-5))
        assertEquals(86_400, CodeWait.afterRefusal(Long.MAX_VALUE))
    }

    @Test
    fun `a refusal holds its own email and a sent code holds every one`() {
        assertTrue(CodeWait.holds(" A@Example.com ", "a@example.com"))
        assertFalse(CodeWait.holds("b@example.com", "a@example.com"))
        assertFalse(CodeWait.holds("", "a@example.com"))
        assertTrue(CodeWait.holds("b@example.com", null))
    }

    @Test
    fun `the countdown follows the clock and always falls`() {
        assertEquals(719, CodeWait.next(720, untilMs = 720_000, nowMs = 1_000))
        assertEquals(719, CodeWait.next(720, untilMs = 720_000, nowMs = 1_015), "a late tick")
        assertEquals(120, CodeWait.next(720, untilMs = 720_000, nowMs = 600_000), "asleep for ten minutes")
        assertEquals(0, CodeWait.next(720, untilMs = 720_000, nowMs = 900_000), "asleep past its end")
        assertEquals(719, CodeWait.next(720, untilMs = 720_000, nowMs = -500_000), "the clock set back")
    }

    @Test
    fun `a wait over a minute is told in minutes rounded up`() {
        assertNull(CodeWait.minutes(1))
        assertNull(CodeWait.minutes(60))
        assertEquals(2, CodeWait.minutes(61))
        assertEquals(12, CodeWait.minutes(720))
        assertEquals(60, CodeWait.minutes(3_600))
    }
}
