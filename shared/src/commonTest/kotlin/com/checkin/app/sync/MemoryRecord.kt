package com.checkin.app.sync

import com.checkin.app.record.ChangeSet
import com.checkin.app.record.HabitRow
import com.checkin.app.record.NudgeEventRow
import com.checkin.app.record.NudgeKey
import com.checkin.app.record.NudgeRecord
import com.checkin.app.record.NudgeRow
import com.checkin.app.record.RecordCodec
import com.checkin.app.record.RecordSchema
import com.checkin.app.record.SessionWithMeta

/**
 * The record in memory, as an app's `LocalRecord` keeps it in its database: the same merge rules, and
 * one change of [Rows] per write, so a write that fails leaves nothing behind.
 */
class MemoryRecord(private val deviceId: String, private val newId: () -> String, private val nowMs: () -> Long) :
    SyncRecord {
    private data class Rows(
        val habits: Map<String, HabitRow> = emptyMap(),
        val sessions: Map<String, SessionWithMeta> = emptyMap(),
        val nudges: Map<NudgeKey, NudgeRow> = emptyMap(),
        val events: Map<String, NudgeEventRow> = emptyMap(),
        val outbox: List<OutgoingEntry> = emptyList(),
        val position: SyncPosition? = null,
    )

    private var rows = Rows()

    /** Thrown by the next read or write, once: a database that fails. */
    var failure: Exception? = null

    val habits: List<HabitRow> get() = rows.habits.values.sortedWith(HabitRow.SHARED_ORDER)
    val sessions: List<SessionWithMeta> get() = rows.sessions.values.sortedBy { it.session.startedAt }
    val events: List<NudgeEventRow> get() = rows.events.values.sortedBy { it.occurredAt }
    val outbox: List<OutgoingEntry> get() = rows.outbox

    /** A write the app makes, queued for the next push while sync is on. */
    fun write(changes: ChangeSet) =
        commit { it.with(changes).let { next -> if (next.on) next.queued(changes) else next } }

    // Sync's own --------------------------------------------------------------------------------------

    override suspend fun position() = read { it.position }

    override suspend fun outboxEntries() = read { it.outbox }

    override suspend fun confirm(ids: List<String>, anchor: Anchor) = commit { held ->
        held.copy(outbox = held.outbox.filter { it.entryId !in ids }).movedTo(null, anchor)
    }

    override suspend fun applyPage(entries: List<IncomingEntry>, appliedSeq: Long, anchor: Anchor?): AppliedChanges {
        var applied = AppliedChanges()
        commit { held -> held.merged(entries) { applied = it }.movedTo(appliedSeq, anchor) }
        return applied
    }

    override suspend fun start(sent: ChangeSet, appliedSeq: Long, anchor: Anchor) = commit { held ->
        val next = if (held.on) held else held.queued(held.whole().since(sent))
        next.copy(position = SyncPosition(appliedSeq, anchor))
    }

    override suspend fun forget() = commit { it.copy(position = null, outbox = emptyList()) }

    override suspend fun join(
        downloaded: List<IncomingEntry>,
        matches: Map<String, HabitRow>,
        appliedSeq: Long,
        anchor: Anchor,
    ): AppliedChanges {
        var applied = AppliedChanges()
        commit { held ->
            check(matches.values.none { it.id in held.habits }) { "UNIQUE constraint failed: habits.id" }
            held.copy(
                habits = held.habits - matches.keys + matches.values.associateBy { it.id },
                nudges = held.nudges.filterKeys { it.habitId !in matches },
                events = held.events.filterValues { it.habitId !in matches },
            ).mergedAndQueued(downloaded) { applied = it }.copy(position = SyncPosition(appliedSeq, anchor))
        }
        return applied.copy(habitsChanged = applied.habitsChanged || matches.isNotEmpty())
    }

    override suspend fun rejoin(downloaded: List<IncomingEntry>, appliedSeq: Long, anchor: Anchor): AppliedChanges {
        var applied = AppliedChanges()
        commit { held ->
            held.mergedAndQueued(downloaded) { applied = it }.copy(position = SyncPosition(appliedSeq, anchor))
        }
        return applied
    }

    override suspend fun snapshot() = read { it.whole() }

    override suspend fun preview(downloaded: List<IncomingEntry>) = read { held ->
        JoinPreview(
            newSessions = (
                downloaded.flatMap { e ->
                    e.changeSet.sessions.map { it.id }
                }.toSet() - held.sessions.keys
                ).size,
            newHabits = latestHabits(downloaded).values.count { it.isActive && it.id !in held.habits },
        )
    }

    override suspend fun habitsForJoin() = read { held ->
        val used = held.sessions.values.map { it.session.habitId }.toSet()
        held.habits.values.map { AccountJoin.LocalHabit(it, it.id in used) }
    }

    override suspend fun sessionCount() = read { it.sessions.size }

    override suspend fun openSession() = read { it.open }

    override suspend fun isClosedHere(sessionId: String) = read { it.sessions[sessionId]?.session?.endedAt != null }

    // Rows --------------------------------------------------------------------------------------------

    private fun <T> read(block: (Rows) -> T): T {
        failure?.let {
            failure = null
            throw it
        }
        return block(rows)
    }

    private fun commit(block: (Rows) -> Rows) {
        rows = read(block)
    }

    private val Rows.on: Boolean get() = position != null
    private val Rows.open: SessionWithMeta? get() = sessions.values.singleOrNull { it.session.isOpen }

    private fun Rows.with(changes: ChangeSet) = copy(
        habits = habits + changes.habits.associateBy { it.id },
        sessions = sessions + changes.sessionsWithMeta.associateBy { it.id },
        nudges = nudges + changes.nudges.associateBy { it.key },
        events = events + changes.nudgeEvents.associateBy { it.id },
    )

    private fun Rows.queued(changes: ChangeSet) = copy(
        outbox = outbox + OutboxSplit.split(changes).map {
            OutgoingEntry(newId(), RecordSchema.VERSION, RecordCodec.encode(it))
        },
    )

    private fun Rows.movedTo(appliedSeq: Long?, anchor: Anchor?): Rows {
        val held = position ?: return this
        val next = anchor?.takeIf { it.seq > held.anchor.seq } ?: held.anchor
        return copy(position = SyncPosition(maxOf(held.appliedSeq, appliedSeq ?: held.appliedSeq), next))
    }

    private fun Rows.whole(): ChangeSet {
        val cutoff = NudgeRecord.retentionCutoff(nowMs())
        return ChangeSet(
            habits = habits.values.toList(),
            sessions = sessions.values.map { it.session },
            sessionMeta = sessions.values.map { it.meta },
            nudges = nudges.values.filter { it.dueAt >= cutoff },
            nudgeEvents = events.values.filter { it.occurredAt >= cutoff },
        )
    }

    private fun Rows.merged(
        entries: List<IncomingEntry>,
        aboutToQueue: Set<String> = emptySet(),
        onApplied: (AppliedChanges) -> Unit,
    ): Rows {
        val pending = outbox.flatMap { entry ->
            (RecordCodec.decode(entry.changeSet, entry.recordSchemaVersion) as RecordCodec.Decoded.Valid)
                .changeSet.habits.map { it.id }
        }
        val base = MergeBase(
            habits,
            sessions,
            nudges.keys,
            events.keys,
            pending.toSet() + aboutToQueue,
            deviceId,
            NudgeRecord.retentionCutoff(nowMs()),
        )
        val plan = RecordMerge.plan(base, entries)
        onApplied(
            AppliedChanges(
                opened = plan.inserts.any { it.session.isOpen },
                closed = plan.closedOpenSessions(base).isNotEmpty(),
                habitsChanged = plan.habits.isNotEmpty(),
                remindersChanged = plan.nudges.isNotEmpty() || plan.events.isNotEmpty(),
            ),
        )
        val written = plan.updates + plan.inserts
        return with(
            ChangeSet(plan.habits, written.map { it.session }, written.map { it.meta }, plan.nudges, plan.events),
        )
    }

    private fun Rows.mergedAndQueued(downloaded: List<IncomingEntry>, onApplied: (AppliedChanges) -> Unit): Rows {
        val account = latestHabits(downloaded)
        val newer = RecordMerge.newerHere(habits.values.toList(), account)
        val next = merged(downloaded, newer, onApplied)
        val whole = next.whole()
        return next.queued(whole.copy(habits = whole.habits.filter { it.id !in account || it.id in newer }))
    }

    private fun latestHabits(entries: List<IncomingEntry>): Map<String, HabitRow> =
        entries.sortedBy { it.seq }.flatMap { it.changeSet.habits }.associateBy { it.id }
}
