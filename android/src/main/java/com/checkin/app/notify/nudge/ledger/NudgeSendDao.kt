package com.checkin.app.notify.nudge.ledger

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction

/**
 * Seven statements, and every one of them drives behaviour. Nothing here exists to be read back
 * later by a person — see [NudgeSendLog].
 */
@Dao
interface NudgeSendDao {

    @Insert
    suspend fun insert(send: NudgeSend): Long

    /**
     * Every ring since [since], posted or refused, oldest first — the ladder's input: when each habit
     * last rang, whether one of its rings was refused, and the wording its first ring of the day
     * carried.
     *
     * Returned as the rows rather than as a summary, and unfiltered by habit, so one query answers
     * every habit from the same instant and none can disagree about where the day started; the split
     * by habit is done in Kotlin.
     */
    @Query("SELECT * FROM nudge_sends WHERE at >= :since ORDER BY at ASC, id ASC")
    suspend fun attemptsSince(since: Long): List<NudgeSend>

    /**
     * [habitUuid]'s posts since [since], for rotating its wording. Refused attempts are left out:
     * a wording nobody was shown has not been used.
     */
    @Query("SELECT * FROM nudge_sends WHERE habit_uuid = :habitUuid AND at >= :since AND posted = 1")
    suspend fun shownSince(habitUuid: String, since: Long): List<NudgeSend>

    @Query("DELETE FROM nudge_sends WHERE at < :before")
    suspend fun deleteOlderThan(before: Long)

    @Insert
    suspend fun insertResponse(response: NudgeResponseRecord): Long

    /** Every habit's responses since [since], oldest first; the ladder reads today's. */
    @Query("SELECT * FROM nudge_responses WHERE at >= :since ORDER BY at ASC, id ASC")
    suspend fun responsesSince(since: Long): List<NudgeResponseRecord>

    @Query("DELETE FROM nudge_responses WHERE at < :before")
    suspend fun deleteResponsesOlderThan(before: Long)

    /** Drops rings older than [sendsBefore] and responses older than [responsesBefore], together. */
    @Transaction
    suspend fun prune(sendsBefore: Long, responsesBefore: Long) {
        deleteOlderThan(sendsBefore)
        deleteResponsesOlderThan(responsesBefore)
    }
}
