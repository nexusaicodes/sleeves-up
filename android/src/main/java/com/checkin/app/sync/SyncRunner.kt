package com.checkin.app.sync

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One round of sync: pull every batch past the cursor, decode and merge them with what the server
 * already held for this device, write the merge here, then push what changed here as one batch.
 *
 * Order matters for a crash at any point. The local writes come before `sync.db` records the pulled
 * batches, and both before the push; a round cut short is repeated, and repeating any of it changes
 * nothing ([SyncMerge] is idempotent). One round runs at a time.
 *
 * Whoever starts a round (the Sync screen, a check-in or check-out, the reminder pass), its outcome is
 * kept in `sync.db`: when this device last synced, or why the last round failed. The Sync screen
 * reads that back as [status], with [running] while a round is under way.
 */
class SyncRunner(
    private val api: SyncApi,
    private val store: SyncStore,
    private val local: LocalRecord,
    private val nowMs: () -> Long = System::currentTimeMillis,
    /** The side effects of what [LocalRecord.apply] wrote: timer, alarms, reminders. */
    private val onApplied: suspend (LocalRecord.Applied) -> Unit,
) {
    private val lock = Mutex()

    private val _running = MutableStateFlow(false)

    /** A round is under way, whoever started it. */
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _roundsEnded = MutableStateFlow(0L)

    /**
     * How many rounds have ended since the app opened. A count, so no round's end is lost to
     * conflation, which [running] alone allows when a round starts and ends between two reads.
     */
    val roundsEnded: StateFlow<Long> = _roundsEnded.asStateFlow()

    sealed interface Outcome {
        /** Sync is off: setup unfinished, or not signed in. */
        data object Off : Outcome

        data object Synced : Outcome

        data class Unreachable(val why: NoAnswer = NoAnswer.OFFLINE) : Outcome

        /** The server no longer accepts this device's token; signing in again turns sync back on. */
        data object SignedOut : Outcome

        /** Another device wrote a record format this build cannot read. */
        data object UpdateNeeded : Outcome
    }

    /** What the account's record holds that this device does not, before it is merged in. */
    data class Preview(val newSessions: Int, val newHabits: Int)

    /**
     * Where sync stands here: when it last synced (null before the first round did), why the last
     * round failed (null once one synced), and whether changes made here wait on a push.
     */
    data class Status(val lastSyncedAt: Long?, val problem: Outcome?, val owesPush: Boolean)

    suspend fun sync(): Outcome = lock.withLock {
        if (!store.isOn()) return@withLock Outcome.Off
        val token = store.token() ?: return@withLock Outcome.Off
        _running.value = true
        try {
            signedOutOn(round(token, store.deviceId())).also { record(it) }
        } finally {
            _running.value = false
            _roundsEnded.update { it + 1 }
        }
    }

    /** Keeps [outcome] for [status]. A signed-out round has already forgotten the account. */
    private suspend fun record(outcome: Outcome) = withContext(NonCancellable) {
        when (outcome) {
            Outcome.Synced -> store.recordSynced(nowMs())
            is Outcome.Unreachable, Outcome.UpdateNeeded -> store.recordProblem(outcome.stored())
            Outcome.Off, Outcome.SignedOut -> Unit
        }
    }

    /** Null while sync is off. */
    suspend fun status(): Status? {
        if (!store.isOn()) return null
        val last = store.lastRound()
        return Status(last.syncedAt, last.problem?.let(::storedOutcome), owesPush())
    }

    /** Whether this device holds changes the server does not: what the next round would push. */
    private suspend fun owesPush(): Boolean {
        val synced = store.synced()
        val merged = SyncMerge.merge(local.read(store.deviceId(), synced), synced)
        return !SyncRows.isEmpty(SyncRows.changedSince(synced, merged))
    }

    /** The account's devices, this one included; null when the server could not say. */
    suspend fun devices(): List<SyncWire.Device>? {
        val token = store.token() ?: return null
        return (api.devices(token) as? ApiResult.Ok)?.value
    }

    private suspend fun round(token: String, deviceId: String): Outcome {
        val pulled = when (val result = pullFrom(token, store.cursor())) {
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

        val pushed = push(token, SyncRows.changedSince(serverKnown, merged), pulled.cursor)
        if (pushed == Outcome.Synced) claimLease(token, deviceId, merged)
        return pushed
    }

    /**
     * Pushes [outgoing] in batches no larger than the server takes ([SyncCodec.batches]), saving each
     * as the server's copy once it lands, so a round cut short resumes after the last one.
     */
    private suspend fun push(token: String, outgoing: SyncRecord, cursor: Long): Outcome {
        for (batch in SyncCodec.batches(outgoing)) {
            when (val pushed = api.push(token, SyncCodec.encode(batch))) {
                is ApiResult.Ok -> store.saveSynced(batch, cursor)
                is ApiResult.Unreachable, is ApiResult.Refused -> return failed(pushed)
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
        val account = when (val pulled = pullFrom(token, 0L)) {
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
        return when (val pushed = api.push(token, SyncCodec.encode(record))) {
            is ApiResult.Ok -> true
            is ApiResult.Unreachable -> false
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
        val pulled = pullFrom(token, store.cursor()) as? Pulled.Done ?: return false
        return close in pulled.record.sessions
    }

    /**
     * Leaves a setup that has not finished: the sign-in's token is revoked on the server (best
     * effort) and forgotten here, and the flow starts over. Nothing was synced, so nothing is owed.
     * Once setup has finished there is no leaving: sync stays on, and this answers false and does
     * nothing.
     */
    suspend fun abandonSetup(): Boolean = lock.withLock {
        if (store.isOn()) return@withLock false
        withContext(NonCancellable) {
            store.token()?.let { api.signOut(it) }
            store.signOut()
        }
        true
    }

    /**
     * Whether the account holds a record yet, asked again as the purchase step ends: another device
     * may have set up meanwhile, and this one then merges into it. Null when the server could not be
     * asked.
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
        val pulled = pullFrom(token, 0L) as? Pulled.Done ?: return null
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

    private sealed interface Pulled {
        data class Done(val record: SyncRecord, val cursor: Long) : Pulled

        data class Stopped(val outcome: Outcome) : Pulled
    }

    private suspend fun pullFrom(token: String, from: Long): Pulled {
        var cursor = from
        var record = SyncRecord()
        var pages = 0
        var more = true
        while (more && pages < MAX_PAGES) {
            val page = when (val result = api.pull(token, cursor)) {
                is ApiResult.Ok -> result.value
                else -> return Pulled.Stopped(failed(result))
            }
            pages++
            more = page.more
            for (batch in page.batches) {
                cursor = maxOf(cursor, batch.seq)
                when (val decoded = SyncCodec.decode(batch.record)) {
                    is SyncCodec.Decoded.Record -> record = SyncMerge.merge(record, decoded.record)
                    SyncCodec.Decoded.NewerFormat -> return Pulled.Stopped(Outcome.UpdateNeeded)
                    // A batch no build can read is skipped rather than blocking every later one.
                    SyncCodec.Decoded.Unreadable -> Unit
                }
            }
        }
        // A round that hit MAX_PAGES keeps what it pulled; the next round continues from the cursor.
        return Pulled.Done(record, cursor)
    }

    /** What a call that did not succeed means for the round. */
    private fun failed(result: ApiResult<*>): Outcome = when (result) {
        is ApiResult.Refused -> refusal(result.error)
        is ApiResult.Unreachable -> Outcome.Unreachable(result.why)
        is ApiResult.Ok -> Outcome.Synced
    }

    /** A refusal a round has no answer to is the server failing it. */
    private fun refusal(error: String): Outcome =
        if (error == ApiErrors.SIGNED_OUT) Outcome.SignedOut else Outcome.Unreachable(NoAnswer.SERVER)

    /** How [record] keeps a failed outcome in `sync.db`; frozen. */
    private fun Outcome.stored(): String = when (this) {
        is Outcome.Unreachable -> why.name.lowercase()
        else -> UPDATE_NEEDED
    }

    private fun storedOutcome(value: String): Outcome? = when (value) {
        UPDATE_NEEDED -> Outcome.UpdateNeeded
        else -> NoAnswer.entries.firstOrNull { it.name.lowercase() == value }?.let { Outcome.Unreachable(it) }
    }

    private companion object {
        const val UPDATE_NEEDED = "update_needed"

        /** Pages pulled in one round at most. */
        const val MAX_PAGES = 50
    }
}
