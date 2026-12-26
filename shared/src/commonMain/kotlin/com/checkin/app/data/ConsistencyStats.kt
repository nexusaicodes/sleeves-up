package com.checkin.app.data

import com.checkin.app.data.local.DailyAggregate
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/**
 * Pure statistics over a date-keyed map of days that had sessions.
 *
 * Showing up is the unit. A day counts because it has an entry, not because its hours cleared a
 * bar — so a 45-minute day on a bad week counts exactly as much as a nine-hour one.
 *
 * **Hours are carried, never ranked.** Nothing here returns a longest day, a personal best or a run
 * length, because every one of those is a baseline something else can then be measured against, and
 * a measured quantity is a graded one. [totalDurationMs] is a sum and is meant to be read as a sum.
 */
object ConsistencyStats {

    private fun showedUp(summaries: Map<String, DailyAggregate>, date: LocalDate): Boolean =
        summaries.containsKey(date.toString())

    /**
     * The last day that counts: [today] once it holds a completed session, otherwise yesterday.
     *
     * Every window in the app ends here, so a day joins the counts and the calendar the moment it is
     * checked out rather than at the next midnight.
     *
     * Conditional on purpose. A window that always ended at [today] would open every morning with a
     * missed day and a dipped count, then un-report both at the first check-out — the failure-first
     * reading this app has no room for. Ending at yesterday until today has produced something means
     * the numbers only ever move upward during a day.
     *
     * The test is free because the aggregate queries keep only completed sessions: a key for [today]
     * in [summaries] *is* "today has ended a session", so an open one correctly counts for nothing.
     * It follows that [summaries] can hold no key later than the returned day, which is why
     * [totalDurationMs] and [showedUpDays] need no range of their own. Callers ask for today with a
     * one-day query, never by reading the whole record.
     */
    fun countedThrough(summaries: Map<String, DailyAggregate>, today: LocalDate): LocalDate =
        if (showedUp(summaries, today)) today else today.minus(1, DateTimeUnit.DAY)

    /**
     * [countedThrough] for a habit archived on [archivedOn], where its counting ends: no day after it is
     * one the user missed. [summaries] covers [archivedOn] to today. The archive's own day counts only
     * when shown up for, and a later session, brought by another device or open as it was archived,
     * carries the count to its day, so no recorded day is ever left out.
     */
    fun countedThroughArchived(summaries: Map<String, DailyAggregate>, archivedOn: LocalDate): LocalDate =
        summaries.keys.maxOrNull()?.let(LocalDate::parse) ?: archivedOn.minus(1, DateTimeUnit.DAY)

    fun showedUpDays(summaries: Map<String, DailyAggregate>): Int = summaries.size

    fun totalDurationMs(summaries: Map<String, DailyAggregate>): Long = summaries.values.sumOf { it.totalDurationMs }

    /** Completed sessions across [summaries], however they are spread over the days. */
    fun totalSessions(summaries: Map<String, DailyAggregate>): Int = summaries.values.sumOf { it.sessionCount }
}
