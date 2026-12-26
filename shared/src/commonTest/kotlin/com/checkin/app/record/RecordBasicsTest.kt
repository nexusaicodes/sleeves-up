package com.checkin.app.record

import com.checkin.app.record.RecordFixtures.T0
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordBasicsTest {

    @Test
    fun `a minted id is a lowercase v7 carrying its instant`() {
        val id = Uuid7.at(T0)
        assertTrue(Uuid7.isValid(id), id)
        assertEquals(T0, Uuid7.timeOf(id))
    }

    @Test
    fun `the minter orders ids within one millisecond`() {
        val minter = Uuid7.Minter { T0 }
        val ids = List(50) { minter.next() }
        assertEquals(ids.sorted(), ids)
        assertEquals(50, ids.toSet().size)
        assertTrue(ids.all(Uuid7::isValid))
    }

    @Test
    fun `the minter never goes back when the clock does`() {
        var now = T0
        val minter = Uuid7.Minter { now }
        val first = minter.next()
        now = T0 - 5_000
        val second = minter.next()
        assertTrue(second > first)
    }

    @Test
    fun `ids of other versions or in upper case are refused`() {
        assertFalse(Uuid7.isValid("019b0000-0000-4000-8000-000000000001"))
        assertFalse(Uuid7.isValid("019B0000-0000-7000-8000-000000000001"))
        assertFalse(Uuid7.isValid("019b0000-0000-7000-c000-000000000001"))
        assertFalse(Uuid7.isValid(""))
    }

    @Test
    fun `days parse only in their one spelling`() {
        assertEquals(LocalDate(2025, 2, 1), RecordFormats.parseDay("2025-02-01"))
        listOf("2025-2-1", "2025-02-30", "2025-13-01", "20251221", "٢٠٢٥-٠٢-٠١").forEach {
            assertNull(RecordFormats.parseDay(it), it)
        }
    }

    @Test
    fun `reminder times are HH colon MM with Latin digits`() {
        assertEquals("18:30", RecordFormats.reminderTime(18 * 60 + 30))
        assertEquals("00:05", RecordFormats.reminderTime(5))
        assertEquals(18 * 60 + 30, RecordFormats.parseReminderTime("18:30"))
        listOf("9:05", "24:00", "18:30:00", "18:60").forEach { assertNull(RecordFormats.parseReminderTime(it), it) }
    }

    @Test
    fun `snooze lengths are the choices in their ISO spelling`() {
        assertEquals(listOf("PT10M", "PT15M", "PT20M", "PT30M", "PT45M"), RecordFormats.SNOOZE_DURATIONS)
        assertEquals(30, RecordFormats.parseSnoozeDuration("PT30M"))
        assertNull(RecordFormats.parseSnoozeDuration("PT60M"))
        assertNull(RecordFormats.parseSnoozeDuration("PT0.5H"))
    }

    @Test
    fun `zones are IANA ids`() {
        assertTrue(RecordFormats.isZone("Asia/Dubai"))
        assertFalse(RecordFormats.isZone("Mars/Olympus"))
        assertFalse(RecordFormats.isZone(""))
    }

    @Test
    fun `the schema names every trigger once`() {
        val names = RecordSchema.TRIGGER_NAMES
        assertEquals(names.size, names.toSet().size)
        assertTrue("sessions_one_open" in names)
        assertTrue("nudges_valid_insert" in names)
        assertFalse("nudges_valid_update" in names)
        assertEquals(names.size, RecordSchema.DROP_STATEMENTS.size)
    }

    @Test
    fun `the validation triggers hold every enum key`() {
        val sql = RecordSchema.VALIDATION.joinToString("\n")
        (HabitStatus.entries + StartSource.entries + EndReason.entries + EndSource.entries + NudgeEventKind.entries)
            .forEach { assertTrue("'${(it as RecordEnum).key}'" in sql, it.toString()) }
        RecordFormats.SNOOZE_DURATIONS.forEach { assertTrue("'$it'" in sql, it) }
    }
}
