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
) {

    /** What a write here sets moving: the timer and alarms, then reminders and channels. */
    data class Applied(val opened: Boolean, val closed: Boolean, val habitsChanged: Boolean) {
        val any: Boolean get() = opened || closed || habitsChanged

        operator fun plus(other: Applied) =
            Applied(opened || other.opened, closed || other.closed, habitsChanged || other.habitsChanged)

        companion object {
            val NONE = Applied(opened = false, closed = false, habitsChanged = false)
        }
    }

    /** This install's position, or null while sync is not set up here. */
    suspend fun position(): SyncPositionEntity? = outbox.position()?.takeIf { it.deviceId == deviceId() }

    suspend fun isOn(): Boolean = position() != null

    suspend fun outboxEntries(): List<OutboxEntity> = outbox.all()

    /** Deletes the entries a push confirmed and moves the anchor to the newest, in one transaction. */
    suspend fun confirm(ids: List<String>, anchor: Anchor) = transactions.run {
        if (ids.isNotEmpty()) ids.chunked(CHUNK).forEach { outbox.delete(it) }
        moveForward(appliedSeq = null, anchor = anchor)
    }

    /**
     * One page of the log, applied by the merge rules, with `applied_seq` and the anchor moved in the
     * same transaction. The anchor only moves forward.
     */
    suspend fun applyPage(entries: List<IncomingEntry>, appliedSeq: Long, anchor: Anchor?): Applied = transactions.run {
        val applied = merge(entries)
        moveForward(appliedSeq, anchor)
        applied
    }

    /**
     * Sync is on from here: the position setup's upload or direct push of [sent] earned. What was
     * written since [sent] was read is queued in the same transaction, since no write queues itself
     * until the position exists. A rejoin's upload has a position already, and its writes queued.
     */
    suspend fun start(sent: ChangeSet, appliedSeq: Long, anchor: Anchor) = transactions.run {
        if (outbox.position() == null) queue(snapshot().since(sent))
        outbox.clearPosition()
        outbox.insertPosition(SyncPositionEntity(deviceId(), appliedSeq, anchor.seq, anchor.id))
    }

    /** Forgetting the account: the position and the outbox go together; the record stays. */
    suspend fun forget() = transactions.run {
        outbox.clearPosition()
        outbox.clear()
    }

    /**
     * Setup's transaction on an account that holds a record: each matched unused habit takes its
     * account habit's id (its reminder history goes first), the downloaded rows are applied, this
     * record is queued (habits only where the account lacks or holds them older), and the position
     * goes in.
     */
    suspend fun join(
        downloaded: List<IncomingEntry>,
        matches: Map<String, HabitRow>,
        appliedSeq: Long,
        anchor: Anchor,
    ): Applied = transactions.run {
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

    /**
     * The rejoin after a server restore: the downloaded rows applied, every session and nudge queued,
     * each habit the server lacks or holds older queued too, and the position replaced whole, even
     * where that moves the anchor back. Entries already waiting stay ahead of the new ones.
     */
    suspend fun rejoin(downloaded: List<IncomingEntry>, appliedSeq: Long, anchor: Anchor): Applied = transactions.run {
        val applied = mergeAndQueue(downloaded)
        outbox.clearPosition()
        outbox.insertPosition(SyncPositionEntity(deviceId(), appliedSeq, anchor.seq, anchor.id))
        applied
    }

    /** The record whole, as a snapshot's change set: nudges and events within the retention window. */
    suspend fun snapshot(): ChangeSet {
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

    /** [changes] split into change sets within an entry's limit. */
    fun split(changes: ChangeSet): List<ChangeSet> = OutboxSplit.split(
        changes.habits,
        changes.sessionsWithMeta,
        OutboxSplit.groupNudges(changes.nudges, changes.nudgeEvents),
    )

    /** What the account's downloaded record adds here, for the merge preview. */
    suspend fun preview(downloaded: List<IncomingEntry>): Preview {
        val heldSessions = sessions.all().map { it.session.id }.toSet()
        val heldHabits = habits.all().map { it.id }.toSet()
        val newSessions = downloaded.flatMap { e -> e.changeSet.sessions.map { it.id } }.toSet() - heldSessions
        val newHabits = latestHabits(downloaded).values.filter { it.isActive && it.id !in heldHabits }
        return Preview(newSessions.size, newHabits.size)
    }

    data class Preview(val newSessions: Int, val newHabits: Int)

    suspend fun sessionCount(): Int = sessions.count()

    /** The open session, with its meta: the lease names it. */
    suspend fun openSession(): SessionWithMeta? = sessions.open()?.row()

    /** Whether this record holds [sessionId], closed. */
    suspend fun isClosedHere(sessionId: String): Boolean = sessions.byId(sessionId)?.session?.endedAt != null

    /** This device's habits, each with whether a session names it, for joining's matches. */
    suspend fun habitsForJoin(): List<AccountJoin.LocalHabit> {
        val used = sessions.habitsWithSessions().toSet()
        return habits.all().map { AccountJoin.LocalHabit(it.row(), it.id in used) }
    }

    // Writing -------------------------------------------------------------------------------------

    private suspend fun merge(entries: List<IncomingEntry>, aboutToQueue: Set<String> = emptySet()): Applied {
        if (entries.isEmpty()) return Applied.NONE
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
        return Applied(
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
    private suspend fun mergeAndQueue(downloaded: List<IncomingEntry>): Applied {
        val account = latestHabits(downloaded)
        val newer = RecordMerge.newerHere(habits.all().map { it.row() }, account)
        val applied = merge(downloaded, newer)
        val record = snapshot()
        queue(record.copy(habits = record.habits.filter { it.id !in account || it.id in newer }))
        return applied
    }

    private suspend fun queue(changes: ChangeSet) =
        split(changes).forEach { outbox.insert(OutboxEntity(newId(), RecordCodec.encode(it), RecordSchema.VERSION)) }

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
