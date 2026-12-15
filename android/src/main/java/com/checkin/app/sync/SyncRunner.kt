package com.checkin.app.sync

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Base64

/**
 * One round of sync: pull every batch past the cursor, open and merge them with what the server
 * already held for this device, write the merge here, then push what changed here as one batch.
 *
 * Order matters for a crash at any point. The local writes come before `sync.db` records the pulled
 * batches, and both before the push; a round cut short is repeated, and repeating any of it changes
 * nothing ([SyncMerge] is idempotent). One round runs at a time.
 */
class SyncRunner(
    private val api: SyncApi,
    private val store: SyncStore,
    private val local: LocalRecord,
    /** The side effects of what [LocalRecord.apply] wrote: timer, alarms, reminders. */
    private val onApplied: suspend (LocalRecord.Applied) -> Unit,
) {
    private val lock = Mutex()

    sealed interface Outcome {
        /** Sync is off: not signed in, or no record key. */
        data object Off : Outcome

        data object Synced : Outcome

        data object Unreachable : Outcome

        /** The server no longer accepts this device's token; signing in again turns sync back on. */
        data object SignedOut : Outcome

        /** Another device wrote a record format this build cannot read. */
        data object UpdateNeeded : Outcome

        /** The record key opens none of the account's batches. */
        data object WrongKey : Outcome
    }

    /** What the account's record holds that this device does not, before it is merged in. */
    data class Preview(val newSessions: Int, val newHabits: Int)

    suspend fun sync(): Outcome = lock.withLock {
        if (!store.isOn()) return@withLock Outcome.Off
        val token = store.token() ?: return@withLock Outcome.Off
        val key = store.recordKey() ?: return@withLock Outcome.Off
        val deviceId = store.deviceId()
        val pulled = when (val result = pullFrom(token, key, store.cursor())) {
            is Pulled.Done -> result
            is Pulled.Stopped -> return@withLock result.outcome
        }
        val serverKnown = SyncMerge.merge(store.synced(), pulled.record)
        val mine = local.read(deviceId, serverKnown)
        val merged = SyncMerge.merge(mine, serverKnown)
        onApplied(local.apply(SyncMerge.changesFor(mine, merged)))
        store.saveSynced(serverKnown, pulled.cursor)

        val outgoing = SyncRows.changedSince(serverKnown, merged)
        if (SyncRows.isEmpty(outgoing)) return@withLock Outcome.Synced
        val sealed = RecordCipher.seal(key, SyncCodec.encode(outgoing).toByteArray())
        when (val pushed = api.push(token, sealed)) {
            is ApiResult.Ok -> {
                store.saveSynced(outgoing, pulled.cursor)
                Outcome.Synced
            }
            ApiResult.Unreachable -> Outcome.Unreachable
            is ApiResult.Refused -> refusal(pushed.error)
        }
    }

    /**
     * The setup flow's first round on a device joining an account: the unused seed habit takes an
     * account habit's identity first ([SyncJoin]), then a round as [sync].
     */
    suspend fun join(): Outcome {
        lock.withLock {
            val token = store.token() ?: return@withLock
            val key = store.recordKey() ?: return@withLock
            // A pull that fails here fails again in the round below, which reports it.
            val account = pullFrom(token, key, 0L) as? Pulled.Done ?: return@withLock
            val target = local.seedTarget(store.deviceId(), account.record) ?: return@withLock
            local.adoptSeed(target)
            onApplied(LocalRecord.Applied(opened = false, closed = false, habitsChanged = true))
        }
        return sync()
    }

    /**
     * Pushes [record] alone, now, for a close that must reach the server before it is written here
     * (`SessionLeases.CheckOutRoute.THROUGH_SERVER`). True once the server holds it.
     */
    suspend fun pushNow(record: SyncRecord): Boolean {
        if (!store.isOn()) return false
        val token = store.token() ?: return false
        val key = store.recordKey() ?: return false
        val sealed = RecordCipher.seal(key, SyncCodec.encode(record).toByteArray())
        return api.push(token, sealed) is ApiResult.Ok
    }

    /** For the setup flow's merge preview: what joining the account would add here. Null when it cannot tell. */
    suspend fun preview(): Preview? {
        val token = store.token() ?: return null
        val key = store.recordKey() ?: return null
        val pulled = pullFrom(token, key, 0L) as? Pulled.Done ?: return null
        val mine = local.read(store.deviceId(), pulled.record)
        val sessionUuids = mine.sessions.map { it.uuid }.toSet()
        // The account habit the seed habit becomes is not new here.
        val joined = local.seedTarget(store.deviceId(), pulled.record)
        val habitUuids = mine.habits.map { it.uuid }.toSet() + listOfNotNull(joined?.uuid)
        return Preview(
            newSessions = pulled.record.sessions.count { it.uuid !in sessionUuids },
            newHabits = pulled.record.habits.count { it.uuid !in habitUuids },
        )
    }

    /** Whether [key] opens the account's record: true when it opens a batch, or there is none to open. */
    suspend fun keyOpensRecord(key: ByteArray): Boolean? {
        val token = store.token() ?: return null
        return when (val result = pullFrom(token, key, 0L)) {
            is Pulled.Done -> true
            is Pulled.Stopped -> if (result.outcome == Outcome.WrongKey) false else null
        }
    }

    private sealed interface Pulled {
        data class Done(val record: SyncRecord, val cursor: Long) : Pulled

        data class Stopped(val outcome: Outcome) : Pulled
    }

    private suspend fun pullFrom(token: String, key: ByteArray, from: Long): Pulled {
        var cursor = from
        var record = SyncRecord()
        var batches = 0
        var opened = 0
        var pages = 0
        var more = true
        while (more && pages < MAX_PAGES) {
            val result = api.pull(token, cursor)
            if (result !is ApiResult.Ok) {
                return Pulled.Stopped(
                    if (result is ApiResult.Refused) refusal(result.error) else Outcome.Unreachable,
                )
            }
            val page = result.value
            pages++
            more = page.more
            for (batch in page.batches) {
                batches++
                cursor = maxOf(cursor, batch.seq)
                val decoded = openBatch(key, batch) ?: continue
                opened++
                when (decoded) {
                    is SyncCodec.Decoded.Record -> record = SyncMerge.merge(record, decoded.record)
                    SyncCodec.Decoded.NewerFormat -> return Pulled.Stopped(Outcome.UpdateNeeded)
                    // A batch no build can read is skipped rather than blocking every later one.
                    SyncCodec.Decoded.Unreadable -> Unit
                }
            }
        }
        // A round that hit MAX_PAGES keeps what it pulled; the next round continues from the cursor.
        return if (batches > 0 && opened == 0) Pulled.Stopped(Outcome.WrongKey) else Pulled.Done(record, cursor)
    }

    /** The batch opened and decoded, or null when [key] does not open it. */
    private fun openBatch(key: ByteArray, batch: SyncWire.Batch): SyncCodec.Decoded? {
        val bytes = decode64(batch.sealed)?.let { RecordCipher.open(key, it) } ?: return null
        return SyncCodec.decode(bytes.decodeToString())
    }

    private fun refusal(error: String): Outcome =
        if (error == ApiErrors.SIGNED_OUT) Outcome.SignedOut else Outcome.Unreachable

    private fun decode64(text: String): ByteArray? = try {
        Base64.getDecoder().decode(text)
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        /** Pages pulled in one round at most. */
        const val MAX_PAGES = 50
    }
}
