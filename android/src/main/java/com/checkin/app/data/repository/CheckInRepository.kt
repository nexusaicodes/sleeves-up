package com.checkin.app.data.repository

import com.checkin.app.data.ConsistencyStats
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.CheckInSessionDao
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.local.DailyAggregate
import com.checkin.app.data.local.SessionEntity
import com.checkin.app.data.local.SessionJoin
import com.checkin.app.data.local.SessionMetaEntity
import com.checkin.app.data.local.byDateKey
import com.checkin.app.record.ChangeSet
import com.checkin.app.record.EndReason
import com.checkin.app.record.EndSource
import com.checkin.app.record.RecordDays
import com.checkin.app.record.SessionMetaRow
import com.checkin.app.record.SessionRow
import com.checkin.app.record.SessionWithMeta
import com.checkin.app.record.StartSource
import com.checkin.app.session.SessionRules
import com.checkin.app.session.SessionRules.OpenConflict
import com.checkin.app.time.SystemTimeSource
import com.checkin.app.time.TimeSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toKotlinLocalDate
import java.time.Instant
import java.time.LocalDate

/** What a check-in did. */
sealed interface CheckInResult {
    /** A new session, opened for the habit asked for. */
    data class Opened(val session: CheckInSession) : CheckInResult

    /** That habit already had the open session: two gated paths resolved together. */
    data class AlreadyOpen(val session: CheckInSession) : CheckInResult

    /** Another habit holds the one open session; nothing was written. */
    data class OtherHabitOpen(val session: CheckInSession) : CheckInResult

    /** Sync found a session open on another device; nothing was written. */
    data object OpenElsewhere : CheckInResult
}

/**
 * The one gateway to `sessions` and `session_meta`: every read and every local write of them goes
 * through here (a merge's writes are sync's). Each write is one transaction through [RecordWriter],
 * with one outbox entry while sync is on (docs/app-data.md §7).
 *
 * **No day is stored.** A session's day is its start in its own `time_zone`, so a read of some days
 * asks for the widened instant window (`RecordDays.window`) and keeps the sessions whose derived day
 * falls inside. Day keys in and out stay ISO `yyyy-MM-dd`.
 *
 * A close is named as today ([ClosedBy]) and written as `end_reason` and `end_source` ([closeOf]),
 * with this device as `end_device_id`, except a handover's, which no device made.
 */
@Suppress("TooManyFunctions")
class CheckInRepository(
    private val dao: CheckInSessionDao,
    private val writer: RecordWriter,
    private val deviceId: () -> String,
    private val newId: () -> String,
    private val timeSource: TimeSource = SystemTimeSource,
) {

    /** Holds [checkIn]'s read and insert together, so two writers cannot both find nothing open. */
    private val checkInLock = Mutex()

    /**
     * Opens a session of [habitId] unless one is open (the same habit's, or another's), in the zone
     * the device is in now, from [source]. [id] is minted by the caller when sync asked the lease for
     * it first.
     */
    suspend fun checkIn(
        habitId: String,
        source: StartSource = StartSource.IN_APP,
        id: String = newId(),
    ): CheckInResult = checkInLock.withLock {
        writer.write { changes ->
            val open = dao.open()?.let(CheckInSession::of)
            when (SessionRules.conflictFor(open?.habitId, habitId)) {
                OpenConflict.SAME_HABIT -> return@write CheckInResult.AlreadyOpen(checkNotNull(open))
                OpenConflict.OTHER_HABIT -> return@write CheckInResult.OtherHabitOpen(checkNotNull(open))
                OpenConflict.NONE -> Unit
            }
            val row = SessionWithMeta(
                SessionRow(id, habitId, timeSource.nowMillis(), null, timeSource.zone().id),
                SessionMetaRow.opened(id, source, deviceId()),
            )
            dao.insertSession(SessionEntity.of(row.session))
            dao.insertMeta(SessionMetaEntity.of(row.meta))
            changes.add(ChangeSet.of(listOf(row)))
            CheckInResult.Opened(CheckInSession(row))
        }
    }

    /** Every session of every habit, in start order. */
    suspend fun allSessions(): List<CheckInSession> = dao.all().map(CheckInSession::of)

    /**
     * Closes session [sessionId] at [atMillis] as [closedBy] says, if it is still open; null when it
     * is absent or already closed. A day boundary closes at the session's own midnight whatever
     * [atMillis] says; any other close at [atMillis], or the start if a changed clock reads earlier.
     */
    suspend fun checkOutAt(sessionId: String, atMillis: Long, closedBy: ClosedBy): CheckInSession? =
        dao.byId(sessionId)?.let { close(it, atMillis, closedBy) }

    /** [sessionId], if this device's check-out at [atMillis] is already its close; null for any other. */
    suspend fun closedHereAt(sessionId: String, atMillis: Long): CheckInSession? =
        dao.byId(sessionId)?.let(CheckInSession::of)
            ?.takeIf { it.stoppedAt == atMillis && it.row.meta.endDeviceId == deviceId() }

    /** Closes [session] now as [closedBy]; null if it closed since it was read. */
    suspend fun checkOut(session: CheckInSession, closedBy: ClosedBy): CheckInSession? =
        dao.byId(session.id)?.let { close(it, timeSource.nowMillis(), closedBy) }

    private suspend fun close(join: SessionJoin, atMillis: Long, closedBy: ClosedBy): CheckInSession? =
        writer.write { changes ->
            val session = join.row()
            if (!session.session.isOpen) return@write null
            val (reason, source) = closeOf(closedBy)
            val endedAt = if (reason == EndReason.DAY_BOUNDARY) {
                // Its midnight; an alarm that fired early closes when it fired, never past the midnight.
                atMillis.coerceIn(
                    session.session.startedAt,
                    RecordDays.midnightOf(session.session).coerceAtLeast(session.session.startedAt),
                )
            } else {
                atMillis.coerceAtLeast(session.session.startedAt)
            }
            if (dao.closeIfOpen(session.id, endedAt) == 0) return@write null
            val endDevice = if (reason == EndReason.HANDOVER) null else deviceId()
            dao.setEndMeta(session.id, reason, source, endDevice)
            val closed = SessionWithMeta(
                session.session.copy(endedAt = endedAt),
                session.meta.copy(endReason = reason, endSource = source, endDeviceId = endDevice),
            )
            changes.add(ChangeSet.of(listOf(closed)))
            CheckInSession(closed)
        }

    suspend fun getActiveSession(): CheckInSession? = dao.open()?.let(CheckInSession::of)

    fun activeSessionFlow(): Flow<CheckInSession?> = dao.openFlow().map {
        it?.let(CheckInSession::of)
    }.distinctUntilChanged()

    /** [habitId]'s closed sessions summed per derived day, for the days [startDate] to [endDate]. */
    fun dailyAggregatesFlow(habitId: String, startDate: String, endDate: String): Flow<List<DailyAggregate>> {
        val (from, to) = days(startDate, endDate) ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        val window = RecordDays.window(from, to)
        return dao.inWindowFlow(habitId, window.first, window.last + 1)
            .map { rows ->
                RecordDays.aggregates(RecordDays.onDays(rows.map(SessionJoin::row), from, to) { it.session })
            }
            .distinctUntilChanged()
    }

    suspend fun getDailySummaries(habitId: String, startDate: String, endDate: String): Map<String, DailyAggregate> {
        val (from, to) = days(startDate, endDate) ?: return emptyMap()
        return RecordDays.aggregates(sessionsIn(habitId, from, to).map { it.row }).byDateKey()
    }

    /**
     * The last day the record counts through: today while it holds a session, else yesterday; for a habit
     * archived at [archivedAt], the end of its counting (`ConsistencyStats.countedThroughArchived`).
     */
    fun countedThroughFlow(habitId: String, today: LocalDate, archivedAt: Long? = null): Flow<LocalDate> {
        val archivedOn = archivedAt?.let { archiveDay(it, today) }
        return dailyAggregatesFlow(habitId, (archivedOn ?: today).toString(), today.toString())
            .map { countedThrough(it.byDateKey(), today, archivedOn) }
            .distinctUntilChanged()
    }

    /** [countedThroughFlow], read once, for the CSV export. */
    suspend fun countedThrough(habitId: String, today: LocalDate, archivedAt: Long? = null): LocalDate {
        val archivedOn = archivedAt?.let { archiveDay(it, today) }
        val summaries = getDailySummaries(habitId, (archivedOn ?: today).toString(), today.toString())
        return countedThrough(summaries, today, archivedOn)
    }

    private fun countedThrough(
        summaries: Map<String, DailyAggregate>,
        today: LocalDate,
        archivedOn: LocalDate?,
    ): LocalDate = if (archivedOn == null) {
        ConsistencyStats.countedThrough(summaries, today.toKotlinLocalDate())
    } else {
        ConsistencyStats.countedThroughArchived(summaries, archivedOn.toKotlinLocalDate())
    }.toJavaLocalDate()

    /** [archivedAt]'s day here, and never after [today], which a changed clock could make it. */
    private fun archiveDay(archivedAt: Long, today: LocalDate): LocalDate =
        minOf(Instant.ofEpochMilli(archivedAt).atZone(timeSource.zone()).toLocalDate(), today)

    /** [habitId]'s sessions of the day [dateKey], open or closed, in start order. */
    fun sessionsForDateFlow(habitId: String, dateKey: String): Flow<List<CheckInSession>> {
        val (day, _) = days(dateKey, dateKey) ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        val window = RecordDays.window(day, day)
        return dao.inWindowFlow(habitId, window.first, window.last + 1)
            .map { rows -> RecordDays.onDays(rows.map(CheckInSession::of), day, day) { it.row.session } }
            .distinctUntilChanged()
    }

    /** The start instants of [habitId]'s sessions on the days given, for the rhythm chart. */
    fun sessionStartsFlow(habitId: String, startDate: String, endDate: String): Flow<List<Long>> {
        val (from, to) = days(startDate, endDate) ?: return kotlinx.coroutines.flow.flowOf(emptyList())
        val window = RecordDays.window(from, to)
        return dao.inWindowFlow(habitId, window.first, window.last + 1)
            .map { rows -> RecordDays.onDays(rows, from, to) { it.session.row() }.map { it.session.startedAt } }
            .distinctUntilChanged()
    }

    /** Every habit's sessions of [day]. */
    suspend fun sessionsOn(day: LocalDate): List<CheckInSession> {
        val date = day.toKotlinLocalDate()
        val window = RecordDays.window(date, date)
        return RecordDays.onDays(dao.allInWindow(window.first, window.last + 1).map(CheckInSession::of), date, date) {
            it.row.session
        }
    }

    /** The day of [habitId]'s first session, or null before it has one. */
    fun trackingStartFlow(habitId: String): Flow<LocalDate?> = dao.firstFlow(habitId).map {
        it?.let { s -> RecordDays.dayOf(s.row()).toJavaLocalDate() }
    }.distinctUntilChanged()

    suspend fun trackingStart(habitId: String): LocalDate? = dao.first(habitId)?.let {
        RecordDays.dayOf(it.row()).toJavaLocalDate()
    }

    /** The latest day before [today] holding a session of [habitId]. */
    suspend fun lastSessionDayBefore(habitId: String, today: LocalDate): LocalDate? {
        val date = today.toKotlinLocalDate()
        val before = RecordDays.window(date, date).last + 1
        return dao.latestBefore(habitId, before, RECENT_LIMIT)
            .map { RecordDays.dayOf(it.row()) }
            .filter { it < date }
            .maxOrNull()
            ?.toJavaLocalDate()
    }

    /** Whether the user has ever checked out, of any habit. Never displayed: it times a one-time page. */
    suspend fun hasUserCheckOut(): Boolean = dao.hasUserCheckOut()

    private suspend fun sessionsIn(habitId: String, from: kotlinx.datetime.LocalDate, to: kotlinx.datetime.LocalDate) =
        RecordDays.window(from, to).let { window ->
            RecordDays.onDays(dao.inWindow(habitId, window.first, window.last + 1).map(CheckInSession::of), from, to) {
                it.row.session
            }
        }

    private fun days(startDate: String, endDate: String) = runCatching {
        kotlinx.datetime.LocalDate.parse(startDate) to kotlinx.datetime.LocalDate.parse(endDate)
    }.getOrNull()

    companion object {
        /** Sessions read back to find the last day before today; more than any zone shift could reorder. */
        private const val RECENT_LIMIT = 16

        /** How today's close names map onto the record's `end_reason` and `end_source`. */
        fun closeOf(closedBy: ClosedBy): Pair<EndReason, EndSource?> = when (closedBy) {
            ClosedBy.IN_APP -> EndReason.CHECKED_OUT to EndSource.IN_APP
            ClosedBy.WIDGET -> EndReason.CHECKED_OUT to EndSource.WIDGET
            ClosedBy.TIMER_NOTIFICATION -> EndReason.CHECKED_OUT to EndSource.TIMER_NOTIFICATION
            ClosedBy.REMINDER_NOTIFICATION -> EndReason.CHECKED_OUT to EndSource.SESSION_REMINDER
            ClosedBy.DAY_BOUNDARY -> EndReason.DAY_BOUNDARY to null
            ClosedBy.HANDOVER -> EndReason.HANDOVER to null
        }
    }
}
