package com.checkin.app.data.local

import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.record.RecordDays
import com.checkin.app.record.SessionMetaRow
import com.checkin.app.record.StartSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The export strings are frozen: they are CSV cells. The record stores an ending as `end_reason`
 * and `end_source`, and each must read back as the ending it was written from.
 */
class ClosedByTest {

    @Test
    fun `the stored values are frozen`() {
        assertEquals(
            listOf("in_app", "timer_notification", "reminder_notification", "day_boundary", "widget", "handover"),
            ClosedBy.entries.map { it.storedValue },
        )
    }

    @Test
    fun `every value round-trips through its stored string`() {
        ClosedBy.entries.forEach { assertEquals(it, ClosedBy.fromStored(it.storedValue)) }
    }

    @Test
    fun `an open session and an unknown string read as no ending`() {
        assertNull(ClosedBy.fromStored(null))
        assertNull(ClosedBy.fromStored("pause"))
    }

    /** Every ending writes one record close, and that close reads back as the same ending. */
    @Test
    fun `every ending round-trips through the record's close`() {
        ClosedBy.entries.forEach { closedBy ->
            val (reason, source) = CheckInRepository.closeOf(closedBy)
            val meta = SessionMetaRow("s", StartSource.IN_APP, "d", reason, source, "d")
            assertEquals(closedBy, RecordDays.closedBy(meta))
        }
    }
}
