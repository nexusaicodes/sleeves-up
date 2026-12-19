package com.checkin.app.sync

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert

/**
 * `sync.db`: what this device knows about the shared record beyond its own `_app`, kept apart so
 * sync never puts the record at migration risk.
 *
 * - [SyncedSession] and [SyncedHabit] are the record as the server last held it for this device:
 *   every session's zone and the devices that checked it in and closed it, and every habit's last
 *   edit. A local row that differs from its copy here changed on this device since.
 * - [SyncMeta] holds this install's device id, the pull cursor, the setup flow's progress and the
 *   Keystore-wrapped secrets ([SyncSecrets]).
 *
 * Off every backup and device transfer (`data_extraction_rules.xml`): its device id names this
 * install alone, and its wrapped secrets open only under this install's Keystore key.
 */
@Database(
    entities = [SyncedSession::class, SyncedHabit::class, SyncMeta::class],
    version = SyncDatabase.VERSION,
)
abstract class SyncDatabase : RoomDatabase() {
    abstract fun syncDao(): SyncDao

    companion object {
        private const val DB_NAME = "sync.db"

        internal const val VERSION = 1

        @Volatile
        private var cached: SyncDatabase? = null

        /** The re-check inside the lock keeps one instance per process, as `AppDatabase.getDatabase` explains. */
        fun getDatabase(context: Context): SyncDatabase = cached ?: synchronized(this) {
            cached ?: Room.databaseBuilder(context.applicationContext, SyncDatabase::class.java, DB_NAME)
                .build()
                .also { cached = it }
        }
    }
}

@Entity(tableName = "synced_sessions")
data class SyncedSession(
    @PrimaryKey val uuid: String,
    @ColumnInfo(name = "habit_uuid") val habitUuid: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "date_key") val dateKey: String,
    val zone: String,
    @ColumnInfo(name = "started_on") val startedOn: String,
    @ColumnInfo(name = "stopped_at") val stoppedAt: Long?,
    @ColumnInfo(name = "closed_by") val closedBy: String?,
    @ColumnInfo(name = "closed_on") val closedOn: String?,
) {
    fun toSync() = SyncSession(uuid, habitUuid, startedAt, dateKey, zone, startedOn, stoppedAt, closedBy, closedOn)

    companion object {
        fun of(s: SyncSession) = SyncedSession(
            s.uuid, s.habitUuid, s.startedAt, s.dateKey, s.zone, s.startedOn, s.stoppedAt, s.closedBy, s.closedOn,
        )
    }
}

@Entity(tableName = "synced_habits")
data class SyncedHabit(
    @PrimaryKey val uuid: String,
    val name: String?,
    val archived: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "reminder_minute") val reminderMinute: Int,
    @ColumnInfo(name = "snooze_minutes") val snoozeMinutes: Int,
    @ColumnInfo(name = "edited_at") val editedAt: Long,
    @ColumnInfo(name = "edited_by") val editedBy: String,
) {
    fun toSync() = SyncHabit(uuid, name, archived, createdAt, reminderMinute, snoozeMinutes, editedAt, editedBy)

    companion object {
        fun of(h: SyncHabit) = SyncedHabit(
            h.uuid,
            h.name,
            h.archived,
            h.createdAt,
            h.reminderMinute,
            h.snoozeMinutes,
            h.editedAt,
            h.editedBy,
        )
    }
}

/** One named value. The names are [SyncMeta.Companion]'s constants and are frozen. */
@Entity(tableName = "sync_meta")
data class SyncMeta(@PrimaryKey val key: String, val value: String) {
    companion object {
        const val DEVICE_ID = "device_id"
        const val CURSOR = "cursor"
        const val SETUP_STEP = "setup_step"
        const val SETUP_EMAIL = "setup_email"
        const val SETUP_ACCOUNT_HAS_RECORD = "setup_account_has_record"
        const val ACCOUNT_ID = "account_id"
        const val TOKEN = "token"

        /** The uuid of the session this device last held the server's lease for. */
        const val LEASED_SESSION = "leased_session"

        /** Set while a sign-in begun from first run's naming page has not yet brought the record. */
        const val FIRST_RUN_JOIN = "first_run_join"

        /** When a round last synced, in epoch milliseconds. */
        const val LAST_SYNCED_AT = "last_synced_at"

        /** Why the last round failed ([SyncRunner.Outcome.stored]); absent once one syncs. */
        const val LAST_PROBLEM = "last_problem"
    }
}

@Dao
interface SyncDao {
    @Query("SELECT * FROM synced_sessions")
    suspend fun sessions(): List<SyncedSession>

    @Query("SELECT * FROM synced_habits")
    suspend fun habits(): List<SyncedHabit>

    @Upsert
    suspend fun putSessions(sessions: List<SyncedSession>)

    @Upsert
    suspend fun putHabits(habits: List<SyncedHabit>)

    @Query("SELECT value FROM sync_meta WHERE `key` = :key")
    suspend fun meta(key: String): String?

    @Upsert
    suspend fun putMeta(meta: SyncMeta)

    @Query("DELETE FROM sync_meta WHERE `key` = :key")
    suspend fun deleteMeta(key: String)

    /** Writes [record] as the server's copy and moves the cursor past what produced it, together. */
    @Transaction
    suspend fun saveSynced(record: SyncRecord, cursor: Long) {
        putSessions(record.sessions.map(SyncedSession::of))
        putHabits(record.habits.map(SyncedHabit::of))
        putMeta(SyncMeta(SyncMeta.CURSOR, cursor.toString()))
    }

    @Query("DELETE FROM synced_sessions")
    suspend fun clearSessions()

    @Query("DELETE FROM synced_habits")
    suspend fun clearHabits()

    /** Forgets the account: everything but this install's device id. */
    @Transaction
    suspend fun signOut() {
        clearSessions()
        clearHabits()
        listOf(
            SyncMeta.CURSOR,
            SyncMeta.SETUP_STEP,
            SyncMeta.SETUP_EMAIL,
            SyncMeta.SETUP_ACCOUNT_HAS_RECORD,
            SyncMeta.ACCOUNT_ID,
            SyncMeta.TOKEN,
            SyncMeta.LEASED_SESSION,
            SyncMeta.FIRST_RUN_JOIN,
            SyncMeta.LAST_SYNCED_AT,
            SyncMeta.LAST_PROBLEM,
        ).forEach { deleteMeta(it) }
    }
}
