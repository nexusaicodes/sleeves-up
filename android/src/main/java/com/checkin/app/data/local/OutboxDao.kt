package com.checkin.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Sync's two tables in the record: `outbox`, the change sets waiting to be pushed, oldest first (ids
 * are UUIDv7, so they sort by when they were written); and `sync_position`, at most one row, whose
 * existence is what "sync is on" means.
 */
@Dao
interface OutboxDao {
    @Insert
    suspend fun insert(entry: OutboxEntity)

    @Query("SELECT * FROM outbox ORDER BY id ASC")
    suspend fun all(): List<OutboxEntity>

    @Query("SELECT COUNT(*) FROM outbox")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM outbox")
    fun countFlow(): Flow<Int>

    @Query("DELETE FROM outbox WHERE id IN (:ids)")
    suspend fun delete(ids: List<String>): Int

    @Query("DELETE FROM outbox")
    suspend fun clear()

    @Query("SELECT * FROM sync_position LIMIT 1")
    suspend fun position(): SyncPositionEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM sync_position)")
    fun isOnFlow(): Flow<Boolean>

    @Insert
    suspend fun insertPosition(position: SyncPositionEntity)

    @Query("UPDATE sync_position SET applied_seq = :appliedSeq")
    suspend fun setApplied(appliedSeq: Long): Int

    @Query("UPDATE sync_position SET applied_seq = :appliedSeq, anchor_seq = :anchorSeq, anchor_id = :anchorId")
    suspend fun setPosition(appliedSeq: Long, anchorSeq: Long, anchorId: String): Int

    @Query("DELETE FROM sync_position")
    suspend fun clearPosition()
}
