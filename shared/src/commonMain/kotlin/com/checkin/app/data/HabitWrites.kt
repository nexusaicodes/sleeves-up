package com.checkin.app.data

/** What archiving a habit did, or why it was refused. */
enum class ArchiveResult {
    ARCHIVED,

    /** The habit has the open session; check out first. */
    RUNNING,
}

/**
 * When a habit may be selected, archived or restored, decided from the rows a write reads. Each app
 * reads its own record and asks here, so both refuse the same writes: one open session across all
 * habits locks the selection to it, the running habit cannot be archived, and a restored habit is held
 * to the uniqueness rule an active one is. Archiving the last active habit is allowed: with none
 * active, Android keeps the app open on that habit's record (`HabitRules.shownHabit`) and iOS owes the
 * habit setup page again (`FirstRun.setupKind`).
 *
 * Every `activeHabits` is the active habits in creation order (`id` ascending), which is the order
 * the switcher lists them in and decides which habit an archive moves the selection to.
 *
 * A `selectedId` of null is a record where nothing was ever chosen: the first active habit is shown,
 * so it is read as that one.
 */
object HabitWrites {

    /** Whether [target] may become the selection: it exists, is active, and no other habit is running. */
    fun canSelect(target: HabitFacts?, runningHabitId: String?): Boolean =
        target != null && !target.archived && (runningHabitId == null || runningHabitId == target.id)

    /** Why [habitId] cannot be archived, or null when it can. */
    fun archiveRefusal(habitId: String, runningHabitId: String?): ArchiveResult? =
        if (runningHabitId == habitId) ArchiveResult.RUNNING else null

    /**
     * The selection to store once [habitId] is archived: the first active habit left when the
     * selection was [habitId], otherwise null for leaving it as it is. Archiving the last habit leaves
     * the stored id on it, which [takesSelection] hands to the next habit made or restored.
     */
    fun selectionAfterArchive(habitId: String, selectedId: String?, activeHabits: List<HabitFacts>): String? =
        if ((selectedId ?: activeHabits.firstOrNull()?.id) ==
            habitId
        ) {
            activeHabits.firstOrNull { it.id != habitId }?.id
        } else {
            null
        }

    /**
     * Whether a habit just made or restored becomes the stored selection: when [selectedId] names
     * none of [activeHabits], the active habits before it. That is the stored id left on the last
     * habit archived; taking it over keeps the screen on this habit when that one is restored later,
     * where `HabitRules.effectiveSelection` would otherwise move back to it.
     */
    fun takesSelection(selectedId: String?, activeHabits: List<HabitFacts>): Boolean =
        if (selectedId == null) activeHabits.isEmpty() else activeHabits.none { it.id == selectedId }

    /**
     * Why [habit] cannot be restored, or null when it can: its name taken by an active habit since.
     * Only a clash refuses it; the name it already holds is never too long to keep.
     */
    fun restoreProblem(habit: HabitFacts, activeHabits: List<HabitFacts>): NameProblem? = habit.name
        ?.let { HabitRules.nameProblem(it, activeHabits, forId = habit.id) }
        ?.takeIf { it == NameProblem.DUPLICATE }
}
