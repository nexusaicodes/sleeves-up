package com.checkin.app.notify.nudge

import com.checkin.app.notify.nudge.NudgeSchedule
import com.checkin.app.notify.nudge.SharedPrefsReminderSettings.Companion.earliest
import com.checkin.app.notify.nudge.SharedPrefsReminderSettings.Companion.minuteKey
import com.checkin.app.notify.nudge.SharedPrefsReminderSettings.Companion.snoozeKey
import com.checkin.app.notify.nudge.SharedPrefsReminderSettings.Companion.storedMinutes
import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderSettingsTest {

    /** An archived habit keeps its time for a restore, but the fallback alarm is the active habits'. */
    @Test
    fun `the fallback reads only the active habits once they are known`() {
        val stored = mapOf("archived" to 5 * 60, "gym" to 18 * 60)
        assertEquals(18 * 60, earliest(stored, active = setOf("gym")))
    }

    @Test
    fun `an active habit with no stored time is reminded at the default`() {
        assertEquals(NudgeSchedule.DEFAULT_MINUTE, earliest(mapOf("gym" to 18 * 60), active = setOf("gym", "new")))
    }

    @Test
    fun `before the active set is known every stored time and the default count`() {
        assertEquals(5 * 60, earliest(mapOf("archived" to 5 * 60), active = null))
        assertEquals(NudgeSchedule.DEFAULT_MINUTE, earliest(mapOf("gym" to 18 * 60), active = null))
    }

    @Test
    fun `no active habits falls back to the default`() {
        assertEquals(NudgeSchedule.DEFAULT_MINUTE, earliest(mapOf("archived" to 5 * 60), active = emptySet()))
    }

    /** A snooze length of 45 read as a time would pull the fallback alarm to 00:45, clamped to 05:00. */
    @Test
    fun `snooze keys are never read as reminder minutes`() {
        val all = mapOf(
            minuteKey("gym") to 18 * 60,
            snoozeKey("gym") to 45,
            "active_habit_uuids" to setOf("gym"),
        )
        assertEquals(mapOf("gym" to 18 * 60), storedMinutes(all))
    }
}
