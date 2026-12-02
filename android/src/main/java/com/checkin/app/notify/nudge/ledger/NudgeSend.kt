package com.checkin.app.notify.nudge.ledger

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One ring of a habit's reminder — posted, or refused by [com.checkin.app.notify.Notifier] — and
 * the wording it carried. Every column is read: the ladder reads the ring, the rotation and the
 * day's repeated wording read the keys.
 *
 * [nudge] is the `Nudge` name, read back by `Nudge.fromStoredKey`, rather than its ordinal, so
 * reordering the enum cannot silently reinterpret history; a row whose key is no longer a `Nudge`
 * is not a ring.
 */
@Entity(tableName = "nudge_sends", indices = [Index(value = ["habit_uuid", "at"])])
data class NudgeSend(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "nudge")
    val nudge: String,

    @ColumnInfo(name = "at")
    val at: Long,

    /**
     * Whether the post reached the tray. A refused ring ends the habit's ladder for the day (see
     * `NudgeFacts.refusedToday`). The default matches [NudgeSendDatabase.MIGRATION_1_3]'s, since every
     * row written before this column existed was a post that succeeded.
     */
    @ColumnInfo(name = "posted", defaultValue = "1")
    val posted: Boolean,

    /**
     * The habit the nudge was about, by its permanent uuid — never its row id, which restarts on a
     * fresh `_app` (the destructive fallback) while this file survives, and could then credit one
     * habit's send to another.
     *
     * Empty on rows written before habits existed; no reader maps them to a habit, so they match
     * nothing.
     */
    @ColumnInfo(name = "habit_uuid", defaultValue = "''")
    val habitUuid: String,

    /**
     * The [NudgeCatalog] keys of the title and body the post carried, read back by
     * [NudgeSendDao.shownSince] so the next one rotates. Null on rows written before variants
     * existed.
     */
    @ColumnInfo(name = "title_key")
    val titleKey: String? = null,

    @ColumnInfo(name = "body_key")
    val bodyKey: String? = null,
)
