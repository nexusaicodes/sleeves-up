package com.checkin.app.testing

import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.CheckInSessionDao
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.local.SessionEntity
import com.checkin.app.data.local.SessionJoin
import com.checkin.app.data.local.SessionMetaEntity
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.record.EndReason
import com.checkin.app.record.EndSource
import com.checkin.app.record.SessionMetaRow
import com.checkin.app.record.StartSource
import com.checkin.app.util.MILLIS_PER_HOUR
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * In-memory, reactive sessions and `session_meta`, so ViewModel flows emit on mutation. Each query is
 * scoped exactly as its SQL is — by habit and `started_at` window, the open-session reads across all
 * habits — so a leak test against this fake is a test of the scoping the SQL states.
 */
class FakeCheckInSessionDao : CheckInSessionDao {
    private val store = MutableStateFlow<List<SessionJoin>>(emptyList())
    val sessions: List<CheckInSession> get() = ordered(store.value).map(CheckInSession::of)
    private var nextId = 1

    /**
     * An open session on [dateKey] — a check-in that was never checked out — in UTC, the zone
     * every fake clock runs in. [startedAt] is an offset into that day unless it already falls on it.
     *
     * It is how a test says "tracking began on this day": deliberately open, so it moves the start
     * of tracking without adding to any day's total.
     */
    fun seedOpen(dateKey: String, startedAt: Long = 0L, habitId: String = SEED_HABIT_ID): CheckInSession =
        seed(dateKey, startedAt, null, null, habitId)

    fun seedCompleted(
        dateKey: String,
        startedAt: Long,
        durationMs: Long,
        closedBy: ClosedBy = ClosedBy.IN_APP,
        habitId: String = SEED_HABIT_ID,
    ): CheckInSession = seed(dateKey, startedAt, durationMs, closedBy, habitId)

    private fun seed(
        dateKey: String,
        startedAt: Long,
        durationMs: Long?,
        closedBy: ClosedBy?,
        habitId: String,
    ): CheckInSession {
        val start = onDay(dateKey, startedAt)
        val id = "seeded-${nextId++}"
        val close = closedBy?.let(CheckInRepository::closeOf)
        val join = SessionJoin(
            SessionEntity(id, habitId, start, durationMs?.let { start + it }, "UTC"),
            SessionMetaEntity.of(
                SessionMetaRow(
                    sessionId = id,
                    startSource = StartSource.IN_APP,
                    startDeviceId = TEST_DEVICE_ID,
                    endReason = close?.first,
                    endSource = close?.second,
                    endDeviceId = TEST_DEVICE_ID.takeIf { close != null && close.first != EndReason.HANDOVER },
                ),
            ),
        )
        store.value = store.value + join
        return CheckInSession.of(join)
    }

    /** The open session as the app reads it, for assertions. */
    fun active(): CheckInSession? = store.value.firstOrNull { it.session.endedAt == null }?.let(CheckInSession::of)

    /** [id]'s session as the app reads it, for assertions. */
    fun session(id: String): CheckInSession? = store.value.firstOrNull { it.session.id == id }?.let(CheckInSession::of)

    override suspend fun insertSession(session: SessionEntity) {
        check(store.value.none { it.session.id == session.id }) { "UNIQUE constraint failed: sessions.id" }
        store.value = store.value + SessionJoin(session, null)
    }

    override suspend fun insertMeta(meta: SessionMetaEntity) {
        store.value = store.value.map { if (it.session.id == meta.sessionId) it.copy(meta = meta) else it }
    }

    override suspend fun closeIfOpen(id: String, endedAt: Long): Int = edit(id, { it.session.endedAt == null }) {
        it.copy(session = it.session.copy(endedAt = endedAt))
    }

    override suspend fun setEnd(id: String, endedAt: Long): Int = edit(id, { true }) {
        it.copy(session = it.session.copy(endedAt = endedAt))
    }

    override suspend fun setEndMeta(id: String, reason: EndReason?, source: EndSource?, deviceId: String?): Int =
        edit(id, { it.meta != null }) {
            it.copy(meta = it.meta?.copy(endReason = reason, endSource = source, endDeviceId = deviceId))
        }

    override suspend fun open(): SessionJoin? = store.value.firstOrNull { it.session.endedAt == null }

    override fun openFlow(): Flow<SessionJoin?> = store.map { list -> list.firstOrNull { it.session.endedAt == null } }

    override suspend fun byId(id: String): SessionJoin? = store.value.firstOrNull { it.session.id == id }

    override suspend fun byIds(ids: List<String>): List<SessionJoin> = store.value.filter { it.session.id in ids }

    override suspend fun all(): List<SessionJoin> = ordered(store.value)

    override fun inWindowFlow(habitId: String, fromMs: Long, toMs: Long): Flow<List<SessionJoin>> =
        store.map { window(it, habitId, fromMs, toMs) }

    override suspend fun inWindow(habitId: String, fromMs: Long, toMs: Long): List<SessionJoin> =
        window(store.value, habitId, fromMs, toMs)

    override suspend fun allInWindow(fromMs: Long, toMs: Long): List<SessionJoin> =
        ordered(store.value).filter { it.session.startedAt in fromMs until toMs }

    override fun firstFlow(habitId: String): Flow<SessionEntity?> = store.map { first(it, habitId) }

    override suspend fun first(habitId: String): SessionEntity? = first(store.value, habitId)

    override suspend fun latestBefore(habitId: String, beforeMs: Long, limit: Int): List<SessionEntity> =
        ordered(store.value).reversed()
            .filter { it.session.habitId == habitId && it.session.startedAt < beforeMs }
            .take(limit)
            .map { it.session }

    override suspend fun hasUserCheckOut(): Boolean = store.value.any { it.meta?.endReason == EndReason.CHECKED_OUT }

    override suspend fun habitsWithSessions(): List<String> = store.value.map { it.session.habitId }.distinct()

    override suspend fun count(): Int = store.value.size

    private fun edit(id: String, where: (SessionJoin) -> Boolean, change: (SessionJoin) -> SessionJoin): Int {
        val target = store.value.firstOrNull { it.session.id == id && where(it) } ?: return 0
        store.value = store.value.map { if (it === target) change(it) else it }
        return 1
    }

    private fun window(list: List<SessionJoin>, habitId: String, fromMs: Long, toMs: Long) =
        ordered(list).filter { it.session.habitId == habitId && it.session.startedAt in fromMs until toMs }

    private fun first(list: List<SessionJoin>, habitId: String) =
        ordered(list).firstOrNull { it.session.habitId == habitId }?.session

    private fun ordered(list: List<SessionJoin>) = list.sortedWith(
        compareBy({
            it.session.startedAt
        }, { it.session.id }),
    )

    private fun onDay(dateKey: String, startedAt: Long): Long {
        val midnight = LocalDate.parse(dateKey).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        return if (startedAt in midnight until midnight + DAY_MS) startedAt else midnight + startedAt.mod(DAY_MS)
    }
}

private const val DAY_MS = 24L * MILLIS_PER_HOUR
