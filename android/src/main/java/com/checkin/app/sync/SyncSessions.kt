package com.checkin.app.sync

import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.ClosedBy
import com.checkin.app.data.repository.CheckInRepository
import com.checkin.app.session.SessionRules
import com.checkin.app.session.SessionSync
import com.checkin.app.session.SessionSync.CheckOutPermit
import com.checkin.app.sync.SessionLeases.CheckInRoute
import com.checkin.app.sync.SessionLeases.CheckOutRoute
import com.checkin.app.sync.SessionLeases.LeaseAnswer
import com.checkin.app.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.toKotlinTimeZone
import java.util.UUID

/**
 * [SessionSync] while sync may be on: the lease around a check-in and the route of a check-out
 * ([SessionLeases]), then a sync round after each write. Every server call is bounded by
 * [SERVER_WAIT_MS], so an unreachable server costs a check-in a few seconds at most, never the
 * check-in itself.
 */
class SyncSessions(
    private val api: SyncApi,
    private val store: SyncStore,
    private val runner: SyncRunner,
    private val repository: CheckInRepository,
    private val timeSource: TimeSource,
    private val scope: CoroutineScope,
) : SessionSync {

    /** Why a check-in or check-out was refused, for the screen to say. */
    enum class Notice { OPEN_ELSEWHERE, CHECK_OUT_ON_OTHER_DEVICE }

    private val _notices = MutableSharedFlow<Notice>(extraBufferCapacity = 1)
    val notices: SharedFlow<Notice> = _notices

    /** A failure of sync itself never blocks a check-in: it goes ahead as it would offline. */
    override suspend fun beforeCheckIn(): String? {
        val uuid = UUID.randomUUID().toString()
        return guarded(uuid) { leaseFor(uuid) }
    }

    private suspend fun leaseFor(uuid: String): String? {
        val token = store.token() ?: return uuid
        if (store.recordKey() == null) return uuid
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
        return when (SessionLeases.checkInRoute(answer, deviceId, now)) {
            CheckInRoute.Online, CheckInRoute.Offline -> uuid
            is CheckInRoute.OpenElsewhere -> {
                _notices.tryEmit(Notice.OPEN_ELSEWHERE)
                null
            }
        }
    }

    override fun afterCheckIn(uuid: String, opened: Boolean) {
        launchQuietly {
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
        val pushed = withTimeoutOrNull(SERVER_WAIT_MS) { runner.pushNow(SyncRecord(sessions = listOf(closed))) } == true
        return when (SessionLeases.checkOutRoute(known, deviceId, serverReachable = pushed)) {
            CheckOutRoute.LOCAL -> CheckOutPermit.Now
            CheckOutRoute.THROUGH_SERVER -> CheckOutPermit.At(atMillis)
            CheckOutRoute.REFUSED -> {
                _notices.tryEmit(Notice.CHECK_OUT_ON_OTHER_DEVICE)
                CheckOutPermit.Refused
            }
        }
    }

    override fun afterCheckOut(closed: CheckInSession) {
        launchQuietly {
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
        val reply = (result as? ApiResult.Ok)?.value ?: return LeaseAnswer.Unreachable
        val held = reply.held
        return when {
            reply.granted -> LeaseAnswer.Free
            held != null -> LeaseAnswer.Held(held.toLease())
            else -> LeaseAnswer.Unreachable
        }
    }

    private suspend fun isClosedHere(sessionUuid: String): Boolean =
        repository.allSessions().any { it.uuid == sessionUuid && it.stoppedAt != null }

    private companion object {
        const val SERVER_WAIT_MS = 5_000L
    }
}
