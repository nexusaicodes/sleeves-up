package com.checkin.app.notify.nudge

import com.checkin.app.util.MILLIS_PER_MINUTE
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** One active habit's reminder minute, keyed by its permanent uuid, since the minute is not on the habit row. */
data class ReminderSlot(val habitUuid: String, val minute: Int)

/**
 * When a habit's reminder may ring, the pure maths for finding the next instant, and the rule that
 * no two active habits share a minute.
 *
 * This is the single source of truth for "when is a habit's band", read by [NudgeDay] to decide
 * where a habit's day stands and by [NudgeEligibility] to work out when the alarm should next fire.
 * Two copies of these times is how the alarm and the rule would come to disagree — the alarm firing
 * at an instant the rule then declines to act on, which is silence with nothing to point at.
 *
 * A reminder time is a **minute of the day** (0–1439, local), so 10:15 is 615. Every function takes
 * the habit's chosen minute as a parameter rather than reading it, so this stays pure, like
 * [com.checkin.app.session.SessionSchedule]: `kotlinx-datetime` only, no clock, no `Context`, and the
 * zone threaded through explicitly. The stored value lives in the Android app's `ReminderSettings`,
 * which is also where it is clamped: the band functions take the minute as already valid. The
 * same-minute functions ([clashFor], [freeMinute], [clashMoves]) clamp what they compare themselves,
 * since their slots are other habits' stored minutes.
 */
object NudgeSchedule {

    private const val MINUTES_PER_HOUR = 60
    private const val HOURS_PER_DAY = 24

    /** A habit's reminder time before one has been chosen for it: 10:00. */
    const val DEFAULT_MINUTE = 10 * MINUTES_PER_HOUR

    private const val EARLIEST_HOUR = 5

    /**
     * How much of the day a band must keep before midnight: an hour of inexact slip on the first
     * ring, since an allow-while-idle alarm may land up to an hour after its trigger, plus one more
     * ring at the longest snooze length. A band narrower than the two together could close before the
     * ladder has rung twice, and after midnight the question is about a day that has already ended.
     */
    private const val MIN_BAND_HOURS = 3
    private const val LATEST_HOUR = HOURS_PER_DAY - MIN_BAND_HOURS

    /** The minutes of the day a user may choose for a habit: 05:00 to 21:00, both included. */
    val minuteRange: IntRange = EARLIEST_HOUR * MINUTES_PER_HOUR..LATEST_HOUR * MINUTES_PER_HOUR

    fun clampMinute(minute: Int): Int = minute.coerceIn(minuteRange)

    /**
     * The next band opening strictly after [fromMs] — today's if it is still ahead, otherwise
     * tomorrow's.
     *
     * It is [fallbackAfter]'s answer outside an open band, used only when the state
     * [NudgeEligibility.nextRingAt] needs cannot be read: it knows nothing of what has rung, so it
     * aims at a first ring only. Strictly after, so it can never re-arm the instant that just fired
     * and spin. It reads the instants off [bandOn], so the fallback and the rules cannot disagree
     * about where a band opens.
     */
    fun nextBandAfter(fromMs: Long, zone: TimeZone, reminderMinute: Int): Long {
        val today = Instant.fromEpochMilliseconds(fromMs).toLocalDateTime(zone).date
        return bandOn(today, zone, reminderMinute).first.takeIf { it > fromMs }
            ?: bandOn(today.plus(1, DateTimeUnit.DAY), zone, reminderMinute).first
    }

    /**
     * Where the fallback arm aims when no habit's day can be read: while [earliestMinute]'s band is
     * open, one shortest snooze length after [fromMs], since some ladder may be ringing and its next
     * ring is never further off than that; otherwise [nextBandAfter]. Waking early costs one pass,
     * which re-arms from the real state if it can read it; waking at tomorrow's band would silence
     * every ladder for the rest of today.
     */
    fun fallbackAfter(fromMs: Long, zone: TimeZone, earliestMinute: Int): Long {
        val today = Instant.fromEpochMilliseconds(fromMs).toLocalDateTime(zone).date
        return if (fromMs in bandOn(today, zone, earliestMinute)) {
            fromMs + NudgeConfig.SNOOZE_MINUTES.first() * MILLIS_PER_MINUTE
        } else {
            nextBandAfter(fromMs, zone, earliestMinute)
        }
    }

    /**
     * The instants a habit's band covers on [date]: from its minute up to midnight. The time before
     * the minute is outside, which is what keeps a reminder out of the small hours without a separate
     * quiet-hours mechanism.
     *
     * One band running to midnight rather than a threshold asked at one moment, because the trigger
     * is inexact: a delivery that slips still lands inside it. Copy names the time only as "around"
     * it for the same reason.
     *
     * It goes through the calendar (a `LocalDateTime` resolved in [zone]) rather than adding minutes
     * to an epoch, so a DST day still opens the band at its stated local time, and a day whose
     * midnight is skipped ends at the first instant after it.
     */
    fun bandOn(date: LocalDate, zone: TimeZone, reminderMinute: Int): LongRange =
        LocalDateTime(date, LocalTime(reminderMinute / MINUTES_PER_HOUR, reminderMinute % MINUTES_PER_HOUR))
            .toInstant(zone).toEpochMilliseconds() until
            date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()

    /** How far apart [freeMinute]'s candidates step, from the preferred minute's own offset. */
    const val FREE_STEP_MINUTES = 15

    /**
     * The first of [slots], in caller order, holding [minute] — both clamped — other than the habit
     * [forUuid] itself; null when the minute is free. Exact minutes only: 10:00 and 10:01 do not
     * clash. [slots] are the **active** habits; a new habit passes a null [forUuid] and clashes with
     * any holder.
     */
    fun clashFor(minute: Int, slots: List<ReminderSlot>, forUuid: String?): ReminderSlot? {
        val wanted = clampMinute(minute)
        return slots.firstOrNull { it.habitUuid != forUuid && clampMinute(it.minute) == wanted }
    }

    /**
     * The nearest minute to [preferred] that none of [slots] other than [forUuid] holds. Candidates run
     * outward from the clamped minute in [FREE_STEP_MINUTES] steps — the minute itself, a step later,
     * a step earlier, two steps later, and so on, later first on a tie — keeping only those inside
     * [minuteRange], so a clash at either end steps inward rather than wrapping to the other end of
     * the day. If every step is held, the same outward search one minute at a time; then the minute
     * itself, which only a range with every minute held could reach.
     */
    fun freeMinute(preferred: Int, slots: List<ReminderSlot>, forUuid: String? = null): Int =
        freeMinuteAmong(preferred, slots.filter { it.habitUuid != forUuid }.map { clampMinute(it.minute) }.toSet())

    /**
     * The moves that leave no two of [slots] on one minute. [slots] are the active habits in creation
     * order, so the oldest holder of a shared minute keeps it and each later one on that minute moves
     * to [freeMinute] of it — avoiding every minute already settled and every minute a habit not yet
     * reached still holds. A move therefore never lands on a minute another habit holds alone, and a
     * habit holding its minute alone never moves. Returns only the moved slots, carrying their new
     * minutes; run on its own result it moves nothing.
     */
    fun clashMoves(slots: List<ReminderSlot>): List<ReminderSlot> {
        val settled = mutableSetOf<Int>()
        val moves = mutableListOf<ReminderSlot>()
        slots.forEachIndexed { index, slot ->
            val minute = clampMinute(slot.minute)
            if (minute in settled) {
                val held = settled + slots.drop(index + 1).map { clampMinute(it.minute) }
                val moved = freeMinuteAmong(minute, held)
                settled += moved
                moves += slot.copy(minute = moved)
            } else {
                settled += minute
            }
        }
        return moves
    }

    private fun freeMinuteAmong(preferred: Int, held: Set<Int>): Int {
        val start = clampMinute(preferred)
        return outward(start, FREE_STEP_MINUTES).firstOrNull { it !in held }
            ?: outward(start, 1).firstOrNull { it !in held }
            ?: start
    }

    /** [start], then [step] later, [step] earlier, twice that later and so on, inside [minuteRange] only. */
    private fun outward(start: Int, step: Int): Sequence<Int> = sequence {
        yield(start)
        var distance = step
        while (start + distance in minuteRange || start - distance in minuteRange) {
            if (start + distance in minuteRange) yield(start + distance)
            if (start - distance in minuteRange) yield(start - distance)
            distance += step
        }
    }
}
