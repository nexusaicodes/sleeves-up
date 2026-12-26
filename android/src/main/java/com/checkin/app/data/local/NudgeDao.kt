package com.checkin.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * `nudges` and `nudge_events`: the habit reminders this account's devices have rung, and what each
 * ring met. Both tables only grow (triggers refuse an update) until the retention prune, which
 * deletes events, then nudges, past 60 days. An insert of a row already held is ignored: the first
 * copy wins.
 */
@Dao
interface NudgeDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNudge(nudge: NudgeEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEvent(event: NudgeEventEntity): Long

    @Query("SELECT * FROM nudges WHERE habit_id = :habitId AND day = :day ORDER BY step ASC")
    suspend fun nudgesOn(habitId: String, day: String): List<NudgeEntity>

    @Query("SELECT * FROM nudge_events WHERE habit_id = :habitId AND day = :day ORDER BY occurred_at ASC, id ASC")
    suspend fun eventsOn(habitId: String, day: String): List<NudgeEventEntity>

    @Query("SELECT * FROM nudge_events WHERE habit_id = :habitId AND day = :day ORDER BY occurred_at ASC, id ASC")
    fun eventsOnFlow(habitId: String, day: String): Flow<List<NudgeEventEntity>>

    /** Every device's shown rings of a habit since [sinceMs]: the wording rotation's history. */
    @Query(
        "SELECT * FROM nudge_events WHERE habit_id = :habitId AND kind = 'shown' AND occurred_at >= :sinceMs " +
            "ORDER BY occurred_at ASC, id ASC",
    )
    suspend fun shownSince(habitId: String, sinceMs: Long): List<NudgeEventEntity>

    @Query("SELECT * FROM nudges WHERE habit_id = :habitId AND day = :day AND step = :step LIMIT 1")
    suspend fun nudge(habitId: String, day: String, step: Int): NudgeEntity?

    @Query("SELECT * FROM nudges")
    suspend fun allNudges(): List<NudgeEntity>

    @Query("SELECT * FROM nudge_events")
    suspend fun allEvents(): List<NudgeEventEntity>

    @Query("SELECT id FROM nudge_events WHERE id IN (:ids)")
    suspend fun heldEventIds(ids: List<String>): List<String>

    @Query("DELETE FROM nudge_events WHERE occurred_at < :beforeMs")
    suspend fun pruneEvents(beforeMs: Long): Int

    /** Nudges past the window with no event left naming them. */
    @Query(
        "DELETE FROM nudges WHERE due_at < :beforeMs AND NOT EXISTS (SELECT 1 FROM nudge_events e " +
            "WHERE e.habit_id = nudges.habit_id AND e.day = nudges.day AND e.step = nudges.step)",
    )
    suspend fun pruneNudges(beforeMs: Long): Int

    /** A habit's reminder history, cleared before it takes an account habit's id at joining. */
    @Query("DELETE FROM nudge_events WHERE habit_id = :habitId")
    suspend fun deleteEventsOf(habitId: String): Int

    @Query("DELETE FROM nudges WHERE habit_id = :habitId")
    suspend fun deleteNudgesOf(habitId: String): Int
}
