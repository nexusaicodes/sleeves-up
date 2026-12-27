package com.checkin.app.sync

import com.checkin.app.record.ChangeSet
import com.checkin.app.record.HabitRow
import com.checkin.app.record.SessionWithMeta

/** How far this install is in the account's log, and what it knows the server holds there. */
data class SyncPosition(val appliedSeq: Long, val anchor: Anchor)

/** What applying the account's rows changed here. */
data class AppliedChanges(
    val opened: Boolean = false,
    val closed: Boolean = false,
    val habitsChanged: Boolean = false,
    /** Another device's rings or answers arrived. Only iOS, whose reminders are planned ahead, says so. */
    val remindersChanged: Boolean = false,
) {
    val any: Boolean get() = opened || closed || habitsChanged || remindersChanged
}

/** What joining the account adds to this device, for the merge preview. */
data class JoinPreview(val newSessions: Int, val newHabits: Int)

/**
 * The record as sync reads and writes it (docs/app-data.md §9). Each app has its own over its
 * database, `LocalRecord`. Every write is one transaction, and what it applies from the log queues
 * no outbox entry of its own: the rows came from the server.
 */
interface SyncRecord {
    /** This install's position, or null while sync is not set up here. */
    @Throws(Exception::class)
    suspend fun position(): SyncPosition?

    /** The entries waiting on a push, oldest first. */
    @Throws(Exception::class)
    suspend fun outboxEntries(): List<OutgoingEntry>

    /** Deletes the entries a push confirmed and moves the anchor to the newest. */
    @Throws(Exception::class)
    suspend fun confirm(ids: List<String>, anchor: Anchor)

    /** Applies [entries] by the merge rules ([RecordMerge]) and moves the position on, never back. */
    @Throws(Exception::class)
    suspend fun applyPage(entries: List<IncomingEntry>, appliedSeq: Long, anchor: Anchor?): AppliedChanges

    /**
     * Sync is on from here, the account holding [sent]. What was written since [sent] was read is
     * queued in the same transaction, since no write queues itself until the position exists. A
     * rejoin's upload has a position already, and its writes queued.
     */
    @Throws(Exception::class)
    suspend fun start(sent: ChangeSet, appliedSeq: Long, anchor: Anchor)

    /** Forgets the account: the position and the outbox go together; the record stays. */
    @Throws(Exception::class)
    suspend fun forget()

    /**
     * Setup's transaction on an account that holds a record: each unused habit in [matches] takes its
     * account habit's id and values, its reminder history dropped; [downloaded] is applied; what the
     * account lacks, or holds older, is queued; and the position goes in.
     */
    @Throws(Exception::class)
    suspend fun join(
        downloaded: List<IncomingEntry>,
        matches: Map<String, HabitRow>,
        appliedSeq: Long,
        anchor: Anchor,
    ): AppliedChanges

    /**
     * The rejoin after a server restore: [downloaded] applied, the record queued again less the habits
     * the server holds as new or newer, and the position replaced whole, even where that moves the
     * anchor back. Entries already waiting stay ahead of the new ones.
     */
    @Throws(Exception::class)
    suspend fun rejoin(downloaded: List<IncomingEntry>, appliedSeq: Long, anchor: Anchor): AppliedChanges

    /** The record whole, as a snapshot's change set: nudges and events within the retention window. */
    @Throws(Exception::class)
    suspend fun snapshot(): ChangeSet

    @Throws(Exception::class)
    suspend fun preview(downloaded: List<IncomingEntry>): JoinPreview

    /** This device's habits, each with whether a session names it. */
    @Throws(Exception::class)
    suspend fun habitsForJoin(): List<AccountJoin.LocalHabit>

    @Throws(Exception::class)
    suspend fun sessionCount(): Int

    @Throws(Exception::class)
    suspend fun openSession(): SessionWithMeta?

    /** Whether this record holds [sessionId], closed. */
    @Throws(Exception::class)
    suspend fun isClosedHere(sessionId: String): Boolean
}

/** Whether sync is set up on this install. */
@Throws(Exception::class)
suspend fun SyncRecord.isOn(): Boolean = position() != null

/** A snapshot's encoding, gzip, with each platform's own library and off its main thread. */
interface SnapshotCompressor {
    /** Null when the platform could not. */
    @Throws(Exception::class)
    suspend fun pack(bytes: ByteArray): ByteArray?

    /** Null when [bytes] is not one whole gzip member, or unpacks past [limit] bytes. */
    @Throws(Exception::class)
    suspend fun unpack(bytes: ByteArray, limit: Int): ByteArray?
}

/** What sync sets moving in the app it runs in. */
interface SyncEffects {
    /** A merge wrote [changes], committed: the timer, alarms, reminders and the widget follow it. */
    @Throws(Exception::class)
    suspend fun onApplied(changes: AppliedChanges)

    /** A join gave the habit [oldId] the account's id [newId]: what this app keeps by its id follows it. */
    @Throws(Exception::class)
    suspend fun onHabitMoved(oldId: String, newId: String)

    /** A round ended, or found sync off. */
    fun onRound(outcome: RoundOutcome)

    /** A failure sync carries on from, met at [place] (`Type.member`), for the app's diagnostics. */
    fun onFailure(place: String, failure: Throwable)
}
