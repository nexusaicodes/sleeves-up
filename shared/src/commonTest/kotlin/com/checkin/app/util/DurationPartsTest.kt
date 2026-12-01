package com.checkin.app.util

import kotlin.test.Test
import kotlin.test.assertEquals

class DurationPartsTest {

    private val second = 1_000L
    private val minute = 60 * second
    private val hour = 60 * minute

    @Test
    fun `a running clock shows minutes and seconds under the hour`() {
        assertEquals(DurationParts(0, 0, hoursAndMinutes = false), DurationParts.live(0L))
        assertEquals(DurationParts(45, 0, hoursAndMinutes = false), DurationParts.live(45 * minute))
        assertEquals(DurationParts(59, 59, hoursAndMinutes = false), DurationParts.live(hour - 1))
    }

    @Test
    fun `a running clock drops the seconds from the hour on`() {
        assertEquals(DurationParts(1, 0, hoursAndMinutes = true), DurationParts.live(hour))
        assertEquals(DurationParts(1, 0, hoursAndMinutes = true), DurationParts.live(hour + 5 * second))
        val longSession = 8 * hour + 30 * minute + 59 * second
        assertEquals(DurationParts(8, 30, hoursAndMinutes = true), DurationParts.live(longSession))
    }

    @Test
    fun `a negative reading counts as zero`() {
        assertEquals(DurationParts(0, 0, hoursAndMinutes = false), DurationParts.live(-5 * second))
    }

    @Test
    fun `a settled duration is hours and minutes even under the hour`() {
        assertEquals(DurationParts(0, 45, hoursAndMinutes = true), DurationParts.short(45 * minute + 59 * second))
        assertEquals(DurationParts(1, 0, hoursAndMinutes = true), DurationParts.short(hour))
        assertEquals(DurationParts(25, 1, hoursAndMinutes = true), DurationParts.short(25 * hour + minute))
    }
}
