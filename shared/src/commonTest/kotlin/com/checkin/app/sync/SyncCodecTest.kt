package com.checkin.app.sync

import com.checkin.app.sync.SyncCodec.Decoded
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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

    @Test
    fun `a small record is one batch`() {
        assertEquals(listOf(record), SyncCodec.batches(record))
        assertEquals(emptyList(), SyncCodec.batches(SyncRecord()))
    }

    @Test
    fun `a long history splits into batches within the limit with habits first and every row kept`() {
        val habits = (1..50).map { SyncHabit("h$it", "Habit $it", false, it.toLong(), 540, 10, 600L, "device-a") }
        val sessions = (1..2_000).map {
            val opened = SyncSession("s$it", "h${it % 50 + 1}", it.toLong(), "2026-06-15", "Asia/Kolkata", "device-a")
            opened.copy(stoppedAt = it + 1L, closedBy = "in_app", closedOn = "device-a")
        }
        val whole = SyncRecord(sessions, habits)

        val batches = SyncCodec.batches(whole)

        assertTrue(batches.size > 1)
        batches.forEach { assertTrue(pushedSize(it) <= SyncCodec.MAX_BATCH_BYTES) }
        assertEquals(habits, batches.first().habits)
        assertEquals(sessions, batches.flatMap { it.sessions })
        assertEquals(habits, batches.flatMap { it.habits })
    }

    @Test
    fun `a batch of quote-heavy names still fits once escaped into the push body`() {
        val name = "\"\\".repeat(40)
        val habits = (1..2_000).map { SyncHabit("h$it", name, false, it.toLong(), 540, 10, 600L, "device-a") }

        val batches = SyncCodec.batches(SyncRecord(habits = habits))

        assertTrue(batches.size > 1)
        batches.forEach { assertTrue(pushedSize(it) <= SyncCodec.MAX_BATCH_BYTES) }
        assertEquals(habits, batches.flatMap { it.habits })
    }

    @Test
    fun `the escaped size counts what the push body writes`() {
        val text = "a\"b\\c\n\u0001é"
        val written = SyncWire.encode(SyncWire.PushRequest(text)).encodeToByteArray().size - EMPTY_PUSH.length

        assertTrue(SyncCodec.escapedSize(text) >= written)
        assertEquals(SyncCodec.escapedSize("plain"), "plain".length)
    }

    /** [batch]'s bytes inside the push body, without the body's own wrapping. */
    private fun pushedSize(batch: SyncRecord): Int =
        SyncWire.encode(SyncWire.PushRequest(SyncCodec.encode(batch))).encodeToByteArray().size - EMPTY_PUSH.length

    private companion object {
        const val EMPTY_PUSH = """{"record":""}"""
    }
}
