package com.checkin.app.ui.welcome

import com.checkin.app.ui.welcome.TourTaps.HOLD_MS
import kotlin.test.Test
import kotlin.test.assertEquals

class TourTapTest {

    private val width = 300f

    @Test
    fun `a tap in the left third steps back`() {
        assertEquals(TourTap.BACK, TourTaps.at(x = 0f, width = width, rtl = false, pressMs = 0L))
        assertEquals(TourTap.BACK, TourTaps.at(x = 99.9f, width = width, rtl = false, pressMs = 0L))
    }

    @Test
    fun `a tap from the third onward steps forward`() {
        assertEquals(TourTap.FORWARD, TourTaps.at(x = 100f, width = width, rtl = false, pressMs = 0L))
        assertEquals(TourTap.FORWARD, TourTaps.at(x = 300f, width = width, rtl = false, pressMs = 0L))
    }

    @Test
    fun `right to left mirrors the zones`() {
        assertEquals(TourTap.BACK, TourTaps.at(x = 300f, width = width, rtl = true, pressMs = 0L))
        assertEquals(TourTap.BACK, TourTaps.at(x = 200.1f, width = width, rtl = true, pressMs = 0L))
        assertEquals(TourTap.FORWARD, TourTaps.at(x = 200f, width = width, rtl = true, pressMs = 0L))
        assertEquals(TourTap.FORWARD, TourTaps.at(x = 0f, width = width, rtl = true, pressMs = 0L))
    }

    @Test
    fun `a press held to the hold time is a hold wherever it lands`() {
        assertEquals(TourTap.BACK, TourTaps.at(x = 0f, width = width, rtl = false, pressMs = HOLD_MS - 1))
        assertEquals(TourTap.HOLD, TourTaps.at(x = 0f, width = width, rtl = false, pressMs = HOLD_MS))
        assertEquals(TourTap.HOLD, TourTaps.at(x = 300f, width = width, rtl = true, pressMs = HOLD_MS * 10))
    }

    @Test
    fun `a surface with no width steps forward`() {
        assertEquals(TourTap.FORWARD, TourTaps.at(x = 0f, width = 0f, rtl = false, pressMs = 0L))
        assertEquals(TourTap.FORWARD, TourTaps.at(x = 0f, width = -1f, rtl = true, pressMs = 0L))
    }
}
