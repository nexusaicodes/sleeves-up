package com.checkin.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import androidx.room.TypeConverter
import com.checkin.app.record.EndReason
import com.checkin.app.record.EndSource
import com.checkin.app.record.HabitRow
import com.checkin.app.record.HabitStatus
import com.checkin.app.record.NudgeEventKind
import com.checkin.app.record.NudgeEventRow
import com.checkin.app.record.NudgeRow
import com.checkin.app.record.SessionMetaRow
import com.checkin.app.record.SessionRow
import com.checkin.app.record.SessionWithMeta
import com.checkin.app.record.StartSource
import com.checkin.app.record.recordEnumOf

/*
 * The record's tables (docs/target/app-data.md §4), as Room declares them. Each entity mirrors the
 * shared row of the same table (`record/RecordRows`), which is what everything above the DAO reads:
 * the entities exist only because Room needs its annotations on the class it maps.
 *
 * Foreign keys are declared and **deferred**, so a page of pulled entries applies in one transaction
 * whatever order its rows arrive in; `PRAGMA foreign_keys` is turned on at open. The triggers are
 * not Room's: `AppDatabase` runs `RecordSchema`'s text, the one both apps run.
 */

@Entity(tableName = "habits")
data class HabitEntity(
    @PrimaryKey val id: String,
    val name: String?,
    val status: HabitStatus,
    @ColumnInfo(name = "reminder_time") val reminderTime: String,
    @ColumnInfo(name = "snooze_duration") val snoozeDuration: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
) {
    fun row() = HabitRow(id, name, status, reminderTime, snoozeDuration, createdAt, updatedAt)

    companion object {
        fun of(row: HabitRow) = HabitEntity(
            row.id,
            row.name,
            row.status,
            row.reminderTime,
            row.snoozeDuration,
            row.createdAt,
            row.updatedAt,
        )
    }
}

@Entity(
    tableName = "sessions",
    foreignKeys = [
        ForeignKey(
            entity = HabitEntity::class,
            parentColumns = ["id"],
            childColumns = ["habit_id"],
            deferred = true,
        ),
    ],
    indices = [Index(value = ["habit_id", "started_at"]), Index(value = ["ended_at"])],
)
data class SessionEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "habit_id") val habitId: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "ended_at") val endedAt: Long?,
    @ColumnInfo(name = "time_zone") val timeZone: String,
) {
    fun row() = SessionRow(id, habitId, startedAt, endedAt, timeZone)

    companion object {
        fun of(row: SessionRow) = SessionEntity(row.id, row.habitId, row.startedAt, row.endedAt, row.timeZone)
    }
}

@Entity(
    tableName = "session_meta",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            deferred = true,
        ),
    ],
)
data class SessionMetaEntity(
    @PrimaryKey @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "start_source") val startSource: StartSource?,
    @ColumnInfo(name = "start_device_id") val startDeviceId: String?,
    @ColumnInfo(name = "end_reason") val endReason: EndReason?,
    @ColumnInfo(name = "end_source") val endSource: EndSource?,
    @ColumnInfo(name = "end_device_id") val endDeviceId: String?,
) {
    fun row() = SessionMetaRow(sessionId, startSource, startDeviceId, endReason, endSource, endDeviceId)

    companion object {
        fun of(row: SessionMetaRow) = SessionMetaEntity(
            row.sessionId,
            row.startSource,
            row.startDeviceId,
            row.endReason,
            row.endSource,
            row.endDeviceId,
        )
    }
}

/** A session read with its meta, as every read of `sessions` above the DAO wants it. */
data class SessionJoin(
    @Embedded val session: SessionEntity,
    @Relation(parentColumn = "id", entityColumn = "session_id") val meta: SessionMetaEntity?,
) {
    /** The pair as the shared rules read it; a session without meta (never written) reads as no sources. */
    fun row() = SessionWithMeta(
        session.row(),
        meta?.row() ?: SessionMetaRow(session.id, null, null, null, null, null),
    )
}

@Entity(
    tableName = "nudges",
    primaryKeys = ["habit_id", "day", "step"],
    foreignKeys = [
        ForeignKey(
            entity = HabitEntity::class,
            parentColumns = ["id"],
            childColumns = ["habit_id"],
            deferred = true,
        ),
    ],
    indices = [Index(value = ["due_at"])],
)
data class NudgeEntity(
    @ColumnInfo(name = "habit_id") val habitId: String,
    val day: String,
    val step: Int,
    @ColumnInfo(name = "due_at") val dueAt: Long,
) {
    fun row() = NudgeRow(habitId, day, step, dueAt)

    companion object {
        fun of(row: NudgeRow) = NudgeEntity(row.habitId, row.day, row.step, row.dueAt)
    }
}

@Entity(
    tableName = "nudge_events",
    foreignKeys = [
        ForeignKey(
            entity = NudgeEntity::class,
            parentColumns = ["habit_id", "day", "step"],
            childColumns = ["habit_id", "day", "step"],
            deferred = true,
        ),
    ],
    indices = [Index(value = ["habit_id", "day", "step"]), Index(value = ["occurred_at"])],
)
data class NudgeEventEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "habit_id") val habitId: String,
    val day: String,
    val step: Int,
    val kind: NudgeEventKind,
    @ColumnInfo(name = "device_id") val deviceId: String,
    @ColumnInfo(name = "title_key") val titleKey: String?,
    @ColumnInfo(name = "body_key") val bodyKey: String?,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
) {
    fun row() = NudgeEventRow(id, habitId, day, step, kind, deviceId, titleKey, bodyKey, occurredAt)

    companion object {
        fun of(row: NudgeEventRow) = NudgeEventEntity(
            row.id, row.habitId, row.day, row.step, row.kind, row.deviceId, row.titleKey, row.bodyKey, row.occurredAt,
        )
    }
}

/** One local transaction's rows, waiting to be pushed (app-data.md §9, The outbox). */
@Entity(tableName = "outbox")
data class OutboxEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "change_set") val changeSet: String,
    @ColumnInfo(name = "record_schema_version") val recordSchemaVersion: Int,
)

/** How far this install has applied the account's log; its existence means sync is on. */
@Entity(tableName = "sync_position")
data class SyncPositionEntity(
    @PrimaryKey @ColumnInfo(name = "device_id") val deviceId: String,
    @ColumnInfo(name = "applied_seq") val appliedSeq: Long,
    @ColumnInfo(name = "anchor_seq") val anchorSeq: Long,
    @ColumnInfo(name = "anchor_id") val anchorId: String,
)

/** The record's enums stored by their frozen keys, never by name or ordinal. */
class RecordConverters {
    @TypeConverter fun habitStatus(value: HabitStatus?): String? = value?.key

    @TypeConverter fun habitStatus(key: String?): HabitStatus? = recordEnumOf<HabitStatus>(key)

    @TypeConverter fun startSource(value: StartSource?): String? = value?.key

    @TypeConverter fun startSource(key: String?): StartSource? = recordEnumOf<StartSource>(key)

    @TypeConverter fun endReason(value: EndReason?): String? = value?.key

    @TypeConverter fun endReason(key: String?): EndReason? = recordEnumOf<EndReason>(key)

    @TypeConverter fun endSource(value: EndSource?): String? = value?.key

    @TypeConverter fun endSource(key: String?): EndSource? = recordEnumOf<EndSource>(key)

    @TypeConverter fun nudgeEventKind(value: NudgeEventKind?): String? = value?.key

    @TypeConverter fun nudgeEventKind(key: String?): NudgeEventKind? = recordEnumOf<NudgeEventKind>(key)
}
