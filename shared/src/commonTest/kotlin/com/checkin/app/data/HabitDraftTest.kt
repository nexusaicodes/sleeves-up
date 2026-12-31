package com.checkin.app.data

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HabitDraftTest {

    private val stored = HabitDraft("Gym", 600, 10)

    @Test
    fun `a draft that would store what is there is the same`() {
        assertTrue(stored.sameAs(stored))
        assertTrue(stored.copy(name = "  Gym ").sameAs(stored))
    }

    @Test
    fun `any field changed makes it another`() {
        assertFalse(stored.copy(name = "gym").sameAs(stored))
        assertFalse(stored.copy(reminderMinute = 601).sameAs(stored))
        assertFalse(stored.copy(snoozeMinutes = 20).sameAs(stored))
    }
}
