package com.checkin.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "sessions", indices = [Index(value = ["uuid"], unique = true)])
data class CheckInSession(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "started_at")
    val startedAt: Long,

    @ColumnInfo(name = "stopped_at")
    val stoppedAt: Long? = null,

    @ColumnInfo(name = "duration")
    val duration: Long? = null,

    @ColumnInfo(name = "date_key")
    val dateKey: String,

    /**
     * What ended this session, or null while it is still open.
     *
     * Exported, never displayed — see [ClosedBy]. Nullable rather than defaulted, because an open
     * session has not been ended by anything and a value here would be a claim about a stop that
     * has not happened.
     */
    @ColumnInfo(name = "closed_by", defaultValue = "NULL")
    val closedBy: ClosedBy? = null,

    /**
     * The [Habit] this session belongs to. Its column default is [Habit.SEED_ID], and the migration's
     * `DEFAULT` says the same: that is how every session recorded before habits existed lands in
     * the habit the upgrade turned the old record into.
     *
     * **No foreign key, deliberately.** Adding one to an existing table means rebuilding it, and
     * habits are never deleted, so the row this points at always exists. Every query that reads a
     * record filters on it; the open-session queries alone do not, because there is one open session
     * across all habits and that rule is only a single query while they stay unscoped.
     *
     * Undefaulted in Kotlin, so a new insert that never mentions the habit fails to compile rather
     * than silently filing its session under the seed one.
     */
    @ColumnInfo(name = "habit_id", defaultValue = "1", index = true)
    val habitId: Long,

    /**
     * The session's permanent identity: a lowercase v4 UUID minted at check-in, unique. [id] is this
     * install's row number; `uuid` names the same session on every device and in any copy of the
     * record, so anything that refers to a session from outside this database refers to it by this.
     *
     * Undefaulted in Kotlin, so an insert that does not mint one fails to compile. The column's empty
     * default exists only because SQLite cannot add a `NOT NULL` column without a default; the unique
     * index refuses a second empty value, and `MIGRATION_2_3` replaces every empty one it finds.
     */
    @ColumnInfo(name = "uuid", defaultValue = "''")
    val uuid: String,
)
