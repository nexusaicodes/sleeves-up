package com.checkin.app.sync

import com.checkin.app.data.local.CheckInSessionDao
import com.checkin.app.data.local.HabitDao
import com.checkin.app.data.local.HabitEntity
import com.checkin.app.data.local.NudgeDao
import com.checkin.app.data.local.NudgeEntity
import com.checkin.app.data.local.NudgeEventEntity
import com.checkin.app.data.local.OutboxDao
import com.checkin.app.data.local.OutboxEntity
import com.checkin.app.data.local.SessionEntity
import com.checkin.app.data.local.SessionMetaEntity
import com.checkin.app.data.local.SyncPositionEntity
import com.checkin.app.data.repository.Transactions
import com.checkin.app.record.ChangeSet
import com.checkin.app.record.HabitRow
import com.checkin.app.record.NudgeRecord
import com.checkin.app.record.RecordCodec
import com.checkin.app.record.RecordSchema
import com.checkin.app.record.SessionWithMeta
import kotlinx.coroutines.flow.Flow

/**
 * The record as sync reads and writes it (docs/app-data.md §9): the outbox and `sync_position`, a page
 * of the log applied by the merge rules ([RecordMerge]) in one transaction with the position it
 * moves, setup's and the rejoin's transactions, and the record whole as a snapshot.
 *
 * Applying writes no outbox entry: the rows came from the server. Every write here is one
 * transaction, so a crash leaves the position and the rows it describes together.
 */
@Suppress("TooManyFunctions", "LongParameterList") // One seam per parameter; the sync tests fake each.
class LocalRecord(
    private val transactions: Transactions,
    private val habits: HabitDao,
    private val sessions: CheckInSessionDao,
    private val nudges: NudgeDao,
    private val outbox: OutboxDao,
    private val deviceId: () -> String,
    private val nowMillis: () -> Long,
    private val newId: () -> String,
) : SyncRecord {

    override suspend fun position(): SyncPosition? = outbox.position()?.takeIf { it.deviceId == deviceId() }
        ?.let { SyncPosition(it.appliedSeq, Anchor(it.anchorSeq, it.anchorId)) }

    /** Whether sync is set up on this install, as it changes. */
    fun isOnFlow(): Flow<Boolean> = outbox.isOnFlow()

    override suspend fun outboxEntries(): List<OutgoingEntry> =
        outbox.all().map { OutgoingEntry(it.id, it.recordSchemaVersion, it.changeSet) }

    override suspend fun confirm(ids: List<String>, anchor: Anchor) = transactions.run {
        if (ids.isNotEmpty()) ids.chunked(CHUNK).forEach { outbox.delete(it) }
        moveForward(appliedSeq = null, anchor = anchor)
    }

    override suspend fun applyPage(entries: List<IncomingEntry>, appliedSeq: Long, anchor: Anchor?): AppliedChanges =
        transactions.run {
            val applied = merge(entries)
            moveForward(appliedSeq, anchor)
            applied
        }

    override suspend fun start(sent: ChangeSet, appliedSeq: Long, anchor: Anchor) = transactions.run {
        if (outbox.position() == null) queue(snapshot().since(sent))
        outbox.clearPosition()
        outbox.insertPosition(SyncPositionEntity(deviceId(), appliedSeq, anchor.seq, anchor.id))
    }

    override suspend fun forget() = transactions.run {
        outbox.clearPosition()
        outbox.clear()
    }

    override suspend fun join(
        downloaded: List<IncomingEntry>,
        matches: Map<String, HabitRow>,
        appliedSeq: Long,
        anchor: Anchor,
    ): AppliedChanges = transactions.run {
        matches.forEach { (oldId, accountHabit) ->
            nudges.deleteEventsOf(oldId)
            nudges.deleteNudgesOf(oldId)
            habits.adopt(oldId, accountHabit.id)
            habits.put(HabitEntity.of(accountHabit))
        }
        val applied = mergeAndQueue(downloaded)
        outbox.clearPosition()
        outbox.insertPosition(SyncPositionEntity(deviceId(), appliedSeq, anchor.seq, anchor.id))
        applied.copy(habitsChanged = applied.habitsChanged || matches.isNotEmpty())
    }

    override suspend fun rejoin(downloaded: List<IncomingEntry>, appliedSeq: Long, anchor: Anchor): AppliedChanges =
        transactions.run {
            val applied = mergeAndQueue(downloaded)
            outbox.clearPosition()
            outbox.insertPosition(SyncPositionEntity(deviceId(), appliedSeq, anchor.seq, anchor.id))
            applied
        }

    override suspend fun snapshot(): ChangeSet {
        val cutoff = NudgeRecord.retentionCutoff(nowMillis())
        val all = sessions.all().map { it.row() }
        return ChangeSet(
            habits = habits.all().map { it.row() },
            sessions = all.map { it.session },
            sessionMeta = all.map { it.meta },
            nudges = nudges.allNudges().filter { it.dueAt >= cutoff }.map { it.row() },
            nudgeEvents = nudges.allEvents().filter { it.occurredAt >= cutoff }.map { it.row() },
        )
    }

    override suspend fun preview(downloaded: List<IncomingEntry>): JoinPreview {
        val heldSessions = sessions.all().map { it.session.id }.toSet()
        val heldHabits = habits.all().map { it.id }.toSet()
        val newSessions = downloaded.flatMap { e -> e.changeSet.sessions.map { it.id } }.toSet() - heldSessions
        val newHabits = latestHabits(downloaded).values.filter { it.isActive && it.id !in heldHabits }
        return JoinPreview(newSessions.size, newHabits.size)
    }

    override suspend fun sessionCount(): Int = sessions.count()

    override suspend fun openSession(): SessionWithMeta? = sessions.open()?.row()

    override suspend fun isClosedHere(sessionId: String): Boolean = sessions.byId(sessionId)?.session?.endedAt != null

    override suspend fun habitsForJoin(): List<AccountJoin.LocalHabit> {
        val used = sessions.habitsWithSessions().toSet()
        return habits.all().map { AccountJoin.LocalHabit(it.row(), it.id in used) }
    }

    // Writing -------------------------------------------------------------------------------------

    private suspend fun merge(entries: List<IncomingEntry>, aboutToQueue: Set<String> = emptySet()): AppliedChanges {
        if (entries.isEmpty()) return AppliedChanges()
        val named = RecordMerge.named(entries)
        val open = sessions.open()?.row()
        val held = named.sessionIds.toList().chunked(CHUNK).flatMap { sessions.byIds(it) }.map { it.row() }
        val base = MergeBase(
            habits = habits.all().associate { it.id to it.row() },
            sessions = (held + listOfNotNull(open)).associateBy { it.id },
            nudgeKeys = nudges.allNudges().map { it.row().key }.toSet(),
            eventIds = named.eventIds.toList().chunked(CHUNK).flatMap { nudges.heldEventIds(it) }.toSet(),
            pendingHabitIds = pendingHabitIds() + aboutToQueue,
            deviceId = deviceId(),
            retentionCutoffMs = NudgeRecord.retentionCutoff(nowMillis()),
        )
        val plan = RecordMerge.plan(base, entries)
        plan.habits.forEach { habits.put(HabitEntity.of(it)) }
        plan.updates.forEach { update ->
            sessions.setEnd(update.id, requireNotNull(update.session.endedAt))
            sessions.setEndMeta(update.id, update.meta.endReason, update.meta.endSource, update.meta.endDeviceId)
        }
        plan.inserts.forEach { insert ->
            sessions.insertSession(SessionEntity.of(insert.session))
            sessions.insertMeta(SessionMetaEntity.of(insert.meta))
        }
        plan.nudges.forEach { nudges.insertNudge(NudgeEntity.of(it)) }
        plan.events.forEach { nudges.insertEvent(NudgeEventEntity.of(it)) }
        val closedHere = plan.closedOpenSessions(base).isNotEmpty()
        return AppliedChanges(
            opened = plan.inserts.any { it.session.isOpen },
            closed = closedHere,
            habitsChanged = plan.habits.isNotEmpty(),
        )
    }

    /** Habits an outbox entry still waits to push: their edit wins everywhere once it lands. */
    private suspend fun pendingHabitIds(): Set<String> = outbox.all().flatMap { entry ->
        when (val decoded = RecordCodec.decode(entry.changeSet, entry.recordSchemaVersion)) {
            is RecordCodec.Decoded.Valid -> decoded.changeSet.habits.map { it.id }
            else -> emptyList()
        }
    }.toSet()

    /**
     * Merges the account's whole record and queues this one, less the habits the account holds as new
     * or newer. A habit edited later here keeps its edit.
     */
    private suspend fun mergeAndQueue(downloaded: List<IncomingEntry>): AppliedChanges {
        val account = latestHabits(downloaded)
        val newer = RecordMerge.newerHere(habits.all().map { it.row() }, account)
        val applied = merge(downloaded, newer)
        val record = snapshot()
        queue(record.copy(habits = record.habits.filter { it.id !in account || it.id in newer }))
        return applied
    }

    private suspend fun queue(changes: ChangeSet) = OutboxSplit.split(changes).forEach {
        outbox.insert(OutboxEntity(newId(), RecordCodec.encode(it), RecordSchema.VERSION))
    }

    private suspend fun moveForward(appliedSeq: Long?, anchor: Anchor?) {
        val held = outbox.position() ?: return
        val applied = maxOf(held.appliedSeq, appliedSeq ?: held.appliedSeq)
        val next = anchor?.takeIf { it.seq > held.anchorSeq } ?: Anchor(held.anchorSeq, held.anchorId)
        outbox.setPosition(applied, next.seq, next.id)
    }

    private companion object {
        /** Kept well under SQLite's bound on the variables one statement takes. */
        const val CHUNK = 500

        fun latestHabits(entries: List<IncomingEntry>): Map<String, HabitRow> =
            entries.sortedBy { it.seq }.flatMap { it.changeSet.habits }.associateBy { it.id }
    }
}
