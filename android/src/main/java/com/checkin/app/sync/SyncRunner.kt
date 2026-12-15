package com.checkin.app.sync

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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

        /** The record key does not open every one of the account's batches. */
        data object WrongKey : Outcome
    }

    /** What the account's record holds that this device does not, before it is merged in. */
    data class Preview(val newSessions: Int, val newHabits: Int)

    suspend fun sync(): Outcome = lock.withLock {
        if (!store.isOn()) return@withLock Outcome.Off
        val token = store.token() ?: return@withLock Outcome.Off
        val key = store.recordKey() ?: return@withLock Outcome.Off
        signedOutOn(round(token, key, store.deviceId()))
    }

    private suspend fun round(token: String, key: ByteArray, deviceId: String): Outcome {
        val pulled = when (val result = pullFrom(token, key, store.cursor())) {
            is Pulled.Done -> result
            is Pulled.Stopped -> return result.outcome
        }
        val synced = store.synced()
        val serverKnown = SyncMerge.merge(synced, pulled.record)
        val mine = local.read(deviceId, SyncRows.known(synced, pulled.record))
        val merged = SyncMerge.merge(mine, serverKnown)
        // The writes, their side effects and the saved copy go together or not at all: a caller's
        // timeout landing between them would leave an adopted session with no timer or alarms, and
        // the next round, finding nothing to write, would never report it again.
        withContext(NonCancellable) {
            onApplied(local.apply(SyncMerge.changesFor(mine, merged)))
            store.saveSynced(serverKnown, pulled.cursor)
        }

        val pushed = push(token, key, SyncRows.changedSince(serverKnown, merged), pulled.cursor)
        if (pushed == Outcome.Synced) claimLease(token, deviceId, merged)
        return pushed
    }

    /**
     * Pushes [outgoing] in batches no larger than the server takes ([SyncCodec.batches]), saving each
     * as the server's copy once it lands, so a round cut short resumes after the last one.
     */
    private suspend fun push(token: String, key: ByteArray, outgoing: SyncRecord, cursor: Long): Outcome {
        for (batch in SyncCodec.batches(outgoing)) {
            val sealed = RecordCipher.seal(key, SyncCodec.encode(batch).toByteArray())
            when (val pushed = api.push(token, sealed)) {
                is ApiResult.Ok -> store.saveSynced(batch, cursor)
                ApiResult.Unreachable -> return Outcome.Unreachable
                is ApiResult.Refused -> return refusal(pushed.error)
            }
        }
        return Outcome.Synced
    }

    /**
     * Takes the lease for a session this device checked in and holds no lease for: one checked in
     * while the server was unreachable. Without it another device's check-in would be granted, and
     * the merge would cut this session short. A refusal leaves it to the merge, as offline.
     */
    private suspend fun claimLease(token: String, deviceId: String, merged: SyncRecord) {
        val open = merged.sessions.firstOrNull { it.isOpen && it.startedOn == deviceId } ?: return
        if (store.leasedSession() == open.uuid) return
        val reply = api.acquireLease(token, SessionLeases.leaseFor(open), replacing = null)
        if ((reply as? ApiResult.Ok)?.value?.granted == true) store.setLeasedSession(open.uuid)
    }

    /**
     * The setup flow's last step on a device joining an account: the unused seed habit takes an
     * account habit's identity ([SyncJoin]). [Outcome.Synced] once that is settled, adopted or not
     * needed; the setup flow finishes only then, so no round can push the seed habit as a habit of
     * its own first. Runs no round of its own.
     */
    suspend fun join(): Outcome = lock.withLock {
        val token = store.token() ?: return@withLock Outcome.Off
        val key = store.recordKey() ?: return@withLock Outcome.Off
        val account = when (val pulled = pullFrom(token, key, 0L)) {
            is Pulled.Done -> pulled
            is Pulled.Stopped -> return@withLock pulled.outcome
        }
        val target = local.seedTarget(store.deviceId(), account.record) ?: return@withLock Outcome.Synced
        withContext(NonCancellable) {
            local.adoptSeed(target)
            onApplied(LocalRecord.Applied(opened = false, closed = false, habitsChanged = true))
        }
        Outcome.Synced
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
        return when (val pushed = api.push(token, sealed)) {
            is ApiResult.Ok -> true
            ApiResult.Unreachable -> false
            is ApiResult.Refused -> {
                // After any round in flight, so none saves its copy into a store just signed out.
                lock.withLock { signedOutOn(refusal(pushed.error)) }
                false
            }
        }
    }

    /**
     * Whether the server already holds [close], for a [pushNow] whose answer never came: the push
     * may have landed all the same. False when it does not, or cannot be asked.
     */
    suspend fun serverHolds(close: SyncSession): Boolean {
        if (!store.isOn()) return false
        val token = store.token() ?: return false
        val key = store.recordKey() ?: return false
        val pulled = pullFrom(token, key, store.cursor()) as? Pulled.Done ?: return false
        return close in pulled.record.sessions
    }

    /**
     * Turns sync off here: a last round pushes any close still owed, the lease this device holds is
     * released, so the account's other devices may check in, then the device signs out and forgets
     * the account. The record here stays. Every step is best effort; the sign-out happens regardless.
     */
    suspend fun turnOff(): Unit = lock.withLock {
        val token = store.token()
        try {
            val key = store.recordKey()
            if (token != null && key != null && store.isOn()) {
                round(token, key, store.deviceId())
                store.leasedSession()?.let { api.releaseLease(token, it) }
            }
        } finally {
            withContext(NonCancellable) {
                token?.let { api.signOut(it) }
                store.signOut()
            }
        }
    }

    /**
     * Whether the account holds a record yet, asked again before a first device keeps a new key:
     * another device may have set up meanwhile. Null when the server could not be asked.
     */
    suspend fun accountHasRecord(): Boolean? {
        val token = store.token() ?: return null
        val page = api.pull(token, 0L) as? ApiResult.Ok ?: return null
        return page.value.batches.isNotEmpty()
    }

    /**
     * A revoked token forgets the account here, whichever round met it (`docs/sync-api.md`): sync
     * is then off, and a check-out no longer waits on a server that will refuse it.
     */
    private suspend fun signedOutOn(outcome: Outcome): Outcome {
        if (outcome == Outcome.SignedOut) store.signOut()
        return outcome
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

    /** Whether [key] opens the account's record: true when it opens every batch, or there is none to open. */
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
        // A batch the key does not open was sealed under another key: two devices each made one.
        // Skipping it would split the record for good with nothing said, so the round stops.
        // A round that hit MAX_PAGES keeps what it pulled; the next round continues from the cursor.
        return if (opened < batches) Pulled.Stopped(Outcome.WrongKey) else Pulled.Done(record, cursor)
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
