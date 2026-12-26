package com.checkin.app.sync

import androidx.annotation.StringRes
import com.checkin.app.R
import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.notify.NotificationChannels
import com.checkin.app.notify.NotificationIds
import com.checkin.app.notify.NotificationSpec
import com.checkin.app.notify.Notifier
import com.checkin.app.notify.StringResolver
import com.checkin.app.record.ChangeSet
import com.checkin.app.record.SessionRow
import com.checkin.app.session.SessionSync
import com.checkin.app.session.SessionSync.CheckOutPermit
import com.checkin.app.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [SessionSync] while sync may be on (docs/app-data.md §9, The lease). Every server call is bounded by
 * [SERVER_WAIT_MS], so an unreachable server costs a gated write a few seconds at most.
 *
 * - **Check-in** asks for the lease on the new session. Granted, or no answer: it checks in.
 *   `lease_held` refuses it, unless this record shows the held session closed (a release that was
 *   lost): then it takes the lease over with `If-Match` and decides again on `lease_changed`.
 * - **Check-out** on the device that checked in goes ahead at once; the next round pushes the close
 *   and releases the lease. On any other device the close is pushed first, sent once more with the
 *   same entry id when no answer came, and refused when still none did.
 * - **A failure of sync never traps a session**: `signed_out` forgets the account and lets the write
 *   go ahead; `not_entitled` and `update_needed` let a check-in go ahead as if offline.
 *
 * A refusal is said by [SyncRefusals].
 */
@Suppress("LongParameterList") // One seam per parameter; SyncSessionsTest fakes each.
class SyncSessions(
    private val api: SyncApi,
    private val store: DeviceStore,
    private val local: LocalRecord,
    private val runner: SyncRunner,
    private val timeSource: TimeSource,
    private val refusals: SyncRefusals,
    private val scope: CoroutineScope,
    private val newId: () -> String,
) : SessionSync {

    override suspend fun beforeCheckIn(): String? {
        val id = newId()
        return guarded(id) { leaseFor(id) }
    }

    // Each answer of the lease's table returns where it is decided, as LeaseRules lists them.
    @Suppress("ReturnCount")
    private suspend fun leaseFor(id: String): String? {
        if (!local.isOn() || store.token() == null) return id
        val now = timeSource.nowMillis()
        val expiresAt = LeaseRules.expiresAt(SessionRow(id, "", now, null, timeSource.zone().id))
        var ifMatch: String? = null
        repeat(LEASE_ATTEMPTS) {
            val result = withTimeoutOrNull(SERVER_WAIT_MS) { api.takeLease(id, expiresAt, ifMatch) }
            when (result) {
                is ApiResult.Ok -> {
                    store.leaseSessionId = id
                    return id
                }
                null, is ApiResult.Unreachable -> return id
                is ApiResult.Refused -> {
                    val problem = result.problem
                    if (problem.code == SyncProblem.Code.SIGNED_OUT) {
                        runner.forgetAccount(signedOut = true)
                        return id
                    }
                    val closed = problem.held?.let { local.isClosedHere(it.sessionId) } ?: false
                    when (val decision = LeaseRules.onRefusal(problem, { closed }, ifMatch != null)) {
                        LeaseRules.CheckInDecision.CheckIn -> return id
                        is LeaseRules.CheckInDecision.Refuse -> {
                            refusals.show(SyncRefusals.Refusal.OPEN_ELSEWHERE)
                            return null
                        }
                        is LeaseRules.CheckInDecision.TakeOver -> ifMatch = LeaseRules.etagOf(decision.held.sessionId)
                        LeaseRules.CheckInDecision.AskAgain -> ifMatch = null
                    }
                }
            }
        }
        return id
    }

    override fun afterCheckIn(uuid: String, opened: Boolean) {
        if (opened) refusals.clear()
        // A lease taken for a check-in that did not open is released by the round, which sees no
        // open session of that id.
        runner.requestRound(scope)
    }

    override suspend fun beforeCheckOut(session: CheckInSession, closedBy: ClosedBy): CheckOutPermit =
        guarded(CheckOutPermit.Now) { routeCheckOut(session, closedBy) }

    private suspend fun routeCheckOut(session: CheckInSession, closedBy: ClosedBy): CheckOutPermit {
        if (!local.isOn()) return CheckOutPermit.Now
        val me = store.deviceId
        val startedOn = session.row.meta.startDeviceId
        // A session checked in here, or before sync was set up (no device stamped), closes at once.
        if (startedOn == null || startedOn == me) return CheckOutPermit.Now
        val atMillis = timeSource.nowMillis().coerceAtLeast(session.startedAt)
        val (reason, source) = CheckInRepository.closeOf(closedBy)
        val close = ChangeSet.of(
            listOf(
                session.row.copy(
                    session = session.row.session.copy(endedAt = atMillis),
                    meta = session.row.meta.copy(endReason = reason, endSource = source, endDeviceId = me),
                ),
            ),
        )
        val entryId = newId()
        var answer: ApiResult<Long>? = null
        var tries = 0
        // Sent again with the same entry id, a push whose answer was lost returns the stored seq.
        while (tries++ < PUSH_ATTEMPTS && answer !is ApiResult.Ok && answer !is ApiResult.Refused) {
            answer = withTimeoutOrNull(SERVER_WAIT_MS) { runner.pushNow(entryId, close) }
        }
        return when (val result = answer) {
            is ApiResult.Ok -> CheckOutPermit.At(atMillis)
            is ApiResult.Refused -> if (result.problem.code == SyncProblem.Code.SIGNED_OUT) {
                runner.forgetAccount(signedOut = true)
                CheckOutPermit.Now
            } else {
                refuseCheckOut()
            }
            else -> refuseCheckOut()
        }
    }

    private fun refuseCheckOut(): CheckOutPermit {
        refusals.show(SyncRefusals.Refusal.CHECK_OUT_ON_OTHER_DEVICE)
        runner.requestRound(scope)
        return CheckOutPermit.Refused
    }

    override fun afterCheckOut(closed: CheckInSession) {
        refusals.clear()
        runner.requestRound(scope)
    }

    /** An app returning to the foreground: the launch's account read, then a round, in the background. */
    fun syncSoon(account: SyncAccount) {
        scope.launch {
            guarded(Unit) { account.readAtLaunch() }
            runner.requestRound(scope)
        }
    }

    // Any failure of sync's own (a Keystore or database error) answers as the server being away would.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun <T> guarded(fallback: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        fallback
    }

    private companion object {
        const val SERVER_WAIT_MS = 5_000L
        const val LEASE_ATTEMPTS = 3
        const val PUSH_ATTEMPTS = 2
    }
}

/**
 * Says why sync refused a check-in or check-out, as a notification on its own channel, never a
 * snackbar: the write it answers is often a widget or tray tap with no screen left to show it, and
 * the answer comes seconds after the gate passed. Each replaces the last; a write that goes through
 * clears it.
 */
class SyncRefusals(private val notifier: Notifier, private val strings: StringResolver) {

    enum class Refusal(@StringRes val title: Int, @StringRes val body: Int) {
        OPEN_ELSEWHERE(R.string.sync_notice_open_elsewhere_title, R.string.sync_notice_open_elsewhere),
        CHECK_OUT_ON_OTHER_DEVICE(
            R.string.sync_notice_check_out_elsewhere_title,
            R.string.sync_notice_check_out_elsewhere,
        ),
    }

    fun show(refusal: Refusal) {
        notifier.show(
            NotificationSpec(
                id = NotificationIds.SYNC_REFUSAL,
                channelId = NotificationChannels.SYNC,
                title = strings.get(refusal.title),
                body = strings.get(refusal.body),
            ),
        )
    }

    fun clear() = notifier.cancel(NotificationIds.SYNC_REFUSAL)
}
