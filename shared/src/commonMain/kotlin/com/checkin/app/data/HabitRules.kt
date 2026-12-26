package com.checkin.app.data

/** Why a habit name was refused. */
enum class NameProblem { BLANK, TOO_LONG, DUPLICATE }

/**
 * The pure rules about habits: what a name may be, and which habit the app is showing. No DAO, no
 * clock, so `HabitRulesTest` can pin both exhaustively; the Android app's `HabitRepository` applies
 * them. They read a habit through [HabitFacts], so either app's stored type can be passed as it is.
 */
object HabitRules {

    /**
     * Short enough that the top bar's habit switcher, sharing its row with the tab's title, shows most
     * names whole, and "Check in to …" stays a one-line button label. Counted in code points of the
     * normalised name, so an emoji is one character and the spaces [normalise] strips count for nothing.
     */
    const val MAX_NAME_LENGTH = 16

    /**
     * The stored form of a name: trimmed, and with runs of ASCII whitespace collapsed to one space.
     * Inner non-ASCII spaces (a no-break space, an em space) are kept as typed.
     */
    fun normalise(name: String): String = name.trim().replace(WHITESPACE, " ")

    /**
     * What is wrong with [name], or null when it may be stored on habit [forId] (null for a new
     * habit). Unique among [activeHabits] ignoring case, because "Gym" and "gym" in one switcher are
     * the same habit to anyone reading it; archived habits do not count, since they are not in the
     * switcher — restoring one into a clash is refused at the restore instead.
     *
     * [MAX_NAME_LENGTH] binds a name being typed, never the one habit [forId] already holds: a name
     * stored under a longer limit, or synced from another device, still lets the habit's other
     * settings save.
     */
    fun nameProblem(name: String, activeHabits: List<HabitFacts>, forId: String? = null): NameProblem? {
        val normalised = normalise(name)
        val kept = forId != null && activeHabits.any { it.id == forId && it.name == normalised }
        return when {
            normalised.isEmpty() -> NameProblem.BLANK
            !kept && codePointCount(normalised) > MAX_NAME_LENGTH -> NameProblem.TOO_LONG
            activeHabits.any { it.id != forId && it.name.equals(normalised, ignoreCase = true) } ->
                NameProblem.DUPLICATE
            else -> null
        }
    }

    /**
     * The [problem] a name field shows: a blank name only once a save has been attempted, since an
     * emptied field is no mistake until the user tries to keep it; a name too long or already taken
     * as soon as it is typed.
     */
    fun shownNameProblem(problem: NameProblem?, saveAttempted: Boolean): NameProblem? =
        problem?.takeIf { it != NameProblem.BLANK || saveAttempted }

    /**
     * The habit every screen shows: the one with the open session if there is one, otherwise the
     * stored selection, otherwise the first active habit.
     *
     * **The open session wins, and that is the switcher lock.** There is one open session across all
     * habits, so while it runs the app is about that habit on every tab; showing another would put a
     * Check In button on screen for a habit the repository would then refuse. The fallback covers a
     * stored selection that has since been archived. Null only when no habit is active, which iOS
     * answers with the habit setup page and Android with [shownHabit].
     */
    fun <H : HabitFacts> effectiveSelection(storedId: String?, runningHabitId: String?, activeHabits: List<H>): H? =
        activeHabits.firstOrNull { it.id == runningHabitId }
            ?: activeHabits.firstOrNull { it.id == storedId }
            ?: activeHabits.firstOrNull()

    /**
     * The habit Android's tabs show, of every habit in [habits], active and archived: as
     * [effectiveSelection] while any is active. With none active it is the archived habit the stored
     * selection still names (`HabitWrites.selectionAfterArchive` leaves it there), else the one
     * [changedAt] says was written last, so History, Reports and the export keep a record to show.
     * The open session's habit is shown even when another device archived it, so the session can
     * still be checked out of. Null only for a record with no habit at all.
     */
    fun <H : HabitFacts> shownHabit(
        storedId: String?,
        runningHabitId: String?,
        habits: List<H>,
        changedAt: (H) -> Long,
    ): H? = habits.firstOrNull { it.id == runningHabitId }
        ?: effectiveSelection(storedId, runningHabitId, habits.filterNot { it.archived })
        ?: habits.firstOrNull { it.id == storedId }
        ?: habits.maxByOrNull(changedAt)

    /**
     * Java's `\s`, spelled out: Kotlin/Native's regex engine is not Java's, and naming the class keeps
     * both apps collapsing exactly the same characters.
     */
    private val WHITESPACE = Regex("[ \t\n\u000B\u000C\r]+")

    /**
     * Code points in [text], as Java's `String.codePointCount` counts them: a surrogate pair is one,
     * and an unpaired surrogate is one on its own. The standard library has no common equivalent.
     */
    private fun codePointCount(text: String): Int {
        var count = 0
        var i = 0
        while (i < text.length) {
            val pair = text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()
            i += if (pair) 2 else 1
            count++
        }
        return count
    }
}
