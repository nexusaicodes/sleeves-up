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
import com.checkin.app.session.SessionRules
import com.checkin.app.session.SessionSync
import com.checkin.app.session.SessionSync.CheckOutPermit
import com.checkin.app.sync.SessionLeases.CheckInRoute
import com.checkin.app.sync.SessionLeases.CheckOutRoute
import com.checkin.app.sync.SessionLeases.LeaseAnswer
import com.checkin.app.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.toKotlinTimeZone
import java.util.UUID

/**
 * [SessionSync] while sync may be on: the lease around a check-in and the route of a check-out
 * ([SessionLeases]), then a sync round after each write. Every server call is bounded by
 * [SERVER_WAIT_MS], so an unreachable server costs a check-in a few seconds at most, never the
 * check-in itself.
 *
 * A refusal is said by [SyncRefusals].
 */
class SyncSessions(
    private val api: SyncApi,
    private val store: SyncStore,
    private val runner: SyncRunner,
    private val repository: CheckInRepository,
    private val timeSource: TimeSource,
    private val refusals: SyncRefusals,
    private val scope: CoroutineScope,
) : SessionSync {

    /** A failure of sync itself never blocks a check-in: it goes ahead as it would offline. */
    override suspend fun beforeCheckIn(): String? {
        val uuid = UUID.randomUUID().toString()
        return guarded(uuid) { leaseFor(uuid) }
    }

    private suspend fun leaseFor(uuid: String): String? {
        // Until setup finishes, sync makes no call and holds no lease: this device's sessions are
        // not in the account's record, so no other device could see what refused it.
        if (!store.isOn()) return uuid
        val token = store.token() ?: return uuid
        val deviceId = store.deviceId()
        val now = timeSource.nowMillis()
        val expiresAt = SessionRules.dayBoundaryFor(
            timeSource.today().toString(),
            now,
            timeSource.zone().toKotlinTimeZone(),
        )
        val lease = SessionLease(uuid, deviceId, expiresAt)
        var answer = askLease(token, lease, replacing = null)
        // A lease whose session this device already knows closed is stale: its release was lost.
        if (answer is LeaseAnswer.Held && isClosedHere(answer.lease.sessionUuid)) {
            answer = askLease(token, lease, replacing = answer.lease.sessionUuid)
        }
        // Without a grant (the server unreachable) the next round that reaches it claims the lease.
        if (answer == LeaseAnswer.Free) store.setLeasedSession(uuid)
        return when (SessionLeases.checkInRoute(answer, deviceId, now)) {
            CheckInRoute.Online, CheckInRoute.Offline -> uuid
            is CheckInRoute.OpenElsewhere -> {
                refusals.show(SyncRefusals.Refusal.OPEN_ELSEWHERE)
                null
            }
        }
    }

    override fun afterCheckIn(uuid: String, opened: Boolean) {
        if (opened) refusals.clear()
        launchQuietly {
            if (!store.isOn()) return@launchQuietly
            if (!opened) store.token()?.let { api.releaseLease(it, uuid) }
            runner.sync()
        }
    }

    /** A failure of sync itself never traps a session: the check-out goes ahead here. */
    override suspend fun beforeCheckOut(session: CheckInSession, closedBy: ClosedBy): CheckOutPermit =
        guarded(CheckOutPermit.Now) { routeCheckOut(session, closedBy) }

    private suspend fun routeCheckOut(session: CheckInSession, closedBy: ClosedBy): CheckOutPermit {
        if (!store.isOn()) return CheckOutPermit.Now
        val deviceId = store.deviceId()
        val known = store.synced().sessions.firstOrNull { it.uuid == session.uuid }
        // A session the server has never seen was checked in here.
        if (known == null || known.startedOn == deviceId) return CheckOutPermit.Now
        val atMillis = timeSource.nowMillis()
        val closed = known.copy(stoppedAt = atMillis, closedBy = closedBy.storedValue, closedOn = deviceId)
        val answered = withTimeoutOrNull(SERVER_WAIT_MS) { runner.pushNow(SyncRecord(sessions = listOf(closed))) }
        // The server revoked this device's token: sync is off, and the record here is all there is.
        if (answered != true && !store.isOn()) return CheckOutPermit.Now
        // A push with no answer may have landed all the same, and the next round would then close the
        // session after the user was told it could not be. Ask once before refusing.
        val pushed = answered == true || withTimeoutOrNull(SERVER_WAIT_MS) { runner.serverHolds(closed) } == true
        return when (SessionLeases.checkOutRoute(known, deviceId, serverReachable = pushed)) {
            CheckOutRoute.LOCAL -> CheckOutPermit.Now
            CheckOutRoute.THROUGH_SERVER -> CheckOutPermit.At(atMillis)
            CheckOutRoute.REFUSED -> {
                refusals.show(SyncRefusals.Refusal.CHECK_OUT_ON_OTHER_DEVICE)
                CheckOutPermit.Refused
            }
        }
    }

    override fun afterCheckOut(closed: CheckInSession) {
        refusals.clear()
        launchQuietly {
            if (!store.isOn()) return@launchQuietly
            val token = store.token() ?: return@launchQuietly
            api.releaseLease(token, closed.uuid)
            runner.sync()
        }
    }

    /** A sync round in the background, for an app returning to the foreground. */
    fun syncSoon() {
        launchQuietly { runner.sync() }
    }

    /** Background sync work: a failure is dropped, and the next round tries again. */
    private fun launchQuietly(block: suspend () -> Unit) {
        scope.launch { guarded(Unit) { block() } }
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

    private suspend fun askLease(token: String, lease: SessionLease, replacing: String?): LeaseAnswer {
        val result = withTimeoutOrNull(SERVER_WAIT_MS) { api.acquireLease(token, lease, replacing) }
        return SessionLeases.answerOf((result as? ApiResult.Ok)?.value)
    }

    private suspend fun isClosedHere(sessionUuid: String): Boolean =
        repository.allSessions().any { it.uuid == sessionUuid && it.stoppedAt != null }

    private companion object {
        const val SERVER_WAIT_MS = 5_000L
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
