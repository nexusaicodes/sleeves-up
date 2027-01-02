package com.checkin.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.checkin.app.record.EndReason
import com.checkin.app.record.EndSource
import kotlinx.coroutines.flow.Flow

/**
 * `sessions` with their `session_meta`. Reads come back as [SessionJoin]; no day is stored, so a
 * read of some days asks for an instant window wide enough for every zone's version of them
 * (`RecordDays.window`) and the repository keeps the sessions whose derived day falls inside.
 *
 * Inserts are plain: the database's triggers refuse a second open session, a delete, and a changed
 * start, so the code above keeps the rules and the database holds them under it.
 */
@Dao
@Suppress("TooManyFunctions")
interface CheckInSessionDao {

    @Insert
    suspend fun insertSession(session: SessionEntity)

    @Insert
    suspend fun insertMeta(meta: SessionMetaEntity)

    /** Closes [id] if still open; the row count says whether it was. */
    @Query("UPDATE sessions SET ended_at = :endedAt WHERE id = :id AND ended_at IS NULL")
    suspend fun closeIfOpen(id: String, endedAt: Long): Int

    /** Moves a session's end, open or closed: a merge's close or restamp. */
    @Query("UPDATE sessions SET ended_at = :endedAt WHERE id = :id")
    suspend fun setEnd(id: String, endedAt: Long): Int

    @Query(
        "UPDATE session_meta SET end_reason = :reason, end_source = :source, end_device_id = :deviceId " +
            "WHERE session_id = :id",
    )
    suspend fun setEndMeta(id: String, reason: EndReason?, source: EndSource?, deviceId: String?): Int

    @Transaction
    @Query("SELECT * FROM sessions WHERE ended_at IS NULL LIMIT 1")
    suspend fun open(): SessionJoin?

    @Transaction
    @Query("SELECT * FROM sessions WHERE ended_at IS NULL LIMIT 1")
    fun openFlow(): Flow<SessionJoin?>

    @Transaction
    @Query("SELECT * FROM sessions WHERE id = :id LIMIT 1")
    suspend fun byId(id: String): SessionJoin?

    @Transaction
    @Query("SELECT * FROM sessions WHERE id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<SessionJoin>

    /** Every session, in start order: a snapshot, the CSV, a setup's upload. */
    @Transaction
    @Query("SELECT * FROM sessions ORDER BY started_at ASC, id ASC")
    suspend fun all(): List<SessionJoin>

    @Transaction
    @Query(
        "SELECT * FROM sessions WHERE habit_id = :habitId AND started_at >= :fromMs AND started_at < :toMs " +
            "ORDER BY started_at ASC, id ASC",
    )
    fun inWindowFlow(habitId: String, fromMs: Long, toMs: Long): Flow<List<SessionJoin>>

    @Transaction
    @Query(
        "SELECT * FROM sessions WHERE habit_id = :habitId AND started_at >= :fromMs AND started_at < :toMs " +
            "ORDER BY started_at ASC, id ASC",
    )
    suspend fun inWindow(habitId: String, fromMs: Long, toMs: Long): List<SessionJoin>

    /** Every habit's sessions in the window, for the day boundary's sweep. */
    @Transaction
    @Query("SELECT * FROM sessions WHERE started_at >= :fromMs AND started_at < :toMs ORDER BY started_at ASC, id ASC")
    suspend fun allInWindow(fromMs: Long, toMs: Long): List<SessionJoin>

    @Query("SELECT * FROM sessions WHERE habit_id = :habitId ORDER BY started_at ASC, id ASC LIMIT 1")
    fun firstFlow(habitId: String): Flow<SessionEntity?>

    @Query("SELECT * FROM sessions WHERE habit_id = :habitId ORDER BY started_at ASC, id ASC LIMIT 1")
    suspend fun first(habitId: String): SessionEntity?

    /** The habit's latest sessions starting before [beforeMs], newest first. */
    @Query(
        "SELECT * FROM sessions WHERE habit_id = :habitId AND started_at < :beforeMs " +
            "ORDER BY started_at DESC, id DESC LIMIT :limit",
    )
    suspend fun latestBefore(habitId: String, beforeMs: Long, limit: Int): List<SessionEntity>

    /** Whether the user has ever checked out, of any habit: a close the user made. */
    @Query("SELECT EXISTS(SELECT 1 FROM session_meta WHERE end_reason = 'checked_out')")
    suspend fun hasUserCheckOut(): Boolean

    /** Ids of the habits that have any session: joining never matches one of them. */
    @Query("SELECT DISTINCT habit_id FROM sessions")
    suspend fun habitsWithSessions(): List<String>

    @Query("SELECT COUNT(*) FROM sessions")
    suspend fun count(): Int
}
