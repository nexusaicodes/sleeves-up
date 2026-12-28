package com.checkin.app.sync

import com.checkin.app.data.local.ClosedBy
import com.checkin.app.record.ChangeSet
import com.checkin.app.record.RecordClose
import com.checkin.app.record.SessionRow
import com.checkin.app.record.SessionWithMeta
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Why sync refused a check-in or a check-out. */
enum class SyncRefusal {
    /** The account's one session is open on another device. */
    OPEN_ELSEWHERE,

    /** The session is another device's, and the server did not take its close. */
    CHECK_OUT_ON_OTHER_DEVICE,
}

/** Says a refusal to the user, with no screen of the app's left to say it on. */
interface SyncRefusals {
    /** [message] is the server's own words for it, when it sent any. */
    fun show(refusal: SyncRefusal, message: ServerMessage?)

    /** A write went through: what was refused before it is out of date. */
    fun clear()
}

/** Whether, and when, an open session may close. */
sealed class SessionClose {
    /** Close now, on this device. */
    data object Now : SessionClose()

    /** Close at [atMs], the instant the server already holds for this close. */
    data class At(val atMs: Long) : SessionClose()

    data object Refused : SessionClose()
}

/**
 * What a gated check-in and check-out ask sync, and tell it after (docs/app-data.md §9, The lease). Every
 * server call is bounded by [serverWaitMs], so an unreachable server costs a gated write a few seconds at
 * most; the request a wait gave up on is cancelled.
 *
 * - **Check-in** asks for the lease on the new session. Granted, or no answer: it checks in.
 *   `lease_held` refuses it, unless this record shows the held session closed (a release that was
 *   lost): then it takes the lease over with `If-Match` and decides again on `lease_changed`.
 * - **Check-out** on the device that checked in goes ahead at once; the next round pushes the close
 *   and releases the lease. On any other device the close is pushed first, sent once more with the
 *   same entry id when no answer came, and refused when still none did.
 * - **A failure of sync never traps a session**: `signed_out` forgets the account and lets the write
 *   go ahead; `not_entitled` and `update_needed` let a check-in go ahead as if offline; and a failure of
 *   this device's own (its Keystore, Keychain or database) is recorded and lets the write go ahead.
 */
@Suppress("LongParameterList") // One seam per parameter; the sync tests fake each.
class LeasedSessionSync(
    private val api: SyncApi,
    private val store: SyncStore,
    private val local: SyncRecord,
    private val runner: SyncRunner,
    private val refusals: SyncRefusals,
    private val effects: SyncEffects,
    /** Whose dispatcher every call runs on, whoever makes it. */
    private val scope: CoroutineScope,
    private val newId: () -> String,
    private val nowMs: () -> Long,
    /** This device's zone, whose midnight the lease ends at. */
    private val zoneId: () -> String,
    private val serverWaitMs: Long,
) {

    /** [id], for the check-in about to be written under it, or null when another device's session is open. */
    @Throws(Exception::class)
    suspend fun beforeCheckIn(id: String): String? =
        unlessItFails("LeasedSessionSync.beforeCheckIn", id) { if (mayCheckIn(id)) id else null }

    // Each answer of the lease's table returns where it is decided, as LeaseRules lists them.
    @Suppress("ReturnCount")
    private suspend fun mayCheckIn(id: String): Boolean {
        if (!local.isOn() || store.token == null) return true
        val expiresAt = LeaseRules.expiresAt(SessionRow(id, "", nowMs(), null, zoneId()))
        var ifMatch: String? = null
        repeat(LEASE_ATTEMPTS) {
            val problem = when (val asked = bounded { api.takeLease(id, expiresAt, ifMatch) }) {
                is ApiResult.Ok -> {
                    store.leaseSessionId = id
                    return true
                }
                null, is ApiResult.Unreachable -> return true
                is ApiResult.Refused -> asked.problem
            }
            if (problem.code == SyncProblem.Code.SIGNED_OUT) {
                runner.forgetAccount(signedOut = true)
                return true
            }
            val closed = problem.held?.let { local.isClosedHere(it.sessionId) } ?: false
            when (val decision = LeaseRules.onRefusal(problem, { closed }, ifMatch != null)) {
                LeaseRules.CheckInDecision.CheckIn -> return true
                is LeaseRules.CheckInDecision.Refuse -> {
                    refusals.show(SyncRefusal.OPEN_ELSEWHERE, problem.message)
                    return false
                }
                is LeaseRules.CheckInDecision.TakeOver -> ifMatch = LeaseRules.etagOf(decision.held.sessionId)
                LeaseRules.CheckInDecision.AskAgain -> ifMatch = null
            }
        }
        return true
    }

    /** A lease taken for a check-in that did not open is released by the round, which sees no such session open. */
    fun afterCheckIn(opened: Boolean) {
        if (opened) refusals.clear()
        runner.requestRound()
    }

    /** Whether, and when, the open [session] may close by [closedBy]. */
    @Throws(Exception::class)
    suspend fun beforeCheckOut(session: SessionWithMeta, closedBy: ClosedBy): SessionClose =
        unlessItFails("LeasedSessionSync.beforeCheckOut", SessionClose.Now) {
            val startedOn = session.meta.startDeviceId
            // A session checked in here, or before sync was set up (no device stamped), closes at once.
            if (!local.isOn() || startedOn == null || startedOn == store.deviceId) {
                SessionClose.Now
            } else {
                closeThroughServer(session, closedBy)
            }
        }

    private suspend fun closeThroughServer(session: SessionWithMeta, closedBy: ClosedBy): SessionClose {
        val atMs = nowMs().coerceAtLeast(session.session.startedAt)
        val (reason, source) = RecordClose.of(closedBy)
        val closed = SessionWithMeta(
            session.session.copy(endedAt = atMs),
            session.meta.copy(endReason = reason, endSource = source, endDeviceId = store.deviceId),
        )
        val answer = pushed(ChangeSet.of(listOf(closed)))
        return when {
            answer is ApiResult.Ok -> SessionClose.At(atMs)
            answer?.refusal?.code == SyncProblem.Code.SIGNED_OUT -> {
                runner.forgetAccount(signedOut = true)
                SessionClose.Now
            }
            else -> {
                // Whatever the server refused, the user needs telling where the session can close.
                refusals.show(SyncRefusal.CHECK_OUT_ON_OTHER_DEVICE, message = null)
                runner.requestRound()
                SessionClose.Refused
            }
        }
    }

    /** Sent again with the same entry id, a push whose answer was lost returns the stored seq. */
    private suspend fun pushed(close: ChangeSet): ApiResult<Long>? {
        val entryId = newId()
        repeat(PUSH_ATTEMPTS) {
            val answer = bounded { runner.pushNow(entryId, close) }
            if (answer is ApiResult.Ok || answer is ApiResult.Refused) return answer
        }
        return null
    }

    fun afterCheckOut() {
        refusals.clear()
        runner.requestRound()
    }

    private suspend fun <T> bounded(call: suspend () -> T): T? = withTimeoutOrNull(serverWaitMs) { call() }

    // Whatever a store throws, the write it answers goes ahead as if sync were off.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun <T> unlessItFails(place: String, fallback: T, ask: suspend () -> T): T =
        withContext(scope.coroutineContext.minusKey(Job)) {
            try {
                ask()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                effects.onFailure(place, failure)
                fallback
            }
        }

    companion object {
        /** How long a gated write waits on each call to the server. */
        const val SERVER_WAIT_MS = 5_000L

        private const val LEASE_ATTEMPTS = 3
        private const val PUSH_ATTEMPTS = 2
    }
}
