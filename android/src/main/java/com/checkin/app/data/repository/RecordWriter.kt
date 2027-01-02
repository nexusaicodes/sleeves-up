package com.checkin.app.data.repository

import com.checkin.app.data.local.OutboxDao
import com.checkin.app.data.local.OutboxEntity
import com.checkin.app.record.ChangeSet
import com.checkin.app.record.RecordCodec
import com.checkin.app.record.RecordSchema
import com.checkin.app.sync.OutboxSplit

/** Runs a block in one database transaction; Room's `withTransaction` in the app, a plain call in a test. */
interface Transactions {
    suspend fun <T> run(block: suspend () -> T): T
}

/** Told that a write left an outbox entry waiting for sync, after its transaction committed. */
fun interface OutboxListener {
    fun onQueued()
}

/**
 * Every local write of the record (docs/app-data.md §7): **one transaction**, and while sync
 * is on (a `sync_position` row exists), **one outbox entry** holding every row the write made, in
 * the same transaction, so a crash keeps both or neither. A merge's writes and sync's bookkeeping go
 * through [Transactions] alone: they write no entry.
 *
 * A local write is small; one past an entry's 160 KiB (never met by a single check-in or habit
 * edit) is split by [OutboxSplit] rather than refused. [listener] is told of an entry only once
 * its transaction has committed.
 */
class RecordWriter(
    private val transactions: Transactions,
    private val outbox: OutboxDao,
    private val newId: () -> String,
    private val listener: OutboxListener = OutboxListener {},
) {
    /** The rows a write collects for its outbox entry. */
    class Changes {
        var changeSet: ChangeSet = ChangeSet()
            private set

        fun add(rows: ChangeSet) {
            changeSet += rows
        }
    }

    suspend fun <T> write(block: suspend (Changes) -> T): T {
        var queued = false
        val result = transactions.run {
            val changes = Changes()
            val value = block(changes)
            if (!changes.changeSet.isEmpty && outbox.position() != null) {
                queue(changes.changeSet)
                queued = true
            }
            value
        }
        if (queued) listener.onQueued()
        return result
    }

    /** Writes [changeSet] as outbox entries, split within an entry's limit; inside a transaction. */
    suspend fun queue(changeSet: ChangeSet) {
        val text = RecordCodec.encode(changeSet)
        val parts = if (text.encodeToByteArray().size <= OutboxSplit.MAX_CHANGE_SET_BYTES) {
            listOf(text)
        } else {
            OutboxSplit.split(
                changeSet.habits,
                changeSet.sessionsWithMeta,
                OutboxSplit.groupNudges(changeSet.nudges, changeSet.nudgeEvents),
            ).map(RecordCodec::encode)
        }
        parts.forEach { outbox.insert(OutboxEntity(newId(), it, RecordSchema.VERSION)) }
    }
}
