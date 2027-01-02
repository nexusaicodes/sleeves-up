package com.checkin.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * `habits`, in the order every device agrees on: creation, then id. A habit is never deleted (a
 * trigger refuses it); archiving is a change of `status`. Every write is a whole row, the unit the
 * merge compares.
 */
@Dao
interface HabitDao {
    @Insert
    suspend fun insert(habit: HabitEntity)

    @Update
    suspend fun update(habit: HabitEntity): Int

    /** A merged habit: inserted when new, replaced whole when held. */
    @Upsert
    suspend fun put(habit: HabitEntity)

    @Query("SELECT * FROM habits WHERE id = :id LIMIT 1")
    suspend fun byId(id: String): HabitEntity?

    @Query("SELECT * FROM habits ORDER BY created_at ASC, id ASC")
    suspend fun all(): List<HabitEntity>

    @Query("SELECT * FROM habits ORDER BY created_at ASC, id ASC")
    fun allFlow(): Flow<List<HabitEntity>>

    @Query("SELECT * FROM habits WHERE status = 'active' ORDER BY created_at ASC, id ASC")
    suspend fun active(): List<HabitEntity>

    @Query("SELECT * FROM habits WHERE status = 'active' ORDER BY created_at ASC, id ASC")
    fun activeFlow(): Flow<List<HabitEntity>>

    @Query("SELECT * FROM habits WHERE status = 'archived' ORDER BY created_at ASC, id ASC")
    fun archivedFlow(): Flow<List<HabitEntity>>

    /**
     * The one change of a habit's id (docs/app-data.md §9, Joining): an unused habit takes an account
     * habit's id. Only for a habit no session and no nudge names, so no foreign key is left dangling.
     */
    @Query("UPDATE habits SET id = :newId WHERE id = :oldId")
    suspend fun adopt(oldId: String, newId: String): Int
}
