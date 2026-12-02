package com.checkin.app.notify.nudge

import com.checkin.app.notify.nudge.NudgeVoice.Voice
import com.checkin.app.session.SessionSchedule
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.math.min
import kotlin.time.Instant

/** One habit as [NudgePlan] reads it. */
data class PlanHabit(
    val habitId: Long,
    /** The permanent identity, which seeds the wording's tie-break as on Android. */
    val uuid: String,
    /** The reminder's minute of the day, already clamped to `NudgeSchedule.minuteRange`. */
    val reminderMinute: Int,
    /** The last day before today holding a session of this habit, open ones included; null for none. */
    val lastSessionDayBeforeToday: LocalDate?,
    /** Whether today holds a session of this habit, an open one included. */
    val hasSessionToday: Boolean,
    /** Whether today's reminder has already been shown, so today's is spent. */
    val shownToday: Boolean,
    /** Every wording key shown for this habit within `NudgeVoice.HISTORY_MS`, and when last shown. */
    val shownWording: Map<String, Long>,
)

/** A voice's pools of wording keys, from which a title and a body are picked independently. */
data class VoiceKeys(val titles: List<NudgeVariant>, val bodies: List<NudgeVariant>)

/** One reminder to schedule: the habit, the instant, and the wording it carries. */
data class PlannedNudge(
    val habitId: Long,
    val date: LocalDate,
    val fireAtMs: Long,
    val voice: Voice,
    val titleKey: String,
    val bodyKey: String,
)

/** One habit as [NudgePlan.planLadders] reads it. */
data class LadderHabit(
    val habitId: Long,
    /** The permanent identity, which seeds the wording's tie-break as on Android. */
    val uuid: String,
    /** Today's facts. Their `nowMillis` is ignored: the plan reads every habit at its own now. */
    val today: NudgeFacts,
    /** The last day before today holding a session of this habit, open ones included; null for none. */
    val lastSessionDayBeforeToday: LocalDate?,
    /** The keys today's first shown ring carried, which today's later rings repeat; null when none rang. */
    val todaysWording: RingWording?,
    /** Every wording key shown for this habit within `NudgeVoice.HISTORY_MS`, and when last shown. */
    val shownWording: Map<String, Long>,
)

/** One ring of a ladder to schedule: the habit, the instant, which ring of its day, and the wording. */
data class PlannedRing(
    val habitId: Long,
    val date: LocalDate,
    val fireAtMs: Long,
    val ring: NudgeDay.Ring,
    val voice: Voice,
    val titleKey: String,
    val bodyKey: String,
)

/**
 * A ladder plan: [rings] soonest first, and [truncatedAtMs], the earliest ring the plan left out that
 * it should hold — one of today's rings the budget cut, or tomorrow's first ring when the budget
 * covers only today — which is where the plan must be redone before it runs dry. Null when today's
 * ladders and tomorrow's first rings all fit.
 */
data class RingPlan(val rings: List<PlannedRing>, val truncatedAtMs: Long?)

/**
 * Habit reminders planned ahead, for a platform that cannot decide when a notification fires: on
 * iOS a scheduled request fires on its own, with no code run, so each reminder is decided when it is
 * scheduled and the plan is redone whenever app code runs.
 *
 * Two plans are made here. [planLadders] asks the ladder rules ([NudgeDay]) of a plan: each habit's
 * first ring at its minute for as many days as the budget's first-ring share allows, then re-rings
 * one snooze length apart on the live ladder — today's while today can still re-ring, otherwise
 * tomorrow's — shared round-robin across habits within what is left of [BUDGET]. A check-in, a
 * check-out, a snooze or a skip each runs app code, which replans, so the plan anticipates none.
 *
 * [plan] asks the once-a-day rules: one reminder per habit per day, none on a day already holding a
 * session, in the habit's band from its minute up to midnight, a reminder already due put off by
 * `NudgeConfig.DUE_NOW_DELAY_MS`, and `NudgeConfig.MIN_GAP_MS` held between any two habits'
 * reminders, deferring the later one and dropping it if that runs past midnight.
 *
 * Wording follows `NudgeVoice` in both: the voice from the last session day, the least recently
 * shown title and body, ties broken by the same seed.
 *
 * **Every future day is planned as if no session happens before it**, which is exactly the case in
 * which its reminder is still true: a session cancels the habit's reminder and replans, since every
 * check-in passes through the app. So a later day's voice turns returning as the empty days add up,
 * and each planned wording counts as shown when its reminder fires.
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
    fun ladderDaysAhead(habitCount: Int): Int {
        if (habitCount <= 0) return 0
        val floor = if (2 * habitCount <= BUDGET) 2 else 1
        return (FIRST_RING_SHARE / habitCount).coerceIn(floor, MAX_DAYS)
    }

    /**
     * The ladder rings for [habits] from [nowMs] on, soonest first and at most [BUDGET] of them.
     *
     * Each habit's first rings are fixed: today's if today's ladder has not rung yet, and the band
     * opening of each later day within [ladderDaysAhead]. What the budget has left goes to re-rings
     * one per live ladder per round, in habit-id order, the last partial round soonest-next-ring
     * first; so a ladder that runs out early (a long snooze, a late minute) leaves its share to the
     * others. A ring already due starts one snooze length from now, as [NudgeEligibility.nextRingAt]
     * arms it.
     *
     * Every ring of one habit's day carries that day's wording: today's rung wording when today's
     * ladder is already ringing, otherwise a fresh [NudgeVoice.word] pick that counts as shown at the
     * day's first planned ring. Every future day is planned as if no session happens before it, so a
     * later day's voice turns returning as the empty days add up.
     *
     * @param copy each voice's pools of wording keys.
     */
    fun planLadders(habits: List<LadderHabit>, nowMs: Long, zone: TimeZone, copy: (Voice) -> VoiceKeys): RingPlan {
        if (habits.isEmpty()) return RingPlan(emptyList(), null)
        val today = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(zone).date
        val days = ladderDaysAhead(habits.size)
        val ladders = habits.sortedBy { it.habitId }.map { ladderFor(it, today, nowMs, zone, days) }
        val fixed = ladders.flatMap { it.firstRings }
        val chosen = (fixed + shareReRings(ladders, BUDGET - fixed.size))
            .sortedWith(compareBy<Slot>({ it.fireAtMs }, { it.habit.habitId }))
            .take(BUDGET)
        val planned = chosen.toSet()
        val tomorrow = today.plus(1, DateTimeUnit.DAY)
        val tomorrowUnplanned = if (days < 2) {
            habits.map { NudgeSchedule.bandOn(tomorrow, zone, it.today.reminderMinute).first }
        } else {
            emptyList()
        }
        val todayCut = (fixed + ladders.flatMap { it.reRings })
            .filter { it.date == today && it !in planned }
            .map { it.fireAtMs }
        val truncatedAtMs = (todayCut + tomorrowUnplanned).minOrNull()
        val worded = wordAll(chosen, today, copy)
        return RingPlan(chosen.map { worded.getValue(it) }, truncatedAtMs)
    }

    /** A ring's instant before it is worded. Compared by identity, so two habits' rings never merge. */
    private class Slot(val habit: LadderHabit, val date: LocalDate, val fireAtMs: Long, val ring: NudgeDay.Ring)

    /** One habit's fixed first rings and its live ladder's re-ring candidates, soonest first. */
    private class Ladder(val firstRings: List<Slot>, val reRings: List<Slot>)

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
        val reRings = when {
            start != null && !facts.heldByOtherSession -> {
                val from = if (start.ring == NudgeDay.Ring.AGAIN) start.fireAtMs else start.fireAtMs + facts.snoozeMs
                stepsWithin(habit, today, todaysBand, from, facts.snoozeMs)
            }
            days >= 2 -> {
                val tomorrow = today.plus(1, DateTimeUnit.DAY)
                val band = NudgeSchedule.bandOn(tomorrow, zone, facts.reminderMinute)
                stepsWithin(habit, tomorrow, band, band.first + facts.snoozeMs, facts.snoozeMs)
            }
            else -> emptyList()
        }
        return Ladder(firstRings, reRings)
    }

    /** Re-rings on [date] from [from] in [stepMs] steps, strictly inside [band]. */
    private fun stepsWithin(
        habit: LadderHabit,
        date: LocalDate,
        band: LongRange,
        from: Long,
        stepMs: Long,
    ): List<Slot> = generateSequence(from) { it + stepMs }
        .takeWhile { it in band }
        .map { Slot(habit, date, it, NudgeDay.Ring.AGAIN) }
        .toList()

    /** Up to [budget] re-rings, one per ladder per round; a partial round goes soonest-next-ring first. */
    private fun shareReRings(ladders: List<Ladder>, budget: Int): List<Slot> {
        val next = IntArray(ladders.size)
        val taken = mutableListOf<Slot>()
        var left = budget
        while (left > 0) {
            val open = ladders.indices.filter { next[it] < ladders[it].reRings.size }
            if (open.isEmpty()) break
            val round = if (open.size <= left) {
                open
            } else {
                open.sortedBy { ladders[it].reRings[next[it]].fireAtMs }.take(left)
            }
            round.forEach { taken += ladders[it].reRings[next[it]++] }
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
                val (title, body) = NudgeVoice.word(habit.uuid, date, pools.titles, pools.bodies, history, todays)
                history[title.key] = first.fireAtMs
                history[body.key] = first.fireAtMs
                daySlots.forEach {
                    worded[it] = PlannedRing(habit.habitId, date, it.fireAtMs, it.ring, voice, title.key, body.key)
                }
            }
        }
        return worded
    }

    /** Days a plan covers for [habitCount] habits within what the pending limit leaves them. */
    fun daysAhead(habitCount: Int): Int =
        if (habitCount <= 0) 0 else min(MAX_DAYS, (PENDING_LIMIT - RESERVED) / habitCount)

    /**
     * The reminders for [habits] from [nowMs] on, soonest first: at most [daysAhead] days of them, so
     * within the pending limit with [RESERVED] slots held back.
     *
     * @param lastShownAtMs the last reminder of any habit actually shown, from which the gap runs.
     * @param copy each voice's pools of wording keys.
     */
    fun plan(
        habits: List<PlanHabit>,
        nowMs: Long,
        zone: TimeZone,
        lastShownAtMs: Long?,
        copy: (Voice) -> VoiceKeys,
    ): List<PlannedNudge> {
        val today = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(zone).date
        val shown = habits.associate { it.habitId to it.shownWording.toMutableMap() }
        var lastFire = lastShownAtMs
        val planned = mutableListOf<PlannedNudge>()
        for (offset in 0 until daysAhead(habits.size)) {
            val day = today.plus(offset, DateTimeUnit.DAY)
            val candidates = habits
                .filter { offset > 0 || (!it.hasSessionToday && !it.shownToday) }
                .mapNotNull { habit ->
                    val band = NudgeSchedule.bandOn(day, zone, habit.reminderMinute)
                    val earliest = if (band.first > nowMs) band.first else nowMs + NudgeConfig.DUE_NOW_DELAY_MS
                    Triple(habit, band, earliest).takeIf { earliest in band }
                }
                .sortedBy { it.third }
            for ((habit, band, earliest) in candidates) {
                val fireAt = lastFire?.let { maxOf(earliest, it + NudgeConfig.MIN_GAP_MS) } ?: earliest
                if (fireAt !in band) continue
                lastFire = fireAt
                // A session today is the last one before any later day, since none is assumed after it.
                val lastSession = if (offset > 0 && habit.hasSessionToday) today else habit.lastSessionDayBeforeToday
                val voice = NudgeVoice.voiceFor(lastSession, day)
                val history = shown.getValue(habit.habitId)
                val (title, body) = word(habit.uuid, day, history, copy(voice))
                history[title] = fireAt
                history[body] = fireAt
                planned += PlannedNudge(habit.habitId, day, fireAt, voice, title, body)
            }
        }
        return planned
    }

    /** The least recently shown title and body in [pools], ties broken by the habit's seed for [day]. */
    private fun word(uuid: String, day: LocalDate, history: Map<String, Long>, pools: VoiceKeys): Pair<String, String> {
        val (title, body) = NudgeVoice.word(uuid, day, pools.titles, pools.bodies, history, todays = null)
        return title.key to body.key
    }
}
