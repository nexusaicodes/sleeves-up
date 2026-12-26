package com.checkin.app.session

import com.checkin.app.data.local.CheckInSession
import com.checkin.app.data.local.ClosedBy

/**
 * What [SessionActions] asks the sync layer around each gated check-in and check-out. Until setup
 * finishes every answer is yes, at once, and nothing reaches the network.
 *
 * With sync on, neither asks for long:
 * - **Check-in** takes the server's lease on the one open session, expiring at the session's own
 *   midnight. Another device's live lease refuses it (`CheckInResult.OpenElsewhere`); an
 *   unreachable server never does, and the next round that reaches it takes the lease instead.
 * - **Check-out** from the device that checked in closes at once, online or not. Any other device
 *   pushes its close first and then writes it at that instant, by uuid
 *   (`SessionLifecycle.closeAt`), or is refused while the server is out of reach; a push
 *   whose answer never came is checked with one pull before refusing.
 * - **The day boundary** is not a check-out and asks nothing.
 */
interface SessionSync {

    /** The uuid a check-in about to be written takes, or null when another device's session is open. */
    suspend fun beforeCheckIn(): String?

    /** Called once the check-in [uuid] settled: [opened] false releases the lease taken for it. */
    fun afterCheckIn(uuid: String, opened: Boolean)

    /** Whether, and when, the open [session] may close. */
    suspend fun beforeCheckOut(session: CheckInSession, closedBy: ClosedBy): CheckOutPermit

    fun afterCheckOut(closed: CheckInSession)

    sealed interface CheckOutPermit {
        /** Close now, on this device. */
        data object Now : CheckOutPermit

        /** Close at [atMillis], the instant the server already holds for this close. */
        data class At(val atMillis: Long) : CheckOutPermit

        /** Refused: the session is another device's, and the server cannot be reached. */
        data object Refused : CheckOutPermit
    }

    /** Sync not set up: nothing is asked, every check-in takes a fresh id and every check-out closes now. */
    class Off(private val newId: () -> String) : SessionSync {
        override suspend fun beforeCheckIn(): String = newId()

        override fun afterCheckIn(uuid: String, opened: Boolean) = Unit

        override suspend fun beforeCheckOut(session: CheckInSession, closedBy: ClosedBy): CheckOutPermit =
            CheckOutPermit.Now

        override fun afterCheckOut(closed: CheckInSession) = Unit
    }
}
