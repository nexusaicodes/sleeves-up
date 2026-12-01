package com.checkin.app.notify.nudge

import com.checkin.app.notify.nudge.NudgeVoice.Voice
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * The voice decides only which pool the copy comes from, and the pick only which line in it. Both are
 * pure, so the boundaries are pinned here: when a habit reads as returning, and that a pool turns all
 * the way round before any line repeats.
 */
class NudgeVoiceTest {

    private val today = LocalDate(2026, 11, 2)

    private data class V(override val key: String) : NudgeVariant

    private val pool = (1..12).map { V("p.b$it") }

    @Test
    fun `no session ever is not started`() {
        assertEquals(Voice.NOT_STARTED, NudgeVoice.voiceFor(null, today))
    }

    @Test
    fun `a session within two days is steady and from three is returning`() {
        assertEquals(Voice.STEADY, NudgeVoice.voiceFor(today.minus(1, DateTimeUnit.DAY), today))
        assertEquals(Voice.STEADY, NudgeVoice.voiceFor(today.minus(2, DateTimeUnit.DAY), today))
        assertEquals(Voice.RETURNING, NudgeVoice.voiceFor(today.minus(3, DateTimeUnit.DAY), today))
        assertEquals(Voice.RETURNING, NudgeVoice.voiceFor(today.minus(30, DateTimeUnit.DAY), today))
    }

    /** A clock moved back can leave the last session "after" today; that is no lapse. */
    @Test
    fun `a last session after today reads as steady`() {
        assertEquals(Voice.STEADY, NudgeVoice.voiceFor(today.plus(1, DateTimeUnit.DAY), today))
    }

    @Test
    fun `a never-shown variant is picked before any shown one`() {
        val shown = pool.dropLast(1).associate { it.key to 100L }

        assertEquals(pool.last(), NudgeVoice.pick(pool, shown, seed = 7))
    }

    @Test
    fun `with every variant shown the one shown longest ago is picked`() {
        val shown = pool.mapIndexed { i, v -> v.key to (1_000L - i) }.toMap()

        assertEquals(pool.last(), NudgeVoice.pick(pool, shown, seed = 7))
    }

    /** History for keys no longer in the pool, or another pool's, changes nothing. */
    @Test
    fun `history outside the pool is ignored`() {
        val shown = mapOf("gone.b1" to 5L, "other.b2" to 9L)

        assertEquals(NudgeVoice.pick(pool, emptyMap(), seed = 3), NudgeVoice.pick(pool, shown, seed = 3))
    }

    @Test
    fun `ties fall to the seed deterministically`() {
        assertEquals(NudgeVoice.pick(pool, emptyMap(), seed = 42), NudgeVoice.pick(pool, emptyMap(), seed = 42))
        val picks = (0L until pool.size).map { NudgeVoice.pick(pool, emptyMap(), seed = it) }.toSet()
        assertEquals(pool.toSet(), picks)
    }

    /** Whatever the seeds, a pool's length of picks shows every line once. */
    @Test
    fun `a full turn of picks shows every variant once`() {
        val shown = mutableMapOf<String, Long>()
        val picked = (0 until pool.size).map { day ->
            NudgeVoice.pick(pool, shown, seed = day * 7919L).also { shown[it.key] = day.toLong() }
        }

        assertEquals(pool.toSet(), picked.toSet())
        assertEquals(picked.first(), NudgeVoice.pick(pool, shown, seed = 1))
    }

    @Test
    fun `the seed is stable within a day and moves across days`() {
        val uuid = "a3f1c2"
        assertEquals(NudgeVoice.seedFor(uuid, today), NudgeVoice.seedFor(uuid, today))
        assertNotEquals(NudgeVoice.seedFor(uuid, today), NudgeVoice.seedFor(uuid, today.plus(1, DateTimeUnit.DAY)))
        assertNotEquals(NudgeVoice.seedFor(uuid, today), NudgeVoice.seedFor("b7e9d4", today))
    }

    /**
     * The seed is the uuid's `String.hashCode` folded with the day, so the tie-break, and with it the
     * line a fresh habit opens on, is the same on every platform only while each hashes a string
     * alike. The figure is the one the Android app computes, worked out on the JVM.
     */
    @Test
    fun `the seed matches the JVM figure for a known habit and day`() {
        assertEquals(-45_500_266_069L, NudgeVoice.seedFor("a3f1c2", today))
    }

    @Test
    fun `tied histories open on every title and body pairing`() {
        val titles = (1..4).map { V("p.t$it") }
        val pairs = (0L until titles.size * pool.size).map { seed ->
            NudgeVoice.pick(titles, emptyMap(), seed) to
                NudgeVoice.pick(pool, emptyMap(), NudgeVoice.bodySeed(seed, titles.size))
        }.toSet()
        assertEquals(titles.size * pool.size, pairs.size)
    }

    // --- word: one wording a day ---

    private val titles = (1..4).map { V("p.t$it") }

    /** Today's keys were the least due to repeat, yet every ring of the day says the same thing. */
    @Test
    fun `a day already rung keeps its wording`() {
        val todays = RingWording("p.t3", "p.b5")
        val history = mapOf("p.t3" to 900L, "p.b5" to 900L)
        val (title, body) = NudgeVoice.word("a3f1c2", today, titles, pool, history, todays)
        assertEquals(V("p.t3") to V("p.b5"), title to body)
    }

    /** A pool edited since the first ring, or another voice's keys, cannot be repeated; the day picks afresh. */
    @Test
    fun `todays wording missing from the pools falls back to a fresh pick`() {
        val fresh = NudgeVoice.word("a3f1c2", today, titles, pool, emptyMap(), todays = null)
        assertEquals(
            fresh,
            NudgeVoice.word("a3f1c2", today, titles, pool, emptyMap(), RingWording("gone.t1", "gone.b1")),
        )
        assertEquals(fresh, NudgeVoice.word("a3f1c2", today, titles, pool, emptyMap(), RingWording("p.t1", "gone.b1")))
        assertEquals(fresh, NudgeVoice.word("a3f1c2", today, titles, pool, emptyMap(), RingWording("gone.t1", "p.b1")))
    }

    /**
     * A fresh day is the title and body pick Android has always made, tie-broken by [NudgeVoice.seedFor]
     * and [NudgeVoice.bodySeed]: the known habit's seed (-45 500 266 069, the JVM figure) takes the
     * fourth title and, through its body seed, the third body.
     */
    @Test
    fun `a fresh day picks as pick and bodySeed do`() {
        val seed = NudgeVoice.seedFor("a3f1c2", today)
        val expected = NudgeVoice.pick(titles, emptyMap(), seed) to
            NudgeVoice.pick(pool, emptyMap(), NudgeVoice.bodySeed(seed, titles.size))
        val word = NudgeVoice.word("a3f1c2", today, titles, pool, emptyMap(), todays = null)
        assertEquals(expected, word)
        assertEquals(V("p.t4") to V("p.b3"), word)
    }
}
