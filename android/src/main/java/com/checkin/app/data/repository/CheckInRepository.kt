package com.checkin.app.data.repository

import com.checkin.app.data.ConsistencyStats
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.CheckInSessionDao
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.local.DailyAggregate
import com.checkin.app.data.local.byDateKey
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
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * What [CheckInRepository.checkIn] did. Sealed rather than "the open row", because there is one open
 * session across all habits and a check-in to one habit must never hand back another's row as
 * though it were its own: the caller would start a timer and arm alarms for the wrong record.
 */
sealed interface CheckInResult {
    /** A new session, opened for the habit asked for. */
    data class Opened(val session: CheckInSession) : CheckInResult

    /** That habit already had the open session — two gated paths resolved together. */
    data class AlreadyOpen(val session: CheckInSession) : CheckInResult

    /** Another habit holds the one open session; nothing was written. */
    data class OtherHabitOpen(val session: CheckInSession) : CheckInResult

    /** Sync found a session open on another device; nothing was written. */
    data object OpenElsewhere : CheckInResult
}

// The one gateway to `sessions`: every read and every write of the record goes through here.
@Suppress("TooManyFunctions")
class CheckInRepository(private val dao: CheckInSessionDao, private val timeSource: TimeSource = SystemTimeSource) {

    private val dateFormatter = DateTimeFormatter.ISO_LOCAL_DATE // "yyyy-MM-dd"

    /** Holds [checkIn]'s read and insert together, so two writers cannot both find nothing open. */
    private val checkInLock = Mutex()

    /**
     * Opens a session for [habitId], unless one is already open — for it or for any other habit.
     * Every gated check-in reaches this through `SessionActions.open`: the Check-In screen, and the
     * root gate after a nudge tap, a widget tap or the widget's habit picker. Any of them can resolve
     * while another's gate is still on screen, and each runs as its own coroutine on the application
     * scope, so the one-open-session invariant is enforced here rather than at each call site, under
     * [checkInLock] (`AppContainer` builds one repository). A second open row would never be closed
     * (`getActiveSession()` returns one) and its hours would never reach `duration`. The switcher
     * locks while a session runs, so [CheckInResult.OtherHabitOpen] is the backstop for that lock
     * rather than an expected outcome.
     *
     * **Writing the row is half of a check-in; the caller owns the other half.** This does not start
     * the foreground service and does not arm either session alarm — whoever writes the row arms it,
     * because a service start can be refused (a restricted standby bucket, an OEM declining a
     * `specialUse` foreground start) while a row write cannot, so arming behind the start would let
     * a refusal silently produce a session with no day-boundary close. `SessionActions.open` does
     * both; a new writer goes through it rather than calling this directly.
     */
    suspend fun checkIn(habitId: Long, uuid: String = UUID.randomUUID().toString()): CheckInResult =
        checkInLock.withLock {
            val open = dao.getActiveSession()
            when (SessionRules.conflictFor(open?.habitId, habitId)) {
                OpenConflict.SAME_HABIT -> return@withLock CheckInResult.AlreadyOpen(checkNotNull(open))
                OpenConflict.OTHER_HABIT -> return@withLock CheckInResult.OtherHabitOpen(checkNotNull(open))
                OpenConflict.NONE -> Unit
            }
            val session = CheckInSession(
                startedAt = timeSource.nowMillis(),
                dateKey = timeSource.today().format(dateFormatter),
                habitId = habitId,
                uuid = uuid,
            )
            CheckInResult.Opened(session.copy(id = dao.insertSession(session)))
        }

    /** Every session of every habit, for sync. */
    suspend fun allSessions(): List<CheckInSession> = dao.allSessions()

    /**
     * Writes a session another device recorded, as a synced record holds it. Refused (null) when its
     * uuid is already here, or when it is open and a session is already open here: the one-open
     * rule holds for synced rows too, under [checkInLock]. The caller arms an open one, as with
     * [checkIn] (`SessionLifecycle.adoptSynced`).
     */
    suspend fun insertSynced(session: CheckInSession): CheckInSession? = checkInLock.withLock {
        if (dao.byUuid(session.uuid) != null) return@withLock null
        if (session.stoppedAt == null && dao.getActiveSession() != null) return@withLock null
        session.copy(id = dao.insertSession(session))
    }

    /** Closes the session [uuid] at [atMillis] as a synced record says; null when it is absent or closed. */
    suspend fun closeSynced(uuid: String, atMillis: Long, closedBy: ClosedBy): CheckInSession? =
        dao.byUuid(uuid)?.let { close(it, atMillis, closedBy) }

    /** Moves the closed session [uuid]'s close to [atMillis] and [closedBy]; false when it is absent or open. */
    suspend fun restampClose(uuid: String, atMillis: Long, closedBy: ClosedBy): Boolean {
        val session = dao.byUuid(uuid) ?: return false
        val duration = SessionRules.durationMs(session.startedAt, atMillis)
        return dao.restampClose(session.id, atMillis, duration, closedBy) > 0
    }

    /**
     * Closes [sessionId] stamped at [atMillis] rather than now, returning the closed row, or null
     * when there was none to close.
     *
     * The day-boundary alarm needs the explicit instant: it is inexact and may land hours late, so
     * the instant it fires is not the instant the session ended. Duration is floored at zero — a
     * stop before the start means a changed system clock or a corrupt row, and a negative duration
     * would poison every total that sums it.
     *
     * [closedBy] records *what* ended the session — which surface the user checked out from, or the
     * midnight alarm. It changes nothing about the row's duration or its immutability; the CSV
     * export is the only thing that ever reads it, and nothing displays it.
     *
     * It has **no default**, deliberately: a new check-out path must state which of the endings
     * it is, or it does not compile — a default would let one silently claim to be another.
     *
     * The closed row comes back so a caller that wants to report what was recorded reads the stored
     * figure rather than recomputing it: a second subtraction at the call site would be a second
     * copy of the flooring rule, free to disagree with the row it describes.
     *
     * **Only an open row is closed**; null otherwise. `CheckInSessionDao.closeIfOpen` holds the
     * guard, so the late day boundary and a Check Out tap cannot restamp each other's close.
     *
     * The row keeps its check-in `date_key` even when it ends the next day (`CheckInRepositoryTest`).
     */
    suspend fun checkOutAt(sessionId: Long, atMillis: Long, closedBy: ClosedBy): CheckInSession? =
        dao.getSessionById(sessionId)?.let { close(it, atMillis, closedBy) }

    /**
     * Closes [session], read as the open one when the check-out began, at now — the counterpart of
     * [checkIn], and every gated check-out's write (through `SessionLifecycle.close`). Returns the
     * closed row, or null when it closed since: a sync round during the gate may have closed it and
     * adopted another device's session, which this check-out must not touch.
     */
    suspend fun checkOut(session: CheckInSession, closedBy: ClosedBy): CheckInSession? =
        close(session, timeSource.nowMillis(), closedBy)

    /** The write behind every check-out, on [session] as already read; null if it closed since. */
    private suspend fun close(session: CheckInSession, atMillis: Long, closedBy: ClosedBy): CheckInSession? {
        val duration = SessionRules.durationMs(session.startedAt, atMillis)
        val written = dao.closeIfOpen(session.id, atMillis, duration, closedBy)
        return session.copy(stoppedAt = atMillis, duration = duration, closedBy = closedBy).takeIf { written > 0 }
    }

    suspend fun getActiveSession(): CheckInSession? = dao.getActiveSession()

    fun activeSessionFlow(): Flow<CheckInSession?> = dao.getActiveSessionFlow()

    fun dailyAggregatesFlow(habitId: Long, startDate: String, endDate: String): Flow<List<DailyAggregate>> =
        dao.getDailyAggregatesFlow(habitId, startDate, endDate)

    suspend fun getDailySummaries(habitId: Long, startDate: String, endDate: String): Map<String, DailyAggregate> =
        dao.getDailyAggregates(habitId, startDate, endDate).byDateKey()

    /**
     * Where [habitId]'s windows end on [today] ([ConsistencyStats.countedThrough]), off a one-day
     * query. Deduplicated: Room re-emits on every `sessions` write, and screens rebuild off this.
     */
    fun countedThroughFlow(habitId: Long, today: LocalDate): Flow<LocalDate> {
        val todayKey = today.format(dateFormatter)
        return dailyAggregatesFlow(habitId, todayKey, todayKey)
            .map { ConsistencyStats.countedThrough(it.byDateKey(), today.toKotlinLocalDate()).toJavaLocalDate() }
            .distinctUntilChanged()
    }

    /** [countedThroughFlow], read once, for the CSV export. */
    suspend fun countedThrough(habitId: Long, today: LocalDate): LocalDate {
        val todayKey = today.format(dateFormatter)
        val summaries = getDailySummaries(habitId, todayKey, todayKey)
        return ConsistencyStats.countedThrough(summaries, today.toKotlinLocalDate()).toJavaLocalDate()
    }

    fun sessionsForDateFlow(habitId: Long, dateKey: String): Flow<List<CheckInSession>> =
        dao.getSessionsByDateFlow(habitId, dateKey)

    /**
     * Start instants of the completed sessions in the range, for the start-time split. Scoped
     * identically to [dailyAggregatesFlow], so the two never describe different sets of sessions.
     */
    fun sessionStartsFlow(habitId: Long, startDate: String, endDate: String): Flow<List<Long>> =
        dao.getSessionStartsFlow(habitId, startDate, endDate)

    /**
     * Every habit's rows for [day]. Never displayed: it schedules habit reminders (which habits are
     * done, the Hold and its resume anchor). The only record read spanning habits apart from the
     * open-session read.
     */
    suspend fun sessionsOn(day: LocalDate): List<CheckInSession> = dao.getSessionsOnDay(day.format(dateFormatter))

    /**
     * The day [habitId]'s tracking began — the day of its first session — or null when it has none.
     *
     * Derived rather than stored, and it must stay that way. Storing it is a second copy of a fact
     * the table already holds, and the two can disagree: a restore that brings the copy back
     * without the rows it indexes reads every day since as a day the user did not show up for, on
     * the one screen they check their consistency in. Read off the sessions it describes, that
     * disagreement is unrepresentable.
     *
     * Open sessions count: a first check-in still running is already the day tracking began.
     *
     * `distinctUntilChanged` is load-bearing, not tidiness. Room re-runs the query on any write to
     * `sessions` and emits whether or not the value moved, and both History and Reports
     * `flatMapLatest` their whole aggregate pipeline off this flow — so without it every check-in and
     * check-out tears that pipeline down and re-subscribes it to arrive at the same start it already
     * had. The value only ever changes on the habit's very first session.
     */
    fun trackingStartFlow(habitId: Long): Flow<LocalDate?> =
        dao.getFirstDateKeyFlow(habitId).map(::parseDateKey).distinctUntilChanged()

    suspend fun trackingStart(habitId: Long): LocalDate? = parseDateKey(dao.getFirstDateKey(habitId))

    /**
     * The last day before [today] holding a session of [habitId]'s, or null if none does. Never
     * displayed: it picks the tone of a reminder's copy (see `NudgeVoice`).
     */
    suspend fun lastSessionDayBefore(habitId: Long, today: LocalDate): LocalDate? =
        parseDateKey(dao.getLastDateKeyBefore(habitId, today.format(dateFormatter)))

    /** Whether the user has ever checked out, of any habit. Never displayed: it times a one-time page. */
    suspend fun hasUserCheckOut(): Boolean = dao.hasUserCheckOut()

    /** Null rather than a throw on a malformed key, matching how the formatters treat one. */
    private fun parseDateKey(dateKey: String?): LocalDate? =
        dateKey?.let { runCatching { LocalDate.parse(it, dateFormatter) }.getOrNull() }
}
