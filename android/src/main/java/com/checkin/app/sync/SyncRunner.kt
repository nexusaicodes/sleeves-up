package com.checkin.app.sync

import com.checkin.app.record.ChangeSet
import com.checkin.app.record.RecordCodec
import com.checkin.app.record.RecordSchema
import com.checkin.app.record.SessionWithMeta
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * A round of sync (docs/app-data.md §9, A round): push the outbox in pages, pull the log a page at a time,
 * applying each in one transaction, ask for or release the lease, then upload a snapshot when a push
 * reply asked for one. A refusal or a stop ends the round where it happens and `last_sync_problem`
 * records it; nothing already committed is undone.
 *
 * - **One round at a time.** [requestRound] while one runs marks one more to follow it, so triggers
 *   never stack; [sync] waits its turn and answers how the round went.
 * - **Catching up** on `log_trimmed` applies the latest snapshot by the merge rules, never replacing
 *   the record, and pulls on from it.
 * - **The rejoin** on `log_diverged` downloads the account's record without an anchor and replaces
 *   the position whole ([LocalRecord.rejoin]).
 * - **Paused** rounds (`not_entitled`, `update_needed`) do nothing until [resume] clears them: an
 *   account read that shows the purchase, or the first launch of a build.
 */
@Suppress("TooManyFunctions")
class SyncRunner(
    private val api: SyncApi,
    private val store: DeviceStore,
    private val local: LocalRecord,
    private val newId: () -> String,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    /** The side effects of what a merge wrote: timer, alarms, reminders, the widget. */
    private val onApplied: suspend (LocalRecord.Applied) -> Unit,
) {
    private val lock = Mutex()
    private val again = AtomicBoolean(false)

    /** `Retry-After`'s hold on the next round, in memory: a relaunch tries once more. */
    @Volatile private var holdUntil = 0L

    /** A snapshot refused as past the cap is not uploaded again on this build (held for the process). */
    @Volatile private var snapshotTooLarge = false

    private val _running = MutableStateFlow(false)

    /** A round is under way, whoever started it. */
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _roundsEnded = MutableStateFlow(0L)

    /** How many rounds have ended since the app opened; a count, so no end is lost to conflation. */
    val roundsEnded: StateFlow<Long> = _roundsEnded.asStateFlow()

    sealed interface Outcome {
        /** Sync is not set up here. */
        data object Off : Outcome

        data object Synced : Outcome

        /** Stopped: unreachable, refused, or paused; [trouble] is what `last_sync_problem` holds. */
        data class Stopped(val trouble: SyncTrouble?) : Outcome

        /** The token is gone; the account was forgotten. */
        data object SignedOut : Outcome
    }

    /** The account's record as downloaded, nothing applied: setup's and the rejoin's input. */
    class Download(
        val entries: List<IncomingEntry>,
        val appliedSeq: Long,
        val anchor: Anchor?,
        val snapshotDeviceId: String?,
        val logAfterSnapshotEmpty: Boolean,
    )

    /** How setup's first upload went. */
    sealed interface SetupResult {
        /** Sync is on. */
        data object Done : SetupResult

        /** Another device set the account up meanwhile: join it instead. */
        data object AccountHasRecord : SetupResult

        data class Failed(val outcome: Outcome) : SetupResult
    }

    /** The account's record fetched, or why not. */
    sealed interface Fetched {
        class Ok(val download: Download) : Fetched

        data class Failed(val outcome: Outcome) : Fetched
    }

    private class Stop(val outcome: Outcome) : Exception()

    private class HasRecord : Exception()

    /** A round in the background; one asked for while another runs follows it once. */
    fun requestRound(scope: CoroutineScope) {
        if (lock.isLocked) {
            again.set(true)
            return
        }
        scope.launch { sync() }
    }

    suspend fun sync(): Outcome = lock.withLock {
        var outcome = nextRound()
        // A round that met its account again (`rejoin`) stops there, and is run once more.
        if (outcome == REJOINED && again.get()) outcome = nextRound()
        while (again.get() && outcome == Outcome.Synced) outcome = nextRound()
        outcome
    }

    private suspend fun nextRound(): Outcome {
        again.set(false)
        return runRound()
    }

    /** Whether changes made here wait on a push, for the Sync screen. */
    suspend fun owesPush(): Boolean = local.outboxEntries().isNotEmpty()

    /** Clears a pause: called when an account read shows the purchase, and at each launch. */
    fun resume(entitled: Boolean) {
        val trouble = store.lastSyncProblem
        if (trouble == SyncTrouble.UPDATE_NEEDED || (entitled && trouble == SyncTrouble.NOT_ENTITLED)) {
            store.lastSyncProblem = null
        }
    }

    private suspend fun runRound(): Outcome {
        if (local.position() == null || store.token() == null) return Outcome.Off
        if (nowMillis() < holdUntil) return Outcome.Stopped(SyncTrouble.RATE_LIMITED)
        store.lastSyncProblem?.takeIf { it in PAUSES }?.let { return Outcome.Stopped(it) }
        _running.value = true
        return try {
            if (store.links[SyncRelations.LOG] == null) step(RoundRules.Step.OTHER) { api.refreshLinks() }
            val due = push()
            pull()
            lease()
            if (due != null && local.outboxEntries().isEmpty() && !snapshotTooLarge) {
                local.position()?.let { position ->
                    val anchor = Anchor(position.anchorSeq, position.anchorId)
                    uploadSnapshot(local.snapshot(), position.appliedSeq, anchor, due)
                }
            }
            store.lastSyncedAt = nowMillis()
            // A snapshot past the cap is the one note a round that went through keeps.
            store.lastSyncProblem = SyncTrouble.SNAPSHOT_TOO_LARGE.takeIf { snapshotTooLarge }
            Outcome.Synced
        } catch (stop: Stop) {
            stop.outcome
        } finally {
            _running.value = false
            _roundsEnded.update { it + 1 }
        }
    }

    // Setup ----------------------------------------------------------------------------------------

    /**
     * Setup on an account that holds no record: this record uploaded as the first snapshot, then the
     * position inserted. Past the snapshot cap, the record is pushed as entries instead, the first
     * page without an anchor (docs/app-data.md §9, Setup).
     */
    suspend fun setupUpload(): SetupResult = try {
        val record = local.snapshot()
        val id = uploadSnapshot(record, 0, null)
        when {
            id != null -> {
                local.start(record, 0, Anchor(0, id))
                SetupResult.Done
            }
            snapshotTooLarge -> setupPush(record)
            else -> SetupResult.Failed(Outcome.Stopped(store.lastSyncProblem))
        }
    } catch (_: HasRecord) {
        SetupResult.AccountHasRecord
    } catch (stop: Stop) {
        SetupResult.Failed(stop.outcome)
    }

    private suspend fun setupPush(record: ChangeSet): SetupResult {
        val entries = local.split(record).map { OutgoingEntry(newId(), RecordSchema.VERSION, RecordCodec.encode(it)) }
        var anchor: Anchor? = null
        for (page in OutboxSplit.pages(entries)) {
            when (val result = api.push(page, anchor)) {
                is ApiResult.Ok -> result.value.seqs.maxByOrNull { it.value }?.let { anchor = Anchor(it.value, it.key) }
                is ApiResult.Refused -> if (result.problem.code == SyncProblem.Code.ACCOUNT_HAS_RECORD) {
                    return SetupResult.AccountHasRecord
                } else {
                    refused(result.problem, RoundRules.Step.PUSH)
                }
                is ApiResult.Unreachable -> unreachable(result.why)
            }
        }
        local.start(record, 0, anchor ?: return SetupResult.Failed(Outcome.Stopped(SyncTrouble.CLIENT_ERROR)))
        return SetupResult.Done
    }

    /** The account's record, downloaded and applied nowhere, for setup's preview and transaction. */
    suspend fun fetch(): Fetched = try {
        Fetched.Ok(download())
    } catch (stop: Stop) {
        Fetched.Failed(stop.outcome)
    }

    // Push ---------------------------------------------------------------------------------------

    /** Sends the outbox oldest first; answers the snapshot-due link a reply carried, if any. */
    private suspend fun push(): HalLink? {
        val entries = local.outboxEntries().map { OutgoingEntry(it.id, it.recordSchemaVersion, it.changeSet) }
        var due: HalLink? = null
        OutboxSplit.pages(entries).forEach { page -> pushPage(page)?.let { due = it } }
        return due
    }

    private suspend fun pushPage(page: List<OutgoingEntry>): HalLink? {
        val position = local.position() ?: throw Stop(Outcome.Off)
        return when (val result = api.push(page, Anchor(position.anchorSeq, position.anchorId))) {
            is ApiResult.Ok -> {
                confirm(result.value)
                result.value.snapshotDue
            }
            is ApiResult.Refused -> if (result.problem.code == SyncProblem.Code.TOO_LARGE && page.size > 1) {
                val half = page.size / 2
                listOfNotNull(pushPage(page.take(half)), pushPage(page.drop(half))).lastOrNull()
            } else {
                refused(result.problem, RoundRules.Step.PUSH)
            }
            is ApiResult.Unreachable -> unreachable(result.why)
        }
    }

    private suspend fun confirm(reply: PushReplyRep) {
        val newest = reply.seqs.maxByOrNull { it.value } ?: return
        local.confirm(reply.seqs.keys.toList(), Anchor(newest.value, newest.key))
    }

    // Pull ----------------------------------------------------------------------------------------

    private suspend fun pull() {
        var next: HalLink? = null
        var caughtUp = false
        while (true) {
            val position = local.position() ?: throw Stop(Outcome.Off)
            val anchor = Anchor(position.anchorSeq, position.anchorId)
            when (val result = api.pull(position.appliedSeq, anchor, next)) {
                is ApiResult.Ok -> {
                    applyPage(result.value)
                    next = result.value.next?.takeIf { result.value.entries.isNotEmpty() } ?: return
                }
                is ApiResult.Refused -> if (result.problem.code == SyncProblem.Code.LOG_TRIMMED && !caughtUp) {
                    caughtUp = true
                    catchUp()
                    next = null
                } else {
                    refused(result.problem, RoundRules.Step.PULL)
                }
                is ApiResult.Unreachable -> unreachable(result.why)
            }
        }
    }

    /** Applies the page's readable entries in one transaction, stopping short of one it cannot read. */
    private suspend fun applyPage(page: LogPageRep) {
        val (readable, stop) = decode(page.entries)
        readable.lastOrNull()?.let { last ->
            onApplied(local.applyPage(readable, last.seq, Anchor(last.seq, last.entryId)))
        }
        if (stop != null) stopWith(stop)
    }

    /** Behind the retained log: the latest snapshot applied by the merge rules, then the log after it. */
    private suspend fun catchUp() {
        val snapshot = when (val result = api.latestSnapshot()) {
            is ApiResult.Ok -> result.value ?: unreachable(NoAnswer.SERVER)
            is ApiResult.Refused -> refused(result.problem, RoundRules.Step.PULL)
            is ApiResult.Unreachable -> unreachable(result.why)
        }
        val entry = snapshotEntry(snapshot)
        onApplied(local.applyPage(listOf(entry), snapshot.throughSeq, Anchor(snapshot.throughSeq, snapshot.snapshotId)))
    }

    // The lease -----------------------------------------------------------------------------------

    /**
     * Asks for the lease on an open session this device checked in and holds no grant for, and
     * releases a lease whose session has closed here. A refusal is left to the handover; only
     * `signed_out` acts.
     */
    private suspend fun lease() {
        val open = local.openSession()
        val startedHere = open?.meta?.startDeviceId.let { it == null || it == store.deviceId }
        if (open != null && startedHere && store.leaseSessionId != open.id) takeLease(open)
        val held = store.leaseSessionId ?: return
        if (open?.id != held) releaseLease(held)
    }

    private suspend fun takeLease(open: SessionWithMeta) {
        when (val result = api.takeLease(open.id, LeaseRules.expiresAt(open.session))) {
            is ApiResult.Ok -> store.leaseSessionId = open.id
            is ApiResult.Refused -> forgetIfSignedOut(result.problem)
            is ApiResult.Unreachable -> Unit
        }
    }

    private suspend fun releaseLease(held: String) {
        when (val result = api.releaseLease(held)) {
            is ApiResult.Ok -> store.leaseSessionId = null
            is ApiResult.Refused -> if (result.problem.code == SyncProblem.Code.LEASE_CHANGED) {
                store.leaseSessionId = null
            } else {
                forgetIfSignedOut(result.problem)
            }
            is ApiResult.Unreachable -> Unit
        }
    }

    private suspend fun forgetIfSignedOut(problem: SyncProblem) {
        if (problem.code == SyncProblem.Code.SIGNED_OUT) refused(problem, RoundRules.Step.OTHER)
    }

    // Snapshots -------------------------------------------------------------------------------------

    /**
     * Uploads [record], as of [throughSeq]: gzip-compressed, in parts of at most 2 MiB, then stored.
     * Answers the snapshot's id, or null when it was dropped (stale, or past the cap).
     */
    // Each way an upload ends returns where it is decided: stored, dropped, past the cap.
    @Suppress("ReturnCount")
    private suspend fun uploadSnapshot(
        record: ChangeSet,
        throughSeq: Long,
        anchor: Anchor?,
        due: HalLink? = null,
    ): String? {
        val content = gzip(RecordCodec.encode(record).encodeToByteArray())
        if (content.size > MAX_SNAPSHOT_BYTES) {
            snapshotTooLarge = true
            store.lastSyncProblem = SyncTrouble.SNAPSHOT_TOO_LARGE
            return null
        }
        val id = newId()
        val parts = content.toList().chunked(PART_BYTES).map { it.toByteArray() }
        val body = SyncBodies.snapshot(id, throughSeq, RecordSchema.VERSION, parts.size, content.size.toLong())
        repeat(UPLOAD_ATTEMPTS) { attempt ->
            parts.forEachIndexed { i, part -> step(RoundRules.Step.SNAPSHOT_UPLOAD) { api.sendPart(id, i + 1, part) } }
            when (val stored = api.storeSnapshot(body, anchor, due)) {
                is ApiResult.Ok -> return id
                is ApiResult.Unreachable -> unreachable(stored.why)
                is ApiResult.Refused -> if (stored.problem.code == SyncProblem.Code.ACCOUNT_HAS_RECORD) {
                    throw HasRecord()
                } else {
                    when (RoundRules.actionFor(stored.problem.code, RoundRules.Step.SNAPSHOT_UPLOAD)) {
                        RoundAction.RESEND_PARTS -> if (attempt == UPLOAD_ATTEMPTS - 1) unreachable(NoAnswer.SERVER)
                        RoundAction.DROP_SNAPSHOT -> return null
                        RoundAction.SNAPSHOT_TOO_LARGE -> {
                            snapshotTooLarge = true
                            store.lastSyncProblem = SyncTrouble.SNAPSHOT_TOO_LARGE
                            return null
                        }
                        else -> refused(stored.problem, RoundRules.Step.SNAPSHOT_UPLOAD)
                    }
                }
            }
        }
        return null
    }

    /**
     * The account's latest snapshot and the log after it, applied nowhere: setup's join and the
     * rejoin both start here. Sends no anchor, since neither holds one yet.
     */
    private suspend fun download(): Download {
        val snapshot = when (val result = api.latestSnapshot()) {
            is ApiResult.Ok -> result.value
            is ApiResult.Refused -> refused(result.problem, RoundRules.Step.OTHER)
            is ApiResult.Unreachable -> unreachable(result.why)
        }
        val entries = mutableListOf<IncomingEntry>()
        var anchor: Anchor? = null
        var after = 0L
        snapshot?.let {
            entries += snapshotEntry(it)
            anchor = Anchor(it.throughSeq, it.snapshotId)
            after = it.throughSeq
        }
        var next: HalLink? = null
        var logEntries = 0
        while (true) {
            val page = when (val result = api.pull(after, null, next)) {
                is ApiResult.Ok -> result.value
                is ApiResult.Refused -> refused(result.problem, RoundRules.Step.PULL)
                is ApiResult.Unreachable -> unreachable(result.why)
            }
            val (readable, stop) = decode(page.entries)
            if (stop != null) stopWith(stop)
            entries += readable
            logEntries += readable.size
            readable.lastOrNull()?.let {
                anchor = Anchor(it.seq, it.entryId)
                after = it.seq
            }
            next = page.next?.takeIf { page.entries.isNotEmpty() } ?: break
        }
        return Download(entries, after, anchor, snapshot?.deviceId, logAfterSnapshotEmpty = logEntries == 0)
    }

    /** The rejoin after a server restore, or setup's upload when the account holds no record at all. */
    private suspend fun rejoin() {
        val download = download()
        val anchor = download.anchor
        if (anchor == null) {
            val record = local.snapshot()
            val id = try {
                uploadSnapshot(record, 0, null)
            } catch (_: HasRecord) {
                // Another device rejoined first: the next round takes the other path.
                again.set(true)
                throw Stop(REJOINED)
            } ?: throw Stop(Outcome.Stopped(store.lastSyncProblem))
            local.start(record, 0, Anchor(0, id))
        } else {
            onApplied(local.rejoin(download.entries, download.appliedSeq, anchor))
        }
        store.leaseSessionId = null
        again.set(true)
    }

    private suspend fun snapshotEntry(snapshot: SnapshotRep): IncomingEntry {
        val content = ByteArrayOutputStream()
        for (partNo in 1..snapshot.partCount) {
            val bytes = step(RoundRules.Step.PULL) { api.snapshotPart(snapshot, partNo) }
            content.write(bytes)
        }
        if (content.size().toLong() != snapshot.sizeBytes) unreachable(NoAnswer.SERVER)
        val text = gunzip(content.toByteArray())?.decodeToString() ?: stopWith(SyncTrouble.UNDECODABLE_ENTRY)
        return when (val decoded = RecordCodec.decode(text, snapshot.recordSchemaVersion)) {
            is RecordCodec.Decoded.Valid ->
                IncomingEntry(snapshot.throughSeq, snapshot.snapshotId, SNAPSHOT_DEVICE, decoded.changeSet)
            is RecordCodec.Decoded.Newer -> stopWith(SyncTrouble.UPDATE_NEEDED)
            is RecordCodec.Decoded.Undecodable -> stopWith(SyncTrouble.UNDECODABLE_ENTRY)
        }
    }

    // Refusals ----------------------------------------------------------------------------------------

    /** Entries decoded up to the first one this build cannot apply, and why it stopped there. */
    private fun decode(entries: List<LogEntryRep>): Pair<List<IncomingEntry>, SyncTrouble?> {
        val readable = mutableListOf<IncomingEntry>()
        for (entry in entries) {
            when (val decoded = RecordCodec.decode(entry.changeSet, entry.recordSchemaVersion)) {
                is RecordCodec.Decoded.Valid ->
                    readable += IncomingEntry(entry.seq, entry.entryId, entry.deviceId, decoded.changeSet)
                is RecordCodec.Decoded.Newer -> return readable to SyncTrouble.UPDATE_NEEDED
                is RecordCodec.Decoded.Undecodable -> return readable to SyncTrouble.UNDECODABLE_ENTRY
            }
        }
        return readable to null
    }

    private suspend fun <T> step(step: RoundRules.Step, call: suspend () -> ApiResult<T>): T =
        when (val result = call()) {
            is ApiResult.Ok -> result.value
            is ApiResult.Refused -> refused(result.problem, step)
            is ApiResult.Unreachable -> unreachable(result.why)
        }

    private fun stopWith(trouble: SyncTrouble): Nothing {
        store.lastSyncProblem = trouble
        throw Stop(Outcome.Stopped(trouble))
    }

    private fun unreachable(why: NoAnswer): Nothing =
        stopWith(if (why == NoAnswer.SERVER) SyncTrouble.SERVER_FAILURE else SyncTrouble.NO_NETWORK)

    /** A refusal, by the round's table. Never returns: every action ends the round. */
    private suspend fun refused(problem: SyncProblem, step: RoundRules.Step): Nothing {
        when (val action = RoundRules.actionFor(problem.code, step)) {
            RoundAction.FORGET -> {
                forgetAccount(signedOut = true)
                throw Stop(Outcome.SignedOut)
            }
            RoundAction.HOLD -> {
                holdUntil = nowMillis() + RoundRules.holdMs(problem.retryAfterSeconds)
                stopWith(SyncTrouble.RATE_LIMITED)
            }
            RoundAction.REJOIN -> {
                rejoin()
                throw Stop(REJOINED)
            }
            RoundAction.REREAD_ACCOUNT -> {
                api.account()
                unreachable(NoAnswer.SERVER)
            }
            else -> stopWith(RoundRules.troubleFor(action) ?: SyncTrouble.CLIENT_ERROR)
        }
    }

    /**
     * Forgets the account: the position and the outbox in one transaction, then the `device` keys.
     * A device that was set up keeps a note of why sync stopped: `account_deleted` when it last saw
     * a deletion due and that date has passed, `signed_out` otherwise.
     */
    suspend fun forgetAccount(signedOut: Boolean) {
        val wasSetUp = local.position() != null
        val due = store.deletionDueAt
        val note = when {
            !signedOut || !wasSetUp -> null
            due != null && due <= nowMillis() -> SyncTrouble.ACCOUNT_DELETED
            else -> SyncTrouble.SIGNED_OUT
        }
        local.forget()
        store.forgetAccount(note)
    }

    /**
     * Pushes one change set directly and answers its seq: a check-out on a device that did not check
     * in, sent before anything is written here. Sent again with the same [entryId], a push whose
     * answer was lost returns the stored seq. The close is then written by the ordinary check-out,
     * whose outbox entry repeats it harmlessly on the next round.
     */
    suspend fun pushNow(entryId: String, changeSet: ChangeSet): ApiResult<Long> {
        val position = local.position() ?: return ApiResult.Unreachable(NoAnswer.OFFLINE)
        val entry = OutgoingEntry(entryId, RecordSchema.VERSION, RecordCodec.encode(changeSet))
        return api.push(listOf(entry), Anchor(position.anchorSeq, position.anchorId)).map { reply ->
            reply.seqs[entryId] ?: return ApiResult.Unreachable(NoAnswer.SERVER)
        }
    }

    companion object {
        /** The id a snapshot's rows carry as their writer: no device, so its habits are never skipped. */
        const val SNAPSHOT_DEVICE = ""

        private const val MIB = 1024 * 1024
        private const val PART_BYTES = 2 * MIB
        private const val MAX_SNAPSHOT_BYTES = 16 * MIB
        private const val MAX_UNPACKED_BYTES = 64 * MIB
        private const val UPLOAD_ATTEMPTS = 2

        /** A round that ended in a rejoin: nothing to report, and one more round to run. */
        private val REJOINED = Outcome.Stopped(null)
        private val PAUSES = setOf(SyncTrouble.NOT_ENTITLED, SyncTrouble.UPDATE_NEEDED)

        fun gzip(bytes: ByteArray): ByteArray =
            ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

        /** Unpacks at most 64 MiB, a snapshot no build writes past; null for one that is not gzip or past it. */
        fun gunzip(bytes: ByteArray): ByteArray? = runCatching {
            GZIPInputStream(bytes.inputStream()).use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(PART_BYTES / 2)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    require(out.size() <= MAX_UNPACKED_BYTES)
                }
                out.toByteArray()
            }
        }.getOrNull()
    }
}
