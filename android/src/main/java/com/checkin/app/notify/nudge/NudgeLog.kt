package com.checkin.app.notify.nudge

import com.checkin.app.data.local.NudgeDao
import com.checkin.app.data.local.NudgeEntity
import com.checkin.app.data.local.NudgeEventEntity
import com.checkin.app.data.repository.RecordWriter
import com.checkin.app.record.ChangeSet
import com.checkin.app.record.NudgeEventKind
import com.checkin.app.record.NudgeEventRow
import com.checkin.app.record.NudgeRecord
import com.checkin.app.record.NudgeRow

/**
 * The habit reminders this account's devices rang and what each ring met, as the record holds them
 * (`nudges` and `nudge_events`, docs/app-data.md §4): the ladder's input and the wording
 * rotation's history. A nudge is keyed by habit, local day and step, so the same ring written on two
 * devices is one row; its events are what happened to it on each device.
 *
 * Every write here is one transaction through [RecordWriter], so it reaches the outbox while sync is
 * on and other devices see a ring answered here.
 */
interface NudgeLog {
    /**
     * Records [habitId]'s ring [step] of [day] at [atMillis]: its `nudges` row (ignored when another
     * device already wrote that ring, the first copy winning), then `shown` (with its wording) when
     * [posted], else `refused`.
     */
    @Suppress("LongParameterList")
    suspend fun ring(
        habitId: String,
        day: String,
        step: Int,
        atMillis: Long,
        posted: Boolean,
        titleKey: String?,
        bodyKey: String?,
    )

    /**
     * Records [kind] (`snoozed`, `skipped` or `tapped`) for [habitId]'s ring [step] of [day]; a null
     * [step] answers the day's latest ring. Nothing is written when no such ring is in the record.
     */
    suspend fun answer(habitId: String, day: String, step: Int?, kind: NudgeEventKind, atMillis: Long)

    /** The events of [habitId]'s rings on [day] as this device's ladder reads them (`NudgeRecord.heardOn`), oldest first. */
    suspend fun eventsOn(habitId: String, day: String): List<NudgeEventRow>

    /** [habitId]'s shown rings since [sinceMs], every device's: the wording rotation's history. */
    suspend fun shownSince(habitId: String, sinceMs: Long): List<NudgeEventRow>

    /** Deletes events, then nudges, older than [beforeMs]: the 60-day retention. */
    suspend fun prune(beforeMs: Long)
}

class RecordNudgeLog(
    private val dao: NudgeDao,
    private val writer: RecordWriter,
    private val deviceId: () -> String,
    private val newId: () -> String,
) : NudgeLog {

    override suspend fun ring(
        habitId: String,
        day: String,
        step: Int,
        atMillis: Long,
        posted: Boolean,
        titleKey: String?,
        bodyKey: String?,
    ) = writer.write { changes ->
        val nudge = NudgeRow(habitId, day, step, atMillis)
        val event = NudgeEventRow(
            id = newId(),
            habitId = habitId,
            day = day,
            step = step,
            kind = if (posted) NudgeEventKind.SHOWN else NudgeEventKind.REFUSED,
            deviceId = deviceId(),
            titleKey = titleKey.takeIf { posted },
            bodyKey = bodyKey.takeIf { posted },
            occurredAt = atMillis,
        )
        val inserted = dao.insertNudge(NudgeEntity.of(nudge)) != -1L
        dao.insertEvent(NudgeEventEntity.of(event))
        changes.add(ChangeSet(nudges = listOfNotNull(nudge.takeIf { inserted }), nudgeEvents = listOf(event)))
    }

    override suspend fun answer(habitId: String, day: String, step: Int?, kind: NudgeEventKind, atMillis: Long) {
        writer.write { changes ->
            val rung = dao.nudgesOn(habitId, day)
            val target =
                (if (step == null) rung.maxByOrNull { it.step } else rung.firstOrNull { it.step == step })
                    ?: return@write
            val event = NudgeEventRow(newId(), habitId, day, target.step, kind, deviceId(), null, null, atMillis)
            dao.insertEvent(NudgeEventEntity.of(event))
            changes.add(ChangeSet(nudgeEvents = listOf(event)))
        }
    }

    override suspend fun eventsOn(habitId: String, day: String): List<NudgeEventRow> =
        NudgeRecord.heardOn(deviceId(), dao.eventsOn(habitId, day).map { it.row() })

    override suspend fun shownSince(habitId: String, sinceMs: Long): List<NudgeEventRow> =
        dao.shownSince(habitId, sinceMs).map { it.row() }

    override suspend fun prune(beforeMs: Long) {
        dao.pruneEvents(beforeMs)
        dao.pruneNudges(beforeMs)
    }
}
