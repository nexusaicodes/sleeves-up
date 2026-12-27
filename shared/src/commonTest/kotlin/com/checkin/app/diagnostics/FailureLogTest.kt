package com.checkin.app.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class FailureLogTest {

    private fun FailureLog.at(ms: Long, place: String = "A.read", type: String = "IOException", code: String? = null) =
        record(ms, place, type, code)

    @Test
    fun `a repeat is counted and moves to the newest place`() {
        val log = FailureLog.EMPTY.at(1).at(2, place = "B.read").at(3)
        assertEquals(
            listOf(Failure(3, 2, "A.read", "IOException", null), Failure(2, 1, "B.read", "IOException", null)),
            log.recent(),
        )
    }

    @Test
    fun `another type or code at one place is another failure`() {
        val log = FailureLog.EMPTY.at(1, code = "5").at(2, code = "11").at(3, type = "SQLiteException", code = "11")
        assertEquals(listOf(1, 1, 1), log.failures.map { it.count })
    }

    @Test
    fun `the ring drops the oldest past its capacity`() {
        val log = (0..FailureLog.CAPACITY).fold(FailureLog.EMPTY) { log, i -> log.at(i.toLong(), place = "P$i") }
        assertEquals(FailureLog.CAPACITY, log.failures.size)
        assertEquals("P1", log.failures.first().place)
        assertEquals("P${FailureLog.CAPACITY}", log.recent(1).single().place)
    }

    @Test
    fun `recent gives the newest twenty first`() {
        val log = (1..30).fold(FailureLog.EMPTY) { log, i -> log.at(i.toLong(), place = "P$i") }
        assertEquals((30 downTo 11).map { "P$it" }, log.recent().map { it.place })
    }

    @Test
    fun `an encoded log decodes to itself`() {
        val log = FailureLog.EMPTY.at(
            1,
        ).at(2).at(5, place = "B.write", type = "NSError", code = "NSCocoaErrorDomain:640")
        assertEquals(log, FailureLog.decode(log.encode()))
        assertEquals(FailureLog.EMPTY, FailureLog.decode(null))
        assertEquals(FailureLog.EMPTY, FailureLog.decode(""))
    }

    @Test
    fun `a damaged line costs only itself`() {
        val text = "garbage\n" + FailureLog.EMPTY.at(7).encode() + "x\t1\tA\tB\t\n9\t0\tA\tB\t\n12\t1\tcut o"
        assertEquals(FailureLog.EMPTY.at(7), FailureLog.decode(text))
    }

    @Test
    fun `merging adds counts and orders by when each last happened`() {
        val merged = FailureLog.EMPTY.at(1).at(9, place = "B.read").merged(FailureLog.EMPTY.at(4).at(5))
        assertEquals(
            listOf(Failure(5, 3, "A.read", "IOException", null), Failure(9, 1, "B.read", "IOException", null)),
            merged.failures,
        )
    }

    @Test
    fun `nothing but a plain identifier is kept`() {
        val personal = listOf("me@example.com", "https://example.com/a?b=c", "Morning run", "عادة", "", "x".repeat(500))
        val log = personal.foldIndexed(FailureLog.EMPTY) { i, log, text ->
            log.at(i.toLong(), place = text).at(i.toLong(), type = text).at(i.toLong(), code = text)
        }
        val written = log.encode() + log.recent().joinToString { it.line } +
            FailureLog.decode("1\t1\tme@example.com\tMorning run\thttps://example.com\n").encode()
        personal.filter { it.isNotEmpty() }.forEach { assertFalse(it in written, it) }
        assertNull(FailureLog.EMPTY.at(1, code = "").failures.single().code)
    }

    @Test
    fun `a line states the second and the place and the type and the code and the count`() {
        val once = FailureLog.EMPTY.at(1_766_310_000_123, code = "11")
        assertEquals("2025-12-21T09:40:00Z A.read IOException 11", once.failures.single().line)
        assertEquals(
            "2025-12-21T09:40:01Z A.read IOException 11 x2",
            once.at(1_766_310_001_000, code = "11").recent()[0].line,
        )
    }
}
