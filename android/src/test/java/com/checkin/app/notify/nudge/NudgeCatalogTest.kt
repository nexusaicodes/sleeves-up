package com.checkin.app.notify.nudge

import com.checkin.app.notify.nudge.Nudge
import com.checkin.app.notify.nudge.NudgeCatalog
import com.checkin.app.notify.nudge.NudgeVoice.Voice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The catalog `error()`s on an unregistered nudge, so a [Nudge] added without copy compiles, passes
 * every other test, and then throws at send time — inside a broadcast receiver, on a device, for a
 * notification nobody was watching for. These make that a failure at build time instead.
 */
class NudgeCatalogTest {

    @Test
    fun `every nudge has copy in every voice`() {
        Nudge.entries.forEach { nudge ->
            Voice.entries.forEach { voice ->
                val copy = runCatching { NudgeCatalog.copyFor(nudge, voice) }.getOrNull()
                assertTrue("$nudge has no copy in $voice", copy != null)
                assertEquals("$nudge/$voice titles", TITLES_PER_VOICE, copy!!.titles.size)
                assertEquals("$nudge/$voice bodies", BODIES_PER_VOICE, copy.bodies.size)
            }
        }
    }

    /**
     * Keys are what the ledger remembers, so a key shared by two wordings would rotate them as one,
     * and a key that does not name its voice could collide with a variant added to another pool.
     */
    @Test
    fun `wording keys are unique and name their voice`() {
        val keys = Nudge.entries.flatMap { nudge ->
            Voice.entries.flatMap { voice ->
                val copy = NudgeCatalog.copyFor(nudge, voice)
                val prefix = voice.name.lowercase() + "."
                (copy.titles + copy.bodies).map { it.key }.onEach {
                    assertTrue("$it is not under $prefix", it.startsWith(prefix))
                }
            }
        }
        assertEquals(keys.size, keys.toSet().size)
    }

    /** Slots are fixed numbers; two nudges on one would replace each other in a habit's tray. */
    @Test
    fun `no two nudges share a slot`() {
        val slots = Nudge.entries.map { it.slot }
        assertEquals(slots.size, slots.toSet().size)
    }

    /** A ledger key resolves by the nudge's name; any other key is not a ring. */
    @Test
    fun `stored keys resolve by name and an unknown key reads as nothing`() {
        Nudge.entries.forEach { assertEquals(it, Nudge.fromStoredKey(it.name)) }
        assertNull(Nudge.fromStoredKey("NOT_CHECKED_IN_MORNING"))
        assertNull(Nudge.fromStoredKey("SOMETHING_ELSE"))
    }

    private companion object {
        const val TITLES_PER_VOICE = 4
        const val BODIES_PER_VOICE = 12
    }
}
