package com.checkin.app.notify.nudge.ledger

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One answer to a habit reminder's ring — Snooze, a swipe or Clear all, a tap, or Skip today —
 * recorded as reminder scheduler state. Never part of the record: History, Reports, the CSV and the
 * calendar never read it, and nothing chooses wording or measures anything by it. Read for today
 * only, by the ladder (see `NudgeDay`), and pruned after two days by [NudgeSendDao.prune].
 *
 * [response] holds `NudgeResponse.key`, never the enum's ordinal, so reordering the enum cannot
 * reinterpret a stored answer. [habitUuid] is the habit's permanent uuid, for the reason
 * [NudgeSend.habitUuid] gives.
 */
@Entity(tableName = "nudge_responses", indices = [Index(value = ["at"])])
data class NudgeResponseRecord(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    @ColumnInfo(name = "habit_uuid")
    val habitUuid: String,

    @ColumnInfo(name = "response")
    val response: String,

    @ColumnInfo(name = "at")
    val at: Long,
)
