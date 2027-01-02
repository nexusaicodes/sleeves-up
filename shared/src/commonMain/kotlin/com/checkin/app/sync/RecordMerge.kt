package com.checkin.app.sync

import com.checkin.app.notify.nudge.NudgeSchedule
import com.checkin.app.notify.nudge.ReminderSlot
import com.checkin.app.record.ChangeSet
import com.checkin.app.record.EndReason
import com.checkin.app.record.HabitRow
import com.checkin.app.record.NudgeEventRow
import com.checkin.app.record.NudgeKey
import com.checkin.app.record.NudgeRow
import com.checkin.app.record.RecordDays
import com.checkin.app.record.RecordFormats
import com.checkin.app.record.SessionRow
import com.checkin.app.record.SessionWithMeta

/** One pulled entry, decoded: its position, who wrote it, and the rows it carries. */
data class IncomingEntry(val seq: Long, val entryId: String, val deviceId: String, val changeSet: ChangeSet)

/**
 * What a merge reads of this device's record: every habit, the local copy of every session the
 * incoming rows name and every open session, which nudges and events among the incoming ones are
 * already here, and the habits an outbox entry still waits to push.
 */
data class MergeBase(
    val habits: Map<String, HabitRow>,
    val sessions: Map<String, SessionWithMeta>,
    val nudgeKeys: Set<NudgeKey>,
    val eventIds: Set<String>,
    val pendingHabitIds: Set<String>,
    val deviceId: String,
    /** Nudges due, and events that occurred, before this instant are past the 60-day window. */
    val retentionCutoffMs: Long,
)

/**
 * The writes that make this device's record say what the merge decided, in the order they must be
 * written: habits; then [updates] to sessions already here (closes and restamps, so a handover's
 * close lands before a second open row arrives); then [inserts], closed ones first and the one open
 * session last; then nudges, then their events.
 */
data class MergePlan(
    val habits: List<HabitRow>,
    /** Sessions this device holds whose end changed: closed here, or restamped. */
    val updates: List<SessionWithMeta>,
    val inserts: List<SessionWithMeta>,
    val nudges: List<NudgeRow>,
    val events: List<NudgeEventRow>,
) {
    val isEmpty: Boolean get() = habits.isEmpty() &&
        updates.isEmpty() &&
        inserts.isEmpty() &&
        nudges.isEmpty() &&
        events.isEmpty()

    /** Ids of sessions open here that this plan closes: their timer and alarms stop. */
    fun closedOpenSessions(base: MergeBase): List<String> =
        updates.filter { base.sessions[it.id]?.session?.isOpen == true }.map { it.id }
}

/**
 * The merge rules per table (docs/app-data.md §9). Every device runs them on the same rows and reaches
 * the same record, whatever order the rows arrive in, except habits, whose rule is order-sensitive
 * by design: the later entry in server order wins.
 *
 * - **Habits**: whole row, last writer in server order. Skipped when the entry is this device's own
 *   (it already holds that copy or a newer one) or the habit waits in its outbox (its edit is pushed
 *   later and so wins everywhere). Then the clash rule separates reminder minutes among active habits
 *   in shared order; the repair writes no outbox entry and leaves `updated_at` alone.
 * - **Sessions with their meta**: order-free. Start fields are fixed by the first copy; a closed copy
 *   beats an open one; two closes are ranked by [closeOrder]. Then, if two or more sessions are open,
 *   each but the latest hands over at the next one's start, or closes at its own midnight first.
 * - **Nudges**: the first copy wins; one past the retention window is dropped.
 * - **Events**: inserted once by id; dropped past the window, or when its nudge is neither here nor
 *   in the same entry (this device pruned it).
 */
object RecordMerge {

    fun plan(base: MergeBase, entries: List<IncomingEntry>): MergePlan {
        val habits = mergeHabits(base, entries)
        val (updates, inserts) = mergeSessions(base, entries)
        val (nudges, events) = mergeNudges(base, entries)
        return MergePlan(habits, updates, inserts, nudges, events)
    }

    // Habits ------------------------------------------------------------------------------------

    private fun mergeHabits(base: MergeBase, entries: List<IncomingEntry>): List<HabitRow> {
        val state = base.habits.toMutableMap()
        entries.sortedBy { it.seq }.forEach { entry ->
            if (entry.deviceId == base.deviceId) return@forEach
            entry.changeSet.habits.forEach { row -> if (row.id !in base.pendingHabitIds) state[row.id] = row }
        }
        separateReminders(state)
        return state.values.filter { base.habits[it.id] != it }.sortedWith(HabitRow.SHARED_ORDER)
    }

    /**
     * The habits of [held] whose edit is newer than the account's copy: a join or a rejoin queues
     * them in the transaction that merges the download, so its merge counts them as pending.
     */
    fun newerHere(held: List<HabitRow>, account: Map<String, HabitRow>): Set<String> =
        held.filter { local -> account[local.id]?.let { it.updatedAt < local.updatedAt } == true }.map { it.id }.toSet()

    /** The clash rule: no two active habits share a reminder minute; the older keeps it. */
    fun separateReminders(state: MutableMap<String, HabitRow>) {
        val active = state.values.filter { it.isActive }.sortedWith(HabitRow.SHARED_ORDER)
        NudgeSchedule.clashMoves(active.map { ReminderSlot(it.id, it.reminderMinute) }).forEach { move ->
            state[move.habitUuid]?.let {
                state[move.habitUuid] =
                    it.copy(reminderTime = RecordFormats.reminderTime(move.minute))
            }
        }
    }

    // Sessions ----------------------------------------------------------------------------------

    private fun mergeSessions(
        base: MergeBase,
        entries: List<IncomingEntry>,
    ): Pair<List<SessionWithMeta>, List<SessionWithMeta>> {
        val state = base.sessions.toMutableMap()
        entries.flatMap { it.changeSet.sessionsWithMeta }.forEach { incoming ->
            state[incoming.id] = state[incoming.id]?.let { join(it, incoming) } ?: incoming
        }
        handOver(state)
        val updates = mutableListOf<SessionWithMeta>()
        val inserts = mutableListOf<SessionWithMeta>()
        state.values.forEach { final ->
            val held = base.sessions[final.id]
            when {
                held == null -> inserts += final
                held != final -> updates += final
            }
        }
        val ordered = inserts.sortedWith(compareBy({ it.session.isOpen }, { it.session.startedAt }, { it.id }))
        return updates.sortedBy { it.id } to ordered
    }

    /** One session's two copies joined: the start of the first, the winning close of the two. */
    fun join(held: SessionWithMeta, incoming: SessionWithMeta): SessionWithMeta {
        val takeIncoming = when {
            held == incoming -> false
            incoming.session.isOpen -> false
            held.session.isOpen -> true
            else -> closeOrder.compare(incoming, held) < 0
        }
        return if (takeIncoming) withStartOf(held, incoming) else held
    }

    /** [close]'s end and end meta on [start]'s start fields, which never change after the first copy. */
    private fun withStartOf(start: SessionWithMeta, close: SessionWithMeta) = SessionWithMeta(
        start.session.copy(endedAt = close.session.endedAt),
        start.meta.copy(
            endReason = close.meta.endReason,
            endSource = close.meta.endSource,
            endDeviceId = close.meta.endDeviceId,
        ),
    )

    /**
     * Two closes of one session, the winner first: by reason (a check-out, then the day boundary,
     * then a handover); then the close made on the device that checked in; then the earlier end;
     * then the lower `end_device_id`, a null one first. Total, so every device keeps the same close.
     */
    val closeOrder: Comparator<SessionWithMeta> = compareBy<SessionWithMeta>(
        { it.meta.endReason?.rank ?: Int.MAX_VALUE },
        { if (it.meta.endDeviceId != null && it.meta.endDeviceId == it.meta.startDeviceId) 0 else 1 },
        { it.session.endedAt ?: Long.MAX_VALUE },
    ).thenComparator { a, b -> compareNullsFirst(a.meta.endDeviceId, b.meta.endDeviceId) }
        .thenBy { it.meta.endSource?.key.orEmpty() }

    private fun compareNullsFirst(a: String?, b: String?): Int = when {
        a == b -> 0
        a == null -> -1
        b == null -> 1
        else -> a.compareTo(b)
    }

    /**
     * Two or more open sessions, met when devices checked in offline: sorted by start, each but the
     * latest closes at the next one's start as a handover, or at its own midnight as the day
     * boundary if that comes first, with no `end_device_id`. The latest stays open.
     */
    fun handOver(state: MutableMap<String, SessionWithMeta>) {
        val open = state.values.filter { it.session.isOpen }
            .sortedWith(compareBy({ it.session.startedAt }, { it.id }))
        open.zipWithNext().forEach { (earlier, next) -> state[earlier.id] = closeBefore(earlier, next.session) }
    }

    private fun closeBefore(earlier: SessionWithMeta, next: SessionRow): SessionWithMeta {
        val midnight = RecordDays.midnightOf(earlier.session)
        val byMidnight = midnight < next.startedAt
        val end = (if (byMidnight) midnight else next.startedAt).coerceAtLeast(earlier.session.startedAt)
        return SessionWithMeta(
            earlier.session.copy(endedAt = end),
            earlier.meta.copy(
                endReason = if (byMidnight) EndReason.DAY_BOUNDARY else EndReason.HANDOVER,
                endSource = null,
                endDeviceId = null,
            ),
        )
    }

    // Nudges and events ---------------------------------------------------------------------------

    private fun mergeNudges(base: MergeBase, entries: List<IncomingEntry>): Pair<List<NudgeRow>, List<NudgeEventRow>> {
        val keys = base.nudgeKeys.toMutableSet()
        val eventIds = base.eventIds.toMutableSet()
        val nudges = mutableListOf<NudgeRow>()
        val events = mutableListOf<NudgeEventRow>()
        entries.sortedBy { it.seq }.forEach { entry ->
            entry.changeSet.nudges.forEach { n ->
                if (n.key !in keys && n.dueAt >= base.retentionCutoffMs) {
                    keys += n.key
                    nudges += n
                }
            }
            entry.changeSet.nudgeEvents.forEach { e ->
                if (e.id !in eventIds && e.occurredAt >= base.retentionCutoffMs && e.nudgeKey in keys) {
                    eventIds += e.id
                    events += e
                }
            }
        }
        return nudges to events
    }

    /** Every session id, nudge key and event id [entries] name: what the caller reads local copies of. */
    fun named(entries: List<IncomingEntry>): Named = Named(
        sessionIds = entries.flatMap { e -> e.changeSet.sessions.map { it.id } }.toSet(),
        nudgeKeys = entries.flatMap { e ->
            e.changeSet.nudges.map { it.key } +
                e.changeSet.nudgeEvents.map { it.nudgeKey }
        }.toSet(),
        eventIds = entries.flatMap { e -> e.changeSet.nudgeEvents.map { it.id } }.toSet(),
    )

    data class Named(val sessionIds: Set<String>, val nudgeKeys: Set<NudgeKey>, val eventIds: Set<String>)
}
