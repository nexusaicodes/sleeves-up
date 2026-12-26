package com.checkin.app.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HabitRulesTest {

    private data class TestHabit(
        override val id: String,
        override val name: String?,
        override val archived: Boolean = false,
    ) : HabitFacts

    private fun habit(id: Int, name: String?, archived: Boolean = false) = TestHabit(id.toString(), name, archived)

    @Test
    fun `names are trimmed and their inner whitespace collapsed`() {
        assertEquals("Morning run", HabitRules.normalise("  Morning \t  run "))
    }

    @Test
    fun `a blank or over-long name is refused`() {
        assertEquals(NameProblem.BLANK, HabitRules.nameProblem("   ", emptyList()))
        assertEquals(
            NameProblem.TOO_LONG,
            HabitRules.nameProblem("x".repeat(HabitRules.MAX_NAME_LENGTH + 1), emptyList()),
        )
        assertNull(HabitRules.nameProblem("x".repeat(HabitRules.MAX_NAME_LENGTH), emptyList()))
    }

    /** The limit is what the user sees: an emoji is one character, and stripped spaces are none. */
    @Test
    fun `the length limit counts code points of the normalised name`() {
        val emoji = "\uD83C\uDFC3" // one code point, two UTF-16 units
        assertNull(HabitRules.nameProblem("x".repeat(HabitRules.MAX_NAME_LENGTH - 1) + emoji, emptyList()))
        assertNull(HabitRules.nameProblem("  " + "x".repeat(HabitRules.MAX_NAME_LENGTH) + "  ", emptyList()))
        assertEquals(
            NameProblem.TOO_LONG,
            HabitRules.nameProblem("x".repeat(HabitRules.MAX_NAME_LENGTH) + emoji, emptyList()),
        )
    }

    @Test
    fun `a duplicate is judged ignoring case and against other habits only`() {
        val active = listOf(habit(1, "Gym"))

        assertEquals(NameProblem.DUPLICATE, HabitRules.nameProblem(" gym ", active))
        // Renaming a habit to its own name is not a clash with itself.
        assertNull(HabitRules.nameProblem("GYM", active, forId = "1"))
    }

    @Test
    fun `the open session's habit outranks the stored selection`() {
        val active = listOf(habit(1, "Gym"), habit(2, "Writing"))

        assertEquals(
            "2",
            HabitRules.effectiveSelection(storedId = "1", runningHabitId = "2", activeHabits = active)?.id,
        )
        assertEquals(
            "1",
            HabitRules.effectiveSelection(storedId = "1", runningHabitId = null, activeHabits = active)?.id,
        )
        assertEquals(
            "1",
            HabitRules.effectiveSelection(storedId = "9", runningHabitId = null, activeHabits = active)?.id,
        )
        assertNull(HabitRules.effectiveSelection(storedId = "1", runningHabitId = null, activeHabits = emptyList()))
    }

    @Test
    fun `with no habit active the shown habit is the stored one and then the last written`() {
        val gym = habit(1, "Gym").copy(archived = true)
        val writing = habit(2, "Writing").copy(archived = true)
        val changed = mapOf("1" to 20L, "2" to 10L)
        fun shown(stored: String?, running: String?, vararg habits: TestHabit) =
            HabitRules.shownHabit(stored, running, habits.toList()) { changed.getValue(it.id) }?.id

        assertEquals("2", shown("2", null, gym, writing))
        assertEquals("1", shown(null, null, gym, writing))
        assertEquals("1", shown("9", null, gym, writing))
        // An active habit outranks an archived one still stored; the open session's outranks both.
        assertEquals("1", shown("2", null, gym.copy(archived = false), writing))
        assertEquals("2", shown("1", "2", gym.copy(archived = false), writing))
        assertNull(shown("1", null))
    }

    /**
     * Only ASCII whitespace collapses, the set Java's `\s` matches, so a name stored by one app
     * reads the same in the other. A no-break space or an em space inside a name is kept as typed.
     */
    @Test
    fun `only ASCII whitespace collapses inside a name`() {
        assertEquals("a b", HabitRules.normalise("a\u000B\u000C b"))
        assertEquals("a\u00A0b", HabitRules.normalise("a\u00A0b"))
        assertEquals("a\u2003b", HabitRules.normalise("a\u2003b"))
    }

    /** As Java counts them: a lone surrogate is one code point, a pair is one too. */
    @Test
    fun `an unpaired surrogate counts as one code point`() {
        val lone = "\uD83C"
        assertNull(HabitRules.nameProblem("x".repeat(HabitRules.MAX_NAME_LENGTH - 1) + lone, emptyList()))
        assertEquals(
            NameProblem.TOO_LONG,
            HabitRules.nameProblem("x".repeat(HabitRules.MAX_NAME_LENGTH) + lone, emptyList()),
        )
    }

    @Test
    fun `a duplicate ignores case beyond ASCII`() {
        assertEquals(NameProblem.DUPLICATE, HabitRules.nameProblem("écrire", listOf(habit(1, "ÉCRIRE"))))
    }

    @Test
    fun `a blank name is shown only once a save is attempted`() {
        assertNull(HabitRules.shownNameProblem(NameProblem.BLANK, saveAttempted = false))
        assertEquals(NameProblem.BLANK, HabitRules.shownNameProblem(NameProblem.BLANK, saveAttempted = true))
    }

    @Test
    fun `a long or taken name is shown as it is typed`() {
        for (problem in listOf(NameProblem.TOO_LONG, NameProblem.DUPLICATE)) {
            assertEquals(problem, HabitRules.shownNameProblem(problem, saveAttempted = false))
            assertEquals(problem, HabitRules.shownNameProblem(problem, saveAttempted = true))
        }
        assertNull(HabitRules.shownNameProblem(null, saveAttempted = true))
    }

    @Test
    fun `a habit keeps a name longer than the limit but cannot be given one`() {
        val longName = "A".repeat(HabitRules.MAX_NAME_LENGTH + 2)
        val habits = listOf(habit(1, longName), habit(2, "Gym"))
        assertNull(HabitRules.nameProblem(longName, habits, forId = "1"))
        assertEquals(NameProblem.TOO_LONG, HabitRules.nameProblem(longName + "B", habits, forId = "1"))
        assertEquals(NameProblem.TOO_LONG, HabitRules.nameProblem(longName, habits, forId = "2"))
        assertEquals(NameProblem.TOO_LONG, HabitRules.nameProblem(longName, habits))
    }
}
