package com.checkin.app.record

import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.local.DailyAggregate
import com.checkin.app.util.MILLIS_PER_HOUR
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.asTimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Why a session ended, and which control ended it. */
data class RecordClose(val reason: EndReason, val source: EndSource?) {
    companion object {
        /** How a close by [closedBy] is written: the inverse of [RecordDays.closedBy]. */
        fun of(closedBy: ClosedBy): RecordClose = when (closedBy) {
            ClosedBy.IN_APP -> RecordClose(EndReason.CHECKED_OUT, EndSource.IN_APP)
            ClosedBy.WIDGET -> RecordClose(EndReason.CHECKED_OUT, EndSource.WIDGET)
            ClosedBy.TIMER_NOTIFICATION -> RecordClose(EndReason.CHECKED_OUT, EndSource.TIMER_NOTIFICATION)
            ClosedBy.REMINDER_NOTIFICATION -> RecordClose(EndReason.CHECKED_OUT, EndSource.SESSION_REMINDER)
            ClosedBy.DAY_BOUNDARY -> RecordClose(EndReason.DAY_BOUNDARY, null)
            ClosedBy.HANDOVER -> RecordClose(EndReason.HANDOVER, null)
        }
    }
}

/**
 * The values derived from sessions (docs/app-data.md §6). Nothing here is stored: a session's day is
 * the local date of its start in its own zone, its midnight the start of the day after, and a day's
 * totals the sum of its closed sessions. Both apps read through here, so they derive the same day
 * for the same row.
 */
object RecordDays {

    /** A session's day: the local date of [startedAt] in [timeZone]. */
    fun dayOf(startedAt: Long, timeZone: String): LocalDate =
        Instant.fromEpochMilliseconds(startedAt).toLocalDateTime(RecordFormats.zoneOf(timeZone)).date

    fun dayOf(session: SessionRow): LocalDate = dayOf(session.startedAt, session.timeZone)

    /** A session's midnight, its day boundary: the start of the day after its day, in its zone. */
    fun midnightOf(startedAt: Long, timeZone: String): Long {
        val zone = RecordFormats.zoneOf(timeZone)
        val next = dayOf(startedAt, timeZone).plus(DatePeriod(days = 1))
        return next.atStartOfDayIn(zone).toEpochMilliseconds()
    }

    fun midnightOf(session: SessionRow): Long = midnightOf(session.startedAt, session.timeZone)

    /**
     * The `started_at` range that holds every session whose day falls in [from]..[to], whatever zone
     * it was checked in under: from [from]'s start at UTC+14 to the end of [to] at UTC−12. A read
     * through the `(habit_id, started_at)` index over this window, then filtered by [dayOf], replaces
     * the day queries a stored `date_key` once served.
     */
    fun window(from: LocalDate, to: LocalDate): LongRange {
        val start = from.atStartOfDayIn(EARLIEST_OFFSET.asTimeZone()).toEpochMilliseconds()
        val end = to.plus(DatePeriod(days = 1)).atStartOfDayIn(LATEST_OFFSET.asTimeZone())
            .toEpochMilliseconds()
        return start until end
    }

    /** [sessions] whose day is in [from]..[to]. */
    fun <T> onDays(sessions: List<T>, from: LocalDate, to: LocalDate, row: (T) -> SessionRow): List<T> =
        sessions.filter { dayOf(row(it)) in from..to }

    /** A closed session's duration: its end less its start, floored at zero. Nothing else is subtracted. */
    fun durationOf(session: SessionRow): Long? = session.endedAt?.let { (it - session.startedAt).coerceAtLeast(0L) }

    /**
     * Today's value for the CSV and Reports' close counts: the frozen `closed_by` spelling a close's
     * reason and source stand for. A check-out with no source (a legacy close) reads as in-app.
     */
    fun closedBy(meta: SessionMetaRow): ClosedBy? = when (meta.endReason) {
        null -> null
        EndReason.DAY_BOUNDARY -> ClosedBy.DAY_BOUNDARY
        EndReason.HANDOVER -> ClosedBy.HANDOVER
        EndReason.CHECKED_OUT -> when (meta.endSource) {
            EndSource.WIDGET -> ClosedBy.WIDGET
            EndSource.TIMER_NOTIFICATION -> ClosedBy.TIMER_NOTIFICATION
            EndSource.SESSION_REMINDER -> ClosedBy.REMINDER_NOTIFICATION
            EndSource.IN_APP, null -> ClosedBy.IN_APP
        }
    }

    /**
     * The day summaries of one habit's closed sessions, oldest day first: what a `GROUP BY date_key`
     * produced when the day was stored. Open sessions contribute nothing until they close.
     */
    fun aggregates(sessions: List<SessionWithMeta>): List<DailyAggregate> = sessions.filter { !it.session.isOpen }
        .groupBy { dayOf(it.session) }
        .entries
        .sortedBy { it.key }
        .map { (day, rows) ->
            val closes = rows.groupingBy { closedBy(it.meta) }.eachCount()
            DailyAggregate(
                dateKey = RecordFormats.day(day),
                totalDurationMs = rows.sumOf { durationOf(it.session) ?: 0L },
                sessionCount = rows.size,
                firstCheckIn = rows.minOf { it.session.startedAt },
                lastCheckOut = rows.mapNotNull { it.session.endedAt }.maxOrNull(),
                dayBoundaryCheckOuts = closes[ClosedBy.DAY_BOUNDARY] ?: 0,
                inAppCheckOuts = closes[ClosedBy.IN_APP] ?: 0,
                timerNotificationCheckOuts = closes[ClosedBy.TIMER_NOTIFICATION] ?: 0,
                reminderNotificationCheckOuts = closes[ClosedBy.REMINDER_NOTIFICATION] ?: 0,
                widgetCheckOuts = closes[ClosedBy.WIDGET] ?: 0,
                handoverCheckOuts = closes[ClosedBy.HANDOVER] ?: 0,
            )
        }

    /** The selection shown: the open session's habit, else the stored one if active, else the first active. */
    fun selectionShown(openHabitId: String?, storedId: String?, activeInSharedOrder: List<HabitRow>): String? = when {
        openHabitId != null -> openHabitId
        storedId != null && activeInSharedOrder.any { it.id == storedId } -> storedId
        else -> activeInSharedOrder.firstOrNull()?.id
    }

    private val EARLIEST_OFFSET = UtcOffset(hours = 14)
    private val LATEST_OFFSET = UtcOffset(hours = -12)

    /** The widest a zone's offset reaches either side of UTC, for [window]'s callers that need it in ms. */
    const val MAX_OFFSET_MS = 14 * MILLIS_PER_HOUR
}
