package com.checkin.app.record

import com.checkin.app.record.RecordFixtures.T0
import com.checkin.app.record.RecordFixtures.event
import com.checkin.app.record.RecordFixtures.habit
import com.checkin.app.record.RecordFixtures.nudge
import com.checkin.app.record.RecordFixtures.session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Shared fixtures of valid and invalid change sets, run on the JVM and on iOS. */
class RecordCodecTest {

    private val full = ChangeSet(habits = listOf(habit())) + ChangeSet.of(listOf(session(endedAt = T0 + 3_600_000))) +
        ChangeSet(nudges = listOf(nudge()), nudgeEvents = listOf(event()))

    private fun decode(text: String) = RecordCodec.decode(text, RecordSchema.VERSION)

    @Test
    fun `a change set survives a round trip`() {
        val decoded = decode(RecordCodec.encode(full))
        assertEquals(RecordCodec.Decoded.Valid(full), decoded)
    }

    @Test
    fun `empty tables are left out and nulls written`() {
        val text = RecordCodec.encode(ChangeSet.of(listOf(session())))
        assertTrue("\"habits\"" !in text, text)
        assertTrue("\"ended_at\":null" in text, text)
        assertTrue("\"end_reason\":null" in text, text)
    }

    @Test
    fun `the api md check-out example decodes`() {
        val text = """{"sessions":[{"id":"019bf1df-0000-7000-8000-000000000001","habit_id":"019bc400-0000-7000-8000-000000000001",
            "started_at":1766303000000,"ended_at":1766306600000,"time_zone":"Asia/Dubai"}],
            "session_meta":[{"session_id":"019bf1df-0000-7000-8000-000000000001","start_source":"widget",
            "start_device_id":"019bf1d2-0000-7000-8000-000000000001","end_reason":"checked_out",
            "end_source":"timer_notification","end_device_id":"019ba0b4-0000-7000-8000-000000000001"}]}"""
        val decoded = assertIs<RecordCodec.Decoded.Valid>(decode(text))
        assertEquals(EndSource.TIMER_NOTIFICATION, decoded.changeSet.sessionMeta.single().endSource)
    }

    @Test
    fun `a newer schema version stops before decoding`() {
        assertEquals(
            RecordCodec.Decoded.Newer(RecordSchema.VERSION + 1),
            RecordCodec.decode(
                "{}",
                RecordSchema.VERSION + 1,
            ),
        )
    }

    @Test
    fun `invalid change sets are undecodable`() {
        val valid = RecordCodec.encode(ChangeSet(habits = listOf(habit())))
        val cases = mapOf(
            "unknown table" to """{"widgets":[]}""",
            "missing column" to valid.replace(",\"updated_at\":$T0", ""),
            "extra column" to valid.replace("\"name\"", "\"colour\":\"red\",\"name\""),
            "quoted integer" to valid.replace("\"created_at\":$T0", "\"created_at\":\"$T0\""),
            "fraction" to valid.replace("\"created_at\":$T0", "\"created_at\":$T0.5"),
            "unknown enum" to valid.replace("\"active\"", "\"paused\""),
            "bad time" to valid.replace("\"18:30\"", "\"6:30\""),
            "bad snooze" to valid.replace("\"PT10M\"", "\"PT60M\""),
            "v4 id" to valid.replace("-7000-", "-4000-"),
            "empty name" to valid.replace("\"Guitar\"", "\"\""),
            "not an object" to "[]",
            "not json" to "{",
        )
        cases.forEach { (name, text) -> assertIs<RecordCodec.Decoded.Undecodable>(decode(text), name) }
    }

    @Test
    fun `value rules beyond the shape are checked`() {
        val badSession = session().let { it.copy(session = it.session.copy(timeZone = "Mars/Olympus")) }
        val endBeforeStart = session(endedAt = T0 - 1)
        val wording = event(kind = NudgeEventKind.SNOOZED).copy(titleKey = "t1")
        val badDay = nudge(day = "2025-02-30")
        listOf(
            ChangeSet.of(listOf(badSession)),
            ChangeSet.of(listOf(endBeforeStart)),
            ChangeSet(nudgeEvents = listOf(wording)),
            ChangeSet(nudges = listOf(badDay)),
            ChangeSet(sessions = listOf(session().session)),
        ).forEach { changeSet ->
            assertFailsWith<IllegalArgumentException> { RecordCodec.encode(changeSet) }
        }
    }

    @Test
    fun `a session and meta whose ends disagree are refused`() {
        val s = session()
        val bad = SessionWithMeta(s.session.copy(endedAt = T0 + 1), s.meta)
        assertFailsWith<IllegalArgumentException> { RecordCodec.encode(ChangeSet.of(listOf(bad))) }
    }
}
