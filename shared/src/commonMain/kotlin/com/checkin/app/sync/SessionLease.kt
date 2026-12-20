package com.checkin.app.sync

import com.checkin.app.session.SessionRules

/**
 * The server's hold on an account's one open session: which session, the device that checked it in,
 * and when the hold ends by itself. It ends at the session's own midnight
 * ([SessionRules.dayBoundaryFor] in [SyncSession.zone]), the instant every device closes the session
 * as `ClosedBy.DAY_BOUNDARY`, so a device that checks in and goes silent never holds the account
 * past that day.
 *
 * The server grants and releases leases. [SessionLeases] holds the rules both sides apply to one and
 * what a device does with the server's answer.
 */
data class SessionLease(val sessionUuid: String, val holder: String, val expiresAt: Long) {
    fun isLive(nowMs: Long): Boolean = nowMs < expiresAt
}

/**
 * How a device checks in and out while other devices share its record.
 *
 * - **Check-in asks the server first.** A live lease held by another device refuses it. An
 *   unreachable server never refuses it: the device checks in alone, and if another device did the
 *   same, [SyncMerge] hands the earlier session over to the later.
 * - **Check-out belongs to the device that checked in.** That device closes locally, online or not,
 *   and its close outranks any other ([SyncMerge]). Any other device closes only through the server,
 *   so it is refused while the server is unreachable. The day-boundary close is not a check-out and
 *   follows neither route: every device derives it alike.
 */
object SessionLeases {

    fun leaseFor(session: SyncSession): SessionLease = SessionLease(
        sessionUuid = session.uuid,
        holder = session.startedOn,
        expiresAt = SessionRules.dayBoundaryFor(session.dateKey, session.startedAt, SyncMerge.zoneOf(session.zone)),
    )

    /** The server's answer to "may this device check in?", or [Unreachable] when it could not be asked. */
    sealed interface LeaseAnswer {
        data object Free : LeaseAnswer

        data class Held(val lease: SessionLease) : LeaseAnswer

        data object Unreachable : LeaseAnswer
    }

    /** The server's [reply] to a lease request; null when it gave none. */
    fun answerOf(reply: SyncWire.LeaseReply?): LeaseAnswer {
        val held = reply?.held
        return when {
            reply == null -> LeaseAnswer.Unreachable
            reply.granted -> LeaseAnswer.Free
            held != null -> LeaseAnswer.Held(held.toLease())
            else -> LeaseAnswer.Unreachable
        }
    }

    sealed interface CheckInRoute {
        /** Check in and take the lease. */
        data object Online : CheckInRoute

        /** Check in on this device alone; the next sync settles any clash. */
        data object Offline : CheckInRoute

        /** Refuse: a session is open on another device. */
        data class OpenElsewhere(val lease: SessionLease) : CheckInRoute
    }

    /**
     * A lease past its expiry is free whatever the server said. One this device holds never refuses
     * it: its close, still waiting to sync, goes up ahead of the check-in.
     */
    fun checkInRoute(answer: LeaseAnswer, deviceId: String, nowMs: Long): CheckInRoute = when (answer) {
        LeaseAnswer.Free -> CheckInRoute.Online
        LeaseAnswer.Unreachable -> CheckInRoute.Offline
        is LeaseAnswer.Held ->
            if (answer.lease.isLive(nowMs) && answer.lease.holder != deviceId) {
                CheckInRoute.OpenElsewhere(answer.lease)
            } else {
                CheckInRoute.Online
            }
    }

    enum class CheckOutRoute {
        /** Close here; the close syncs when it can. */
        LOCAL,

        /** Close through the server, which records it and releases the lease. */
        THROUGH_SERVER,

        /** Refuse: check out on the device that checked in, or once the server is reachable. */
        REFUSED,
    }

    fun checkOutRoute(session: SyncSession, deviceId: String, serverReachable: Boolean): CheckOutRoute = when {
        session.startedOn == deviceId -> CheckOutRoute.LOCAL
        serverReachable -> CheckOutRoute.THROUGH_SERVER
        else -> CheckOutRoute.REFUSED
    }
}
