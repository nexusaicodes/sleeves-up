package com.checkin.app.sync

import com.checkin.app.sync.SyncCodec.Decoded
import kotlin.test.Test
import kotlin.test.assertEquals

class SyncCodecTest {

    private val record = SyncRecord(
        sessions = listOf(
            SyncSession("s1", "h1", 1_000L, "2026-06-15", "Asia/Kolkata", "device-a"),
            SyncSession("s2", "h1", 2_000L, "2026-06-15", "UTC", "device-a", 3_000L, "in_app", "device-b"),
        ),
        habits = listOf(SyncHabit("h1", null, false, 500L, 540, 10, 600L, "device-a")),
    )

    @Test
    fun `a record survives a round trip unchanged`() {
        assertEquals(Decoded.Record(record), SyncCodec.decode(SyncCodec.encode(record)))
    }

    @Test
    fun `a field this build does not know is ignored`() {
        val withExtra = SyncCodec.encode(record).replaceFirst("{", """{"addedLater":[1,2],""")

        assertEquals(Decoded.Record(record), SyncCodec.decode(withExtra))
    }

    @Test
    fun `a newer format asks for an update instead of being misread`() {
        val newer = """{"format":${SyncCodec.FORMAT + 1},"record":{"sessions":"reshaped"}}"""

        assertEquals(Decoded.NewerFormat, SyncCodec.decode(newer))
    }

    @Test
    fun `anything that is not a record is unreadable`() {
        listOf("", "not json", "[1]", """{"record":{}}""", """{"format":1,"record":{"sessions":[{"uuid":1}]}}""")
            .forEach { assertEquals(Decoded.Unreadable, SyncCodec.decode(it), it) }
    }
}
