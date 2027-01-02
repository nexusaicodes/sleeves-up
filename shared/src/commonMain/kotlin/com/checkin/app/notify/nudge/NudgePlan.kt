package com.checkin.app.notify.nudge

import com.checkin.app.notify.nudge.NudgeVoice.Voice
import com.checkin.app.session.SessionSchedule
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** A voice's pools of wording keys, from which a title and a body are picked independently. */
data class VoiceKeys(val titles: List<NudgeVariant>, val bodies: List<NudgeVariant>)

/** One habit as [NudgePlan.planLadders] reads it. */
data class LadderHabit(
    /** The habit's id, which also seeds the wording's tie-break as on Android. */
    val habitId: String,
    /** Today's facts. Their `nowMillis` is ignored: the plan reads every habit at its own now. */
    val today: NudgeFacts,
    /** The last day before today holding a session of this habit, open ones included; null for none. */
    val lastSessionDayBeforeToday: LocalDate?,
    /** The step the next ring of today takes (`NudgeRecord.nextStep`): 0 when none has rung. */
    val nextStepToday: Int,
    /** The keys today's first shown ring carried, which today's later rings repeat; null when none rang. */
    val todaysWording: RingWording?,
    /** Every wording key shown for this habit within `NudgeVoice.HISTORY_MS`, and when last shown. */
    val shownWording: Map<String, Long>,
)

/**
 * One ring of a ladder to schedule: the habit, the instant, which ring of its day, and the wording.
 * [habitId], [date] and [step] are the key its `nudges` row takes once it has rung.
 */
data class PlannedRing(
    val habitId: String,
    val date: LocalDate,
    val step: Int,
    val fireAtMs: Long,
    val ring: NudgeDay.Ring,
    val voice: Voice,
    val titleKey: String,
    val bodyKey: String,
)

/**
 * A ladder plan: [rings] soonest first, and [truncatedAtMs], the earliest ring the plan left out that
 * it should hold — a first ring, or a re-ring of today or tomorrow, the budget cut, or tomorrow's
 * first ring when the budget covers only today — which is where the plan must be redone before it
 * runs dry. Null when every first ring and today's and tomorrow's ladders all fit.
 */
data class RingPlan(val rings: List<PlannedRing>, val truncatedAtMs: Long?)

/**
 * Habit reminders planned ahead, for a platform that cannot decide when a notification fires: on
 * iOS a scheduled request fires on its own, with no code run, so each ring is decided when it is
 * scheduled and the plan is redone whenever app code runs.
 *
 * [planLadders] asks the ladder rules ([NudgeDay]) of a plan: each habit's first ring at its minute
 * for as many days as the budget's first-ring share allows, then re-rings spaced as the ladder backs
 * off ([NudgeConfig.gapMs]), every ring assumed left alone: today's live ladders first, then
 * tomorrow's, each shared round-robin across habits within what is left of [BUDGET]. A check-in, a
 * check-out, a snooze or a skip each runs app code, which replans, so the plan anticipates none.
 *
 * Wording follows `NudgeVoice`: the voice from the last session day, the least recently shown title
 * and body, ties broken by the same seed, and one wording for every ring of a habit's day.
 *
 * **Every future day is planned as if no session happens before it**, which is exactly the case in
 * which its rings are still true: a session ends the habit's day and replans, since every check-in
 * passes through the app. So a later day's voice turns returning as the empty days add up, and each
 * planned wording counts as shown when its first ring fires.
 */
object NudgePlan {

    /** Pending notifications iOS keeps per app, measured on a device (`docs/ios-decisions.md`). */
    const val PENDING_LIMIT = 64

    /** The furthest ahead a plan reaches, however few habits share the budget. */
    const val MAX_DAYS = 14

    /** Slots held back for the open session's reminders, which are scheduled at check-in. */
    const val RESERVED = SessionSchedule.MAX_REMINDERS_PER_SESSION

    /** The pending slots a ladder plan may fill. */
    const val BUDGET = PENDING_LIMIT - RESERVED

    /** The part of [BUDGET] first rings may take, so every live ladder keeps the rest for re-rings. */
    private const val FIRST_RING_SHARE = BUDGET / 2

    /**
     * Days of first rings a ladder plan covers for [habitCount] habits: the first-ring share split
     * between them, at most [MAX_DAYS], and at least two — today and tomorrow — while two first rings
     * each fit in [BUDGET], so tomorrow's reminders are pending however today ends. Past that, one.
     */
    fun daysAhead(habitCount: Int): Int {
        if (habitCount <= 0) return 0
        val floor = if (2 * habitCount <= BUDGET) 2 else 1
        return (FIRST_RING_SHARE / habitCount).coerceIn(floor, MAX_DAYS)
    }

    /**
     * The ladder rings for [habits] from [nowMs] on, soonest first and at most [BUDGET] of them.
     *
     * Each habit's first rings are fixed: today's if today's ladder has not rung yet, and the band
     * opening of each later day within [daysAhead]. What the budget has left goes to today's
     * re-rings, one per live ladder per round, in the order [habits] are given, the last partial round
     * soonest-next-ring first; so a ladder that runs out early (a long snooze, a late minute) leaves
     * its share to the others. What is still left goes the same way to tomorrow's re-rings, whose
     * first rings are fixed whenever [daysAhead] reaches two, so tomorrow keeps a ladder even when no
     * code runs overnight. A ring already due starts one snooze length from now, as
     * [NudgeEligibility.nextRingAt] arms it. Re-rings are spaced by [NudgeConfig.gapMs] as if each ring
     * is left alone: today's continue from the step today's ladder has reached, and tomorrow's start
     * over after tomorrow's first ring. Any answer runs code, which replans.
     *
     * Every ring of one habit's day carries that day's wording: today's rung wording when today's
     * ladder is already ringing, otherwise a fresh [NudgeVoice.word] pick that counts as shown at the
     * day's first planned ring. Every future day is planned as if no session happens before it, so a
     * later day's voice turns returning as the empty days add up.
     *
     * @param habits in the order every device shares (`created_at`, then `id`).
     * @param copy each voice's pools of wording keys.
     */
    fun planLadders(habits: List<LadderHabit>, nowMs: Long, zone: TimeZone, copy: (Voice) -> VoiceKeys): RingPlan {
        if (habits.isEmpty()) return RingPlan(emptyList(), null)
        val today = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(zone).date
        val days = daysAhead(habits.size)
        val ladders = habits.map { ladderFor(it, today, nowMs, zone, days) }
        val fixed = ladders.flatMap { it.firstRings }
        val todays = shareReRings(ladders.map { it.todaysReRings }, BUDGET - fixed.size)
        val tomorrows = shareReRings(ladders.map { it.tomorrowsReRings }, BUDGET - fixed.size - todays.size)
        val order = habits.withIndex().associate { (index, habit) -> habit.habitId to index }
        val chosen = (fixed + todays + tomorrows)
            .sortedWith(compareBy<Slot>({ it.fireAtMs }, { order.getValue(it.habit.habitId) }))
            .take(BUDGET)
        val planned = chosen.toSet()
        val tomorrow = today.plus(1, DateTimeUnit.DAY)
        val tomorrowUnplanned = if (days < 2) {
            habits.map { NudgeSchedule.bandOn(tomorrow, zone, it.today.reminderMinute).first }
        } else {
            emptyList()
        }
        val cut = (fixed + ladders.flatMap { it.todaysReRings + it.tomorrowsReRings })
            .filter { it !in planned }
            .map { it.fireAtMs }
        val truncatedAtMs = (cut + tomorrowUnplanned).minOrNull()
        val worded = wordAll(chosen, today, copy)
        return RingPlan(chosen.map { worded.getValue(it) }, truncatedAtMs)
    }

    /** A ring's instant before it is worded. Compared by identity, so two habits' rings never merge. */
    private class Slot(val habit: LadderHabit, val date: LocalDate, val fireAtMs: Long, val ring: NudgeDay.Ring)

    /** One habit's fixed first rings and its re-ring candidates for today and tomorrow, soonest first. */
    private class Ladder(val firstRings: List<Slot>, val todaysReRings: List<Slot>, val tomorrowsReRings: List<Slot>)

    private fun ladderFor(habit: LadderHabit, today: LocalDate, nowMs: Long, zone: TimeZone, days: Int): Ladder {
        val facts = habit.today.copy(nowMillis = nowMs)
        val todaysBand = NudgeSchedule.bandOn(today, zone, facts.reminderMinute)
        val start = when (val day = NudgeDay.of(facts, zone)) {
            is NudgeDay.BeforeBand -> Slot(habit, today, day.opensAt, NudgeDay.Ring.FIRST)
            NudgeDay.FirstDue -> Slot(habit, today, nowMs + facts.snoozeMs, NudgeDay.Ring.FIRST)
            is NudgeDay.Ringing ->
                Slot(habit, today, if (day.nextAt > nowMs) day.nextAt else nowMs + facts.snoozeMs, NudgeDay.Ring.AGAIN)
            else -> null
        }?.takeIf { it.fireAtMs in todaysBand }
        val firstRings = buildList {
            if (start?.ring == NudgeDay.Ring.FIRST) add(start)
            for (offset in 1 until days) {
                val day = today.plus(offset, DateTimeUnit.DAY)
                add(Slot(habit, day, NudgeSchedule.bandOn(day, zone, facts.reminderMinute).first, NudgeDay.Ring.FIRST))
            }
        }
        // A start is a re-ring candidate itself only when it is one (AGAIN); a FIRST start is fixed above.
        val todaysReRings = if (start != null && !facts.heldByOtherSession) {
            val step = facts.ringsSinceReset + 1
            val all = stepsWithin(habit, today, todaysBand, start.fireAtMs, step)
            if (start.ring == NudgeDay.Ring.AGAIN) all else all.drop(1)
        } else {
            emptyList()
        }
        // Tomorrow's ladder follows tomorrow's first ring, which is planned only when days reach two.
        val tomorrowsReRings = if (days >= 2) {
            val tomorrow = today.plus(1, DateTimeUnit.DAY)
            val band = NudgeSchedule.bandOn(tomorrow, zone, facts.reminderMinute)
            stepsWithin(habit, tomorrow, band, band.first, 1).drop(1)
        } else {
            emptyList()
        }
        return Ladder(firstRings, todaysReRings, tomorrowsReRings)
    }

    /**
     * Rings on [date] from [from] on, strictly inside [band], each spaced from the one before by [NudgeConfig.gapMs] at
     * the habit's snooze length; the ring at [from] is the [fromStep]th since the last reset. All are marked
     * [NudgeDay.Ring.AGAIN], so a caller whose [from] is a first ring drops it.
     */
    private fun stepsWithin(
        habit: LadderHabit,
        date: LocalDate,
        band: LongRange,
        from: Long,
        fromStep: Int,
    ): List<Slot> = generateSequence(from to fromStep) { (at, step) ->
        at + NudgeConfig.gapMs(habit.today.snoozeMinutes, step) to step + 1
    }
        .takeWhile { (at, _) -> at in band }
        .map { (at, _) -> Slot(habit, date, at, NudgeDay.Ring.AGAIN) }
        .toList()

    /** Up to [budget] re-rings, one per ladder per round; a partial round goes soonest-next-ring first. */
    private fun shareReRings(ladders: List<List<Slot>>, budget: Int): List<Slot> {
        val next = IntArray(ladders.size)
        val taken = mutableListOf<Slot>()
        var left = budget
        while (left > 0) {
            val open = ladders.indices.filter { next[it] < ladders[it].size }
            if (open.isEmpty()) break
            val round = if (open.size <= left) {
                open
            } else {
                open.sortedBy { ladders[it][next[it]].fireAtMs }.take(left)
            }
            round.forEach { taken += ladders[it][next[it]++] }
            left -= round.size
        }
        return taken
    }

    /** Words every chosen ring, one wording per habit's day, each day in date order over a running history. */
    private fun wordAll(chosen: List<Slot>, today: LocalDate, copy: (Voice) -> VoiceKeys): Map<Slot, PlannedRing> {
        val worded = mutableMapOf<Slot, PlannedRing>()
        for (slots in chosen.groupBy { it.habit.habitId }.values) {
            val habit = slots.first().habit
            val history = habit.shownWording.toMutableMap()
            for ((date, daySlots) in slots.groupBy { it.date }.toList().sortedBy { it.first }) {
                val first = daySlots.minBy { it.fireAtMs }
                // A session today is the last one before any later day, since none is assumed after it.
                val lastSession =
                    if (date != today && habit.today.hasCheckedInToday) today else habit.lastSessionDayBeforeToday
                val voice = NudgeVoice.voiceFor(lastSession, date)
                val pools = copy(voice)
                val todays = habit.todaysWording.takeIf { date == today && first.ring == NudgeDay.Ring.AGAIN }
                val (title, body) = NudgeVoice.word(habit.habitId, date, pools.titles, pools.bodies, history, todays)
                history[title.key] = first.fireAtMs
                history[body.key] = first.fireAtMs
                val firstStep = if (date == today) habit.nextStepToday else 0
                daySlots.sortedBy { it.fireAtMs }.forEachIndexed { index, slot ->
                    worded[slot] = PlannedRing(
                        habitId = habit.habitId,
                        date = date,
                        step = firstStep + index,
                        fireAtMs = slot.fireAtMs,
                        ring = slot.ring,
                        voice = voice,
                        titleKey = title.key,
                        bodyKey = body.key,
                    )
                }
            }
        }
        return worded
    }
}
